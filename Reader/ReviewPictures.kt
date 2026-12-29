package awalegado

import AwAUI.Imaging.ImageDecoder
import AwAUI.UI.ImageContent
import AwAUI.UI.ImageLoadContext
import AwAUI.UI.ImageSource
import AwAUI.UI.Role
import Legado.ChapterReviews
import Legado.Parts
import Legado.ReviewItem
import Legado.ReviewPart
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

// The UI cache owns the decoded bitmap, including release after the last
// frame. A new source gets a private key, even across logins to the same site.
internal class ReaderImage(private val bytes: UByteArray, private val maxSide: Int = 0) : ImageSource() {
    override val Key: Any = Any()
    override val PreferAsync get() = true
    var width = 0
        private set
    var height = 0
        private set
    var ready by state(false)
    var failed by state(false)

    override fun Load(context: ImageLoadContext): ImageContent {
        val bitmap = if (maxSide > 0) thumbnailBitmap(bytes, maxSide) else ImageDecoder.Decode(bytes, 12_000_000L)
        width = bitmap.Width
        height = bitmap.Height
        return ImageContent.FromBitmap(bitmap, true)
    }
}

private class PictureRequest(val part: ReviewPart) {
    var source by state<ReaderImage?>(null)
    var failed by state(false)
    var needed = false
    var width = 0
    var height = 0
    private var cancel: (() -> Unit)? = null

    fun load(reviews: ChapterReviews) {
        if (source != null || cancel != null || failed) return
        cancel = reviews.Image(part, { cancel = null; source = ReaderImage(it) }, { cancel = null; failed = true })
    }

    fun release() {
        cancel?.invoke()
        cancel = null
        val old = source ?: return
        // Preserve the space in the scroll view when the bitmap is unloaded.
        if (old.ready) {
            width = old.width
            height = old.height
        }
        failed = old.failed
        source = null
    }
}

private class ReviewBody(item: ReviewItem) {
    val parts = item.Parts()
    val bounds = ref()
}

// A reply and its preview share the same request. The whole cache belongs
// to the open discussion, never to the account or the application.
internal class ReviewPictures {
    val list = ref()
    private val bodies = mutableMapOf<ReviewItem, ReviewBody>()
    private val pictures = mutableMapOf<String, PictureRequest>()
    private var enlarged by state<ReaderImage?>(null)
    val viewing get() = enlarged != null

    fun clear() {
        enlarged = null
        for (picture in pictures.values) picture.release()
        pictures.clear()
        bodies.clear()
    }

    // AwAUI keeps a bitmap alive as long as its element is mounted. Restrict
    // that window to the visible rows plus one screen in either direction.
    fun layout(reviews: ChapterReviews) {
        if (pictures.isEmpty() || viewing) return
        val view = list.Current?.GetBoundingClientRect() ?: return
        for (body in bodies.values) {
            val rect = body.bounds.Current?.GetBoundingClientRect() ?: continue
            if (rect.Bottom < view.Top - view.Height || rect.Top > view.Bottom + view.Height) continue
            for (part in body.parts) pictures[part.Url]?.needed = true
        }
        for (picture in pictures.values) {
            if (picture.needed) picture.load(reviews) else picture.release()
            picture.needed = false
        }
    }

    fun dismiss(): Boolean {
        if (!viewing) return false
        enlarged = null
        return true
    }

    fun overlay(scope: UiScope, viewport: Viewport) = with(scope) {
        val picture = enlarged ?: return@with
        VStack {
            VStack {
                Button(action = { dismiss() }) {
                    Image(picture).fillWidth().fillHeight().css("object-fit:contain")
                }.fillWidth().fillHeight().classes("pictureBackdrop").accessibilityLabel("轻点关闭图片")
                    .id("dismiss-picture")
                Button(action = { dismiss() }) { Icon("x").size(20) }
                    .classes("pictureClose").size(44).accessibilityLabel("关闭图片").id("close-picture")
            }.width(viewport.width).height(viewport.height).css("position:relative")
        }.id("picture-viewer").css(viewport.padding).configureElement {
                it.Role = Role.Dialog
                it.AriaLabel = "查看评论图片"
                it.Attributes["aria-modal"] = "true"
            }
    }

    fun body(scope: UiScope, item: ReviewItem, id: String, style: String = "commentBody",
             prefix: String = "") = with(scope) {
        val body = bodies.getOrPut(item) { ReviewBody(item) }
        val parts = body.parts
        val preview = prefix.isNotEmpty()
        if (parts.isEmpty()) {
            if (preview) Text(prefix).classes(style).single()
            return@with
        }
        if (parts.size == 1 && parts[0].Url.isEmpty()) {
            val text = prefix + parts[0].Text
            if (preview) Text(text).classes(style).single()
            else SelectableText(text).classes(style).fillWidth().fixed().id(id)
            return@with
        }
        VStack {
            if (preview) Text(prefix).css("display:inline;margin-right:5px")
            for ((i, part) in parts.withIndex()) {
                if (part.Url.isEmpty()) {
                    SelectableText(part.Text).css("display:inline")
                    continue
                }
                val request = pictures.getOrPut(part.Url) { PictureRequest(part) }
                val source = request.source
                val key = "$id-img-$i"
                val width = if (source?.ready == true) source.width else request.width
                val height = if (source?.ready == true) source.height else request.height
                val size = maxOf(width, height)
                when {
                    request.failed || source?.failed == true -> {
                        Button("${part.Text} · 重试") { request.release(); request.failed = false }
                            .classes("link").css("display:inline-flex;max-width:100%").id("$key-retry")
                    }
                    part.Inline && (part.Emoji || size <= 160) -> {
                        if (source == null) Text("…").classes("hint").css("display:inline")
                        else Image(source).size(if (preview) 17 else 22).accessibilityLabel(part.Text)
                            .css("display:inline-block;object-fit:contain;vertical-align:middle;margin:0 2px").id(key)
                    }
                    else -> {
                        val bound = if (preview) 60 else if (style == "note") 112 else 220
                        val w = if (size > 0) (width * bound / size).coerceAtLeast(1) else bound
                        val h = if (size > 0) (height * bound / size).coerceAtLeast(1) else 60
                        Button(action = { enlarged = source }) {
                            if (source == null) Text("图片加载中…").classes("hint")
                            else Image(source).fillWidth().fillHeight().css("object-fit:contain").id(key)
                        }.width(w).height(h).classes("commentPicture").accessibilityLabel("查看大图，${part.Text}")
                            .disabled { source?.ready != true }.id("$key-open")
                    }
                }
            }
        }.classes(style).fillWidth().fixed().css("display:block;min-width:0;overflow-wrap:anywhere").id(id).ref(body.bounds)
    }
}
