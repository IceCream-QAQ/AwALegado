package awalegado

import AwAUI.UI.Role
import AwAUI.UI.TextNode
import Legado.Book
import Legado.Blocks
import Legado.Page
import Legado.Session
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

// A section stays mounted as the reading position moves across its edges.
// Its measured height, paragraph numbers and review requests belong to this page.
internal class ChapterSection(
    val page: Page, session: Session, book: Book, onChange: (ChapterSection) -> Unit
) {
    val bounds = ref()
    val discussion = Discussion(session, book) { onChange(this) }
    private val paragraphs = page.Blocks()
    val marked = MarkedText(page, paragraphs)
    val height get() = bounds.Current?.BoundingRect?.Height?.toDouble() ?: 0.0
    val top get() = bounds.Current?.BoundingRect?.Top?.toDouble() ?: 0.0

    fun article(scope: UiScope, current: Boolean, song: Boolean, fontPx: Int, width: Int) = with(scope) {
        val prefix = if (current) "" else "chapter-${page.Index}-"
        val end = page.Next < 0
        val narrow = width < 540
        val inset = ((width - 270) / 8).coerceIn(16, 48)
        val titleSize = (width / 16).coerceIn(23, 28)
        VStack {
            HStack(10) {
                Text(page.Title).classes(if (song) "serif" else "sans").fontSize(titleSize).bold().expanded()
                    .id("${prefix}chapter-heading").css("line-height:${titleSize * 3 / 2}px;min-width:0;overflow-wrap:anywhere")
                    .configureElement { it.Role = Role.Heading }
                if (discussion.has(-1)) discussion.badge(this, -1, page.Title, prefix)
            }.fillWidth().fixed().css(if (narrow) "margin-bottom:18px" else "margin-bottom:27px")
            if (discussion.failure.isNotEmpty()) HStack(8) {
                Text("评论未加载　" + discussion.failure).classes("hint").single().expanded()
                Button("重试") { discussion.retrySummary() }.classes("link")
            }.fixed().css("margin-bottom:8px")
            val prose = if (song) "prose serif" else "prose"
            val typography = "line-height:${fontPx * 18 / 10}px;min-width:0;overflow-wrap:anywhere"
            for (para in paragraphs) {
                val inline = narrow && discussion.has(para.Number)
                val body = "　　" + para.Text
                HStack(6) {
                    if (inline) {
                        // A Text element is a separate paragraph in AwAUI. A text
                        // node shares the line boxes with the following button.
                        node(TextNode(body))
                        discussion.badge(this, para.Number, para.Text, prefix)
                    } else SelectableText(body).expanded().classes(prose).fontSize(fontPx).css(typography)
                    if (!narrow && discussion.supported) {
                        HStack {
                            if (discussion.has(para.Number)) discussion.badge(this, para.Number, para.Text, prefix)
                        }.width(55).fixed().css("justify-content:flex-end")
                    }
                }.classes(if (inline) "paragraph-row inlineReview $prose" else "paragraph-row")
                    .key(para.Number).id("paragraph-${page.Index}-${para.Number}")
                    .fillWidth().fixed().css("margin-bottom:${fontPx / 2}px")
                    .css(if (inline) "display:block;user-select:text;font-size:${fontPx}px;$typography" else "align-items:flex-end")
            }
            if (page.AuthorText.isNotBlank() || discussion.has(-3)) {
                VStack(6) {
                    HStack {
                        Text(page.AuthorName.ifBlank { "作家说" }).bold().single().expanded()
                        if (discussion.has(-3)) discussion.badge(this, -3, page.AuthorText, prefix)
                    }.fixed()
                    if (page.AuthorText.isNotBlank()) Text(page.AuthorText).classes("note").fillWidth().fixed()
                }.classes("plate").css("margin-top:16px;padding:13px").fixed()
            }
            if (discussion.has(-2)) HStack {
                discussion.badge(this, -2, page.Title, prefix)
            }.css("justify-content:center;margin-top:14px").fixed()
            HStack(10) {
                VStack {}.classes("rule").height(1).expanded()
                if (end) {
                    Icon("book-open-check").size(15)
                    Text("已是最后一章").fontSize(13).id("end-of-book")
                } else {
                    Text("本章完").fontSize(12)
                }
                VStack {}.classes("rule").height(1).expanded()
            }.css("margin-top:26px").classes("muted").fixed()
        }.key("chapter-${page.Index}").id("section-${page.Index}").ref(bounds)
            .fillWidth().fixed().css("max-width:764px;padding:${inset.coerceAtMost(40)}px ${inset}px 0")
            // Even a one-line final chapter can be brought to the top.
            .css(if (end) "min-height:100%;padding-bottom:56px" else "padding-bottom:4px")
    }
}
