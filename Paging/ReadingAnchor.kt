package Legado.Paging

import AwAUI.Css.ComputedStyle
import AwAUI.Graphics.Text.FontWeight
import AwAUI.Text.*
import AwAUI.UI.Element
import AwAUI.UI.ScrollController
import System.Globalization.CultureInfo
import kotlin.math.abs

// AwAUI 0.3.8 exposes the text engine, but not a mounted element's TextLayout.
// Use the same font, wrap rules and measured width as the selectable prose.
private fun lines(text: Element, style: ComputedStyle, width: Float): TextLayout? {
    val engine = text.Root?.TextEngine ?: return null
    val families = style.FontFamily.Families
    val names = System.Collections.Generic.List<String>()
    for (index in 0 until families.Count) names.Add(families[index].Name)
    val font = TextStyle().apply {
        FontFamilies = names
        FontSize = style.FontSize
        FontWeight = FontWeight(style.FontWeight.toInt())
        Locale = CultureInfo.CurrentUICulture.Name
    }
    val para = ParagraphStyle().apply {
        TextStyle = font
        LineHeight = AwAUI.Text.LineHeight.Pixels(style.LineHeight.Value)
        Direction = ParagraphDirection.LeftToRight
        OverflowWrap = AwAUI.Text.OverflowWrap.Anywhere
    }
    return engine.CreateLayout(text.TextContent, para, width + .01f)
}

// A text node's bounds only cover its glyphs. The surrounding paragraph
// supplies the wrap width, including the space available before the badge.
private fun Element.wrapWidth() = if (IsTextNode) Parent!!.BoundingRect.Width else BoundingRect.Width

// Preserve the original character through every pass of a resize. Re-sampling
// the first character after each pass would drift backwards on every rewrap.
internal class ReadingAnchor(private val scroll: ScrollController) {
    private var chapterId: String? = null
    private var paragraphId: String? = null
    private var character = 0
    private var gap = 0.0
    private var cachedText: Element? = null
    private var cachedStyle: ComputedStyle? = null
    private var cachedWidth = 0f
    private var cachedLayout: TextLayout? = null

    val valid get() = paragraphId != null
    val widthChanged get() = valid && cachedText?.let { it.IsAttached && it.wrapWidth() != cachedWidth } == true

    fun clear() {
        chapterId = null
        paragraphId = null
        cachedText = null
        cachedStyle = null
        cachedLayout = null
    }

    // Only the paragraph intersecting the top of the viewport needs shaping.
    private fun layout(text: Element): TextLayout? {
        val style = text.ComputedStyle ?: return null
        val box = text.BoundingRect
        val width = text.wrapWidth()
        if (width <= 0f || box.Height <= 0f) return null
        if (cachedText !== text || cachedWidth != width || cachedStyle !== style) {
            cachedText = text
            cachedStyle = style
            cachedWidth = width
            cachedLayout = lines(text, style, width)
        }
        val result = cachedLayout ?: return null
        return result.takeIf { it.LineCount > 0 && abs(it.Height - box.Height) <= 1f }
    }

    fun capture(visible: Double) {
        // A chapter boundary can have no complete line. Drop the prior
        // paragraph and its layout when the window moves past that chapter.
        captureLine(visible)
        if (!valid) clear()
    }

    private fun captureLine(visible: Double) {
        paragraphId = null
        val article = scroll.Element ?: return
        val origin = article.FirstChild?.BoundingRect?.Top ?: return
        if (scroll.OffsetY <= .5 || visible <= 0) return
        // The reading indicator can still belong to the previous chapter
        // when the first full line already belongs to the next one.
        for (i in 0 until article.ChildCount) {
            val chapter = article.Children[i]
            if (chapter.Id?.startsWith("section-") != true) continue
            val y = scroll.OffsetY - (chapter.BoundingRect.Top - origin)
            if (y >= chapter.BoundingRect.Height) continue
            if (y + visible <= 0 || abs(y) <= .5) return
            captureChapter(chapter, y, visible)
            if (valid) return
        }
    }

    private fun captureChapter(chapter: Element, y: Double, visible: Double) {
        val top = chapter.BoundingRect.Top
        val rows = chapter.Children
        var start = 0
        var end = chapter.ChildCount
        while (start < end) {
            val mid = (start + end) / 2
            if (rows[mid].BoundingRect.Bottom - top <= y) start = mid + 1 else end = mid
        }
        for (i in start until chapter.ChildCount) {
            val row = rows[i]
            if (row.BoundingRect.Top - top >= y + visible) break
            if (!row.HasClass("paragraph-row")) continue
            val text = row.FirstChild ?: continue
            val first = (text.BoundingRect.Top - top).toDouble()
            val lines = layout(text) ?: return
            var lo = 0
            var hi = lines.LineCount
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (first + lines.GetLine(mid).Top < y - .5) lo = mid + 1 else hi = mid
            }
            if (lo == lines.LineCount) continue
            val line = lines.GetLine(lo)
            gap = first + line.Top - y
            if (gap + line.Height > visible + .5) return
            chapterId = chapter.Id
            paragraphId = row.Id
            character = line.StartOffset
            return
        }
    }

    fun resolve(paged: Boolean): Double? {
        if (!valid) return null
        val article = scroll.Element ?: return null
        val origin = article.FirstChild?.BoundingRect?.Top ?: return null
        val text = cachedText?.takeIf { it.IsAttached && it.Parent?.Id == paragraphId }
            ?: findText(article) ?: return null
        val lines = layout(text) ?: return null
        var lo = 0
        var hi = lines.LineCount
        while (lo + 1 < hi) {
            val mid = (lo + hi) / 2
            if (lines.GetLine(mid).StartOffset <= character) lo = mid else hi = mid
        }
        val first = text.BoundingRect.Top - origin
        val line = lines.GetLine(lo)
        val y = (first + line.Top).toDouble()
        val room = (scroll.ViewportSize.Height - line.Height).coerceAtLeast(0f).toDouble()
        return if (paged) y else (y - minOf(gap, room)).coerceAtLeast(0.0)
    }

    fun target(row: Element, offset: Int): Double? {
        clear()
        chapterId = row.Parent?.Id
        paragraphId = row.Id
        character = offset
        gap = 0.0
        return resolve(true)
    }

    private fun findText(article: Element): Element? {
        for (i in 0 until article.ChildCount) {
            val chapter = article.Children[i]
            if (chapter.Id != chapterId) continue
            for (j in 0 until chapter.ChildCount) {
                val row = chapter.Children[j]
                if (row.Id == paragraphId) return row.FirstChild
            }
        }
        return null
    }
}
