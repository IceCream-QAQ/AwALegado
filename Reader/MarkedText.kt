package awalegado

import AwAUI.Color
import AwAUI.UI.Element
import AwAUI.UI.TextHighlightSpan
import AwAUI.UI.TextSelection
import Legado.Mark
import Legado.MarkText
import Legado.Page
import Legado.ParagraphBlock
import System.Text.StringBuilder
import System.Text.Json.JsonDocument
import kotlin.clr.byref

internal class Ink(val name: String, val rgb: Int) {
    val style = """{"fill":${rgb or (0x66 shl 24)}}"""
}
internal val inks = listOf(Ink("杏黄", 0xf5be38), Ink("薄荷", 0x41bc90), Ink("湖蓝", 0x679dfe), Ink("蔷薇", 0xed799a))

private fun inkColor(style: String): Color {
    var rgb = inks[0].rgb
    if (style.startsWith("{")) {
        try {
            val json = JsonDocument.Parse(style)
            try {
                val obj = json.RootElement
                val fill = try { obj.GetProperty("fill").GetInt32() } catch (_: System.Exception) { 0 }
                rgb = if (fill != 0) fill else obj.GetProperty("underline").GetProperty("color").GetInt32()
            } finally { json.Dispose() }
        } catch (_: System.Exception) { }
    }
    return Color(((rgb shr 16) and 255) / 255f, ((rgb shr 8) and 255) / 255f, (rgb and 255) / 255f, .39f)
}

private class Passage(val text: String, val start: Int) {
    val end get() = start + text.length
}
internal class TextTarget(val row: Element, val offset: Int)

// AwAUI lays out a two-character indent and sometimes an inline review button.
// Neither participates in the Web reader's chapter offsets.
internal class MarkedText(private val page: Page, blocks: Array<ParagraphBlock>) {
    private val passages = mutableMapOf<String, Passage>()
    private val text: String
    private var drawn = false

    init {
        val all = StringBuilder()
        for (p in blocks) {
            if (p.Text == "〔插图〕") continue
            passages["paragraph-${page.Index}-${p.Number}"] = Passage(p.Text, all.Length)
            all.Append(p.Text).Append('\n')
        }
        text = all.ToString()
    }

    private fun element(row: Element): Element? = if (row.HasClass("inlineReview")) row else row.FirstChild

    fun selected(section: Element, selection: TextSelection): MarkText? {
        var first = -1
        var last = -1
        for (i in 0 until section.ChildCount) {
            val row = section.Children[i]
            val p = passages[row.Id] ?: continue
            val node = element(row) ?: continue
            var start = 0
            var end = 0
            if (!selection.TryGetSelectionRange(node, byref(start), byref(end))) continue
            val a = (start - 2).coerceIn(0, p.text.length)
            val b = (end - 2).coerceIn(0, p.text.length)
            if (a >= b) continue
            if (first < 0) first = p.start + a
            last = p.start + b
        }
        if (first < 0 || last <= first) return null
        while (first < last && text[first].isWhitespace()) first++
        while (last > first && text[last - 1].isWhitespace()) last--
        if (last <= first) return null
        return MarkText().apply {
            ChapterIndex = page.Index
            ChapterName = page.Title.take(500)
            ChapterPos = first
            ChapterPosEnd = last
            BookText = text.substring(first, last)
            Style = inks[0].style
        }
    }

    private fun anchor(v: MarkText): Int {
        val quote = v.BookText
        if (quote.isBlank()) return -1
        val at = v.ChapterPos.coerceIn(0, text.length)
        if (text.startsWith(quote, at)) return at
        val after = text.indexOf(quote, at)
        val before = text.lastIndexOf(quote, at)
        return when {
            before < 0 -> after
            after < 0 -> before
            at - before <= after - at -> before
            else -> after
        }
    }

    fun target(section: Element, value: MarkText): TextTarget? {
        val at = anchor(value)
        if (at < 0) return null
        for (i in 0 until section.ChildCount) {
            val row = section.Children[i]
            val p = passages[row.Id] ?: continue
            if (at in p.start until p.end) return TextTarget(row, at - p.start + 2)
        }
        return null
    }

    fun paint(section: Element, selection: TextSelection, marks: List<Mark>) {
        val visible = marks.filter { it.Highlight && it.Value.ChapterIndex == page.Index }
        if (!drawn && visible.isEmpty()) return
        drawn = visible.isNotEmpty()
        val ranges = visible.map { anchor(it.Value) }
        val colors = visible.map { inkColor(it.Value.Style) }
        for (i in 0 until section.ChildCount) {
            val row = section.Children[i]
            val p = passages[row.Id] ?: continue
            val node = element(row) ?: continue
            val spans = System.Collections.Generic.List<TextHighlightSpan>()
            for (j in visible.indices) {
                val at = ranges[j]
                if (at < 0 || at >= p.end) continue
                val end = minOf(at + visible[j].Value.BookText.length, p.end)
                if (end > p.start) spans.Add(TextHighlightSpan(maxOf(at - p.start, 0) + 2, end - p.start + 2, colors[j], null))
            }
            if (spans.Count == 0) selection.ClearHighlights(node) else selection.SetHighlights(node, spans)
        }
    }
}
