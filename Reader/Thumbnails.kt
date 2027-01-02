package awalegado

import AwAUI.PixelSize
import AwAUI.Rect
import AwAUI.Graphics.Bitmap
import AwAUI.Graphics.DrawingContext
import AwAUI.Graphics.RenderOptions
import AwAUI.Imaging.ImageDecoder
import AwAUI.Render.BitmapRenderTarget
import AwAUI.Render.SoftwareRenderBackend
import AwAUI.UI.Element
import Legado.Session
import System.Threading.SemaphoreSlim
import awaui.kotlin.*
import kotlin.clr.byref

// Only two full-resolution sources can be decoded at a time. Keep the
// scaled bitmap for the row and release the original before returning.
private val decoders = SemaphoreSlim(2, 2)

internal fun thumbnailBitmap(bytes: UByteArray, maxSide: Int): Bitmap {
    decoders.Wait()
    try {
        val image = ImageDecoder.Decode(bytes, 12_000_000L)
        val side = maxOf(image.Width, image.Height)
        if (side <= maxSide) return image
        try {
            val w = (image.Width * maxSide / side).coerceAtLeast(1)
            val h = (image.Height * maxSide / side).coerceAtLeast(1)
            val size = PixelSize(w, h)
            val renderer = SoftwareRenderBackend()
            try {
                val target = renderer.CreateOffscreenTarget(size, 1.0) as BitmapRenderTarget
                try {
                    val dc = DrawingContext()
                    try {
                        dc.DrawImage(image, Rect(0f, 0f, w.toFloat(), h.toFloat()))
                        var options = RenderOptions(AwAUI.Color.Transparent)
                        target.Render(dc.Finish(), byref(options))
                    } finally { dc.Dispose() }
                    val result = Bitmap(size)
                    target.Bitmap.CopyTo(result)
                    return result
                } finally { target.Dispose() }
            } finally { renderer.Dispose() }
        } finally { image.Dispose() }
    } finally { decoders.Release() }
}

// Rows may share the same author. Keep a single request and decoded image
// for that URL while any of its placements is near the visible region.
internal class Thumbnail(val key: Any, private val id: Long, private val cover: Boolean, first: String, fallback: String) {
    val positions = mutableListOf<ThumbnailPosition>()
    var image by state<ReaderImage?>(null)
        private set
    private var url = first
    private var alternate = if (fallback != first) fallback else ""
    private var stop: (() -> Unit)? = null

    private fun advance() {
        image = null
        url = alternate
        alternate = ""
    }

    fun load(session: Session) {
        if (image?.failed == true) {
            session.Pictures?.Reject(id, url, cover)
            advance()
        }
        if (url.isBlank() || image != null || stop != null || session.Pictures == null) return
        stop = session.Thumbnail(id, url, cover, {
            stop = null
            image = ReaderImage(it, if (cover) 576 else 96)
        }, {
            stop = null
            advance()
            load(session)
        })
    }

    fun release() {
        stop?.invoke()
        stop = null
        image = null
    }
}

internal class ThumbnailPosition(val row: Any, private val thumbnail: Thumbnail) {
    val bounds = ref()
    val image get() = thumbnail.image
}

internal class ThumbnailList(private val cover: Boolean) {
    private val images = mutableMapOf<Any, Thumbnail>()
    private val mounted = mutableListOf<Thumbnail>()

    fun bind(row: Any, id: Long, preferred: String?, fallback: String? = null): ThumbnailPosition? {
        val second = fallback.orEmpty().trim()
        val first = preferred.orEmpty().trim().ifBlank { second }
        if (first.isEmpty()) return null
        val key = if (cover) row else first
        val thumbnail = images.getOrPut(key) {
            Thumbnail(key, id, cover, first, second).also { mounted.add(it) }
        }
        return thumbnail.positions.firstOrNull { it.row === row } ?:
            ThumbnailPosition(row, thumbnail).also { thumbnail.positions.add(it) }
    }

    fun layout(session: Session, list: Element?) {
        if (images.isEmpty()) return
        val view = list?.BoundingRect ?: return clear()
        // Scroll offsets are already applied to these layout boxes. Prune in
        // place without copying every map or hashing URLs on each frame.
        for (i in mounted.size - 1 downTo 0) {
            val thumbnail = mounted[i]
            var visible = false
            for (j in thumbnail.positions.size - 1 downTo 0) {
                val position = thumbnail.positions[j].bounds.Current
                if (position == null || !position.IsAttached) {
                    thumbnail.positions.removeAt(j)
                    continue
                }
                val area = position.BoundingRect
                if (area.Bottom >= view.Top - view.Height && area.Top <= view.Bottom + view.Height) visible = true
            }
            if (visible) thumbnail.load(session) else thumbnail.release()
            if (thumbnail.positions.isEmpty()) {
                images.remove(thumbnail.key)
                mounted.removeAt(i)
            }
        }
    }

    fun clear() {
        for (image in mounted) image.release()
        mounted.clear()
        images.clear()
    }
}
