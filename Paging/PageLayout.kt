package Legado.Paging

import AwAUI.UI.Element
import AwAUI.UI.ScrollController
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal class Leaf(val chapter: Element, val chapterTop: Double, val top: Double, val height: Float)

// Measure the mounted paragraphs. Scroll offsets and page turns share the same
// coordinate system even when a paragraph is taller than a screen.
internal fun measure(scroll: ScrollController, lineHeight: Int, pageBreak: Double?): List<Leaf> {
    val article = scroll.Element ?: return emptyList()
    val view = scroll.ViewportSize.Height.toDouble()
    if (view < 1) return emptyList()
    val available = max(1.0, view - min(12.0, view * 0.04))
    val pages = mutableListOf<Leaf>()
    var origin: Float? = null
    for (index in 0 until article.ChildCount) {
        val chapter = article.Children[index]
        if (chapter.Id?.startsWith("section-") != true) continue
        val bounds = chapter.BoundingRect
        val height = bounds.Height.toDouble()
        if (height <= 0) continue
        if (origin == null) origin = bounds.Top
        val top = (bounds.Top - origin).toDouble()
        val boundary = if (pageBreak == null) -1.0 else pageBreak - top
        var rowIndex = 0
        var y = 0.0
        while (y < height) {
            var end = if (height - y <= view) height else y + available
            // Keep the rewrapped line as a page boundary for turns in both
            // directions. Never advance the row cursor past this boundary.
            if (boundary > y + .5 && boundary <= end) {
                end = boundary
            } else if (end < height) {
                while (rowIndex < chapter.ChildCount) {
                    val row = chapter.Children[rowIndex]
                    val rect = row.BoundingRect
                    val rowTop = (rect.Top - bounds.Top).toDouble()
                    if (rowTop >= end) {
                        // The only space before the pinned row is a paragraph
                        // margin. Do not make an extra page containing that gap.
                        if (rowTop == boundary) end = boundary
                        break
                    }
                    if (rect.Bottom - bounds.Top <= end) {
                        rowIndex++
                        continue
                    }
                    var cut = rowTop
                    val text = row.FirstChild
                    if (row.HasClass("paragraph-row") && text != null) {
                        val first = (text.BoundingRect.Top - bounds.Top).toDouble()
                        val lines = floor((end - first) / lineHeight)
                        if (lines > 0) {
                            cut = first + lines * lineHeight
                            // If the inline button wrapped, keep the last text
                            // line with it. Its touch box extends beyond the ink.
                            if (row.ChildCount > 1) {
                                val orphan = if (text.IsTextNode) cut >= text.BoundingRect.Bottom - bounds.Top - .5
                                    else cut > row.LastChild!!.BoundingRect.Top - bounds.Top
                                if (orphan) cut -= lineHeight
                            }
                        }
                    }
                    if (cut > y + 1) end = cut
                    break
                }
            }
            pages.add(Leaf(chapter, top, top + y, (end - y).toFloat()))
            if (rowIndex == chapter.ChildCount) break // skip trailing padding
            y = end
        }
    }
    return pages
}

internal fun locate(pages: List<Leaf>, y: Double): Int {
    for (i in pages.lastIndex downTo 0) {
        val page = pages[i]
        // Positions on the server are rounded to 1/10000 of a chapter.
        if (page.top <= y + max(1.0, page.chapter.BoundingRect.Height / 20000.0)) return i
    }
    return 0
}
