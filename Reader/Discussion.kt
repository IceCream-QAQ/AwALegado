package awalegado

import AwAUI.UI.Role
import Legado.*
import Legado.Paging.ReviewSheet
import System.Globalization.StringInfo
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

private class CommentList(
    pictures: ReviewPictures, parent: ReviewItem? = null, val parentIndex: Int = -1,
    render: (UiScope, ReviewItem, Int) -> Unit
) {
    val feed = ReviewFeed(parent)
    val bounds = ref()
    var collapsedHeight = 0.0
    var rows by state(feed.Items)
    val content = ReviewRows({ pictures.list.Current }, { rows }, if (parent == null) 0 else 14, render)
    var fetching by state(false)
    var error by state("")
}

// Each chapter has one scroll view. Expanding a comment inserts a list below it.
internal class Discussion(private val session: Session, private val book: Book, private val reflow: () -> Unit) {
    private var requests: ChapterReviews? = null
    val pictures = ReviewPictures()
    private val avatars = ThumbnailList(false)
    private val voice = ReviewVoice()
    private var summary by state<ReviewSummary?>(null)
    private var summaryError by state("")
    private var para by state(0)
    private var excerpt by state("")
    private fun comments() = CommentList(pictures) { scope, item, index -> scope.entry(item, index) }
    private var main by state(comments())
    private val threads = mutableMapOf<ReviewItem, CommentList>()
    private var expanded by state(emptyList<CommentList>())
    val supported = book.HasReview && session.SupportsReviews
    val visible get() = para != 0
    val hasExpandedReplies get() = expanded.isNotEmpty()
    val ready get() = summary != null
    val failure get() = summaryError

    fun attach(page: Page) {
        dispose()
        summary = null
        summaryError = ""
        para = 0
        requests = session.Reviews(book, page)
        retrySummary()
    }

    fun retrySummary() {
        summaryError = ""
        requests?.Load({ summary = it; reflow() }, { summaryError = it; reflow() })
    }

    fun dispose() {
        requests?.Dispose()
        requests = null
        clearLists()
    }

    private fun clearLists() {
        stopVoice()
        requests?.CancelThread()
        threads.clear()
        expanded = emptyList()
        main = comments()
        pictures.clear()
        avatars.clear()
    }

    fun stopVoice() = voice.stop()

    fun count(number: Int) = summary?.Count(number) ?: 0
    fun has(number: Int) = summary?.Has(number) == true

    fun open(number: Int, text: String) {
        if (!ready) return
        val first = !visible
        clearLists()
        para = number
        excerpt = text
        if (first) reflow()
        load(main)
    }

    fun close() {
        if (!visible) return
        clearLists()
        para = 0
        reflow()
    }

    fun back() {
        val last = expanded.lastOrNull()
        if (last != null) collapse(last) else close()
    }

    private fun collapse(thread: CommentList) {
        if (thread.rows.any { voice.owns(it) }) stopVoice()
        requests?.Cancel(thread.feed)
        thread.fetching = false
        expanded = expanded.filter { it !== thread }
        main.content.restoreHeight(thread.parentIndex, thread.collapsedHeight)
    }

    private fun toggleReplies(item: ReviewItem, index: Int) {
        val thread = threads.getOrPut(item) {
            CommentList(pictures, item, index) { scope, row, n -> scope.reply(row, index, n) }
        }
        if (thread in expanded) return collapse(thread)
        thread.collapsedHeight = main.content.heightAt(index)
        expanded = expanded + thread
        if (thread.feed.NextPage == 1 && thread.feed.More) load(thread)
        // Near the bottom of the sheet, reveal just the beginning of the
        // replies. Never jump to the end of a long list or on a late response.
        val list = pictures.list.Current ?: return
        list.Root?.RequestAfterLayout {
            val top = thread.bounds.Current?.BoundingRect?.Top
            val view = list.BoundingRect
            if (top != null && top >= view.Top && top <= view.Bottom + 12f && thread in expanded) {
                val shift = top + minOf(88f, view.Height * .48f) - view.Bottom
                if (shift > 0f) list.ScrollController.JumpTo(0.0, list.ScrollController.OffsetY + shift)
            }
        }
    }

    fun layoutPictures() {
        if (!visible) return
        avatars.layout(session, pictures.list.Current)
        requests?.let { pictures.layout(it) }
    }

    private fun load(target: CommentList) {
        val reviews = requests ?: return
        if (target.fetching || !target.feed.More) return
        target.error = ""
        target.fetching = true
        reviews.Read(para, target.feed, { rows ->
            target.rows = rows
            target.fetching = false
        }, { why -> target.fetching = false; target.error = why })
    }

    private fun caption(number: Int) = when (number) {
        -1 -> "章评"
        -2 -> "章末评论"
        -3 -> "作家说评论"
        else -> "第 $number 段"
    }

    fun badge(scope: UiScope, number: Int, text: String, prefix: String) = with(scope) {
        val n = count(number)
        Button(action = { open(number, text) }) {
            HStack(4) {
                Icon("message-circle").size(14)
                if (number < 0) Text(if (number == -3) "评论" else caption(number)).fontSize(12)
                if (n > 0) Text(if (n > 999) "999+" else "$n").fontSize(12)
            }
        }.classes(if (number == para) "comment selectedComment" else "comment")
            .id("${prefix}review-$number").accessibilityLabel("${caption(number)}，$n 条评论")
            .pressed(number == para)
    }

    private fun UiScope.avatar(item: ReviewItem, id: String, size: Int) {
        val position = avatars.bind(item, book.Id, item.Avatar)
        val image = position?.image
        val frame = VStack {
            if (image?.ready != true)
                Text(StringInfo.GetNextTextElement(item.Author.trim())).fontSize(size / 2)
                    .single().id("$id-letter")
            if (image != null && !image.failed) Image(image).size(size).key("avatar").id(id)
                .cornerRadius(size / 2).css("position:absolute;left:0;top:0;object-fit:cover")
                .accessibilityLabel(item.Author + "的头像")
        }.size(size).cornerRadius(size / 2).classes("avatar").css("position:relative;overflow:hidden").fixed()
        if (position != null) frame.ref(position.bounds)
    }

    private fun UiScope.byline(item: ReviewItem, id: String, reply: Boolean = false) {
        HStack(8) {
            avatar(item, id, if (reply) 22 else 28)
            VStack(2) {
                Text(item.Author).single().bold()
                val time = item.Time.orEmpty()
                if (time.isNotBlank()) Text(time).classes("hint").single()
            }.expanded().css("min-width:0")
            if (item.Likes > 0) HStack(4) {
                Icon("thumbs-up").size(13)
                Text("${item.Likes}")
            }.classes("hint")
        }.fixed()
    }

    private fun UiScope.content(item: ReviewItem, id: String, preview: Boolean = false) {
        if (preview) pictures.body(this, item, id, "hint", item.Author + "  ")
        else pictures.body(this, item, id)
        if (!item.AudioUrl.isNullOrBlank()) voice.control(this, item, id) {
            val host = pictures.list.Current?.Root?.Host
            val reviews = requests
            if (visible && host != null && reviews != null) voice.toggle(item, host, reviews)
        }
    }

    private fun UiScope.entry(item: ReviewItem, index: Int) {
        VStack(8) {
            byline(item, "comment-avatar-$index")
            content(item, "comment-body-$index")
            if (item.TotalReplies > 0 && (!item.Replies.isNullOrEmpty() || !item.Id.isNullOrEmpty()))
                replies(item, index)
        }.fillWidth().fixed().key("review-row-$index").css("padding:15px 0;border-bottom:1px solid var(--line)")
    }

    private fun UiScope.reply(reply: ReviewItem, index: Int, n: Int) {
        VStack(4) {
            byline(reply, "reply-avatar-$index-$n", true)
            content(reply, "reply-body-$index-$n")
        }.fillWidth().fixed()
    }

    private fun UiScope.replies(item: ReviewItem, index: Int) {
        val thread = threads[item]
        val open = expanded.any { it === thread }
        val preview = item.Replies?.firstOrNull()
        if (!open && preview != null) {
            HStack(6) {
                avatar(preview, "preview-avatar-$index", 20)
                VStack { content(preview, "preview-$index", true) }.expanded().css("min-width:0")
            }.key("preview-$index").fillWidth().fixed().css("border-left:2px solid var(--input);padding-left:8px")
        }
        val label = if (open) "收起回复" else "展开 ${item.TotalReplies} 条回复"
        HStack {
            Button(action = { toggleReplies(item, index) }) {
                HStack(5) {
                    Icon(if (open) "chevron-up" else "chevron-down").size(14)
                    Text(label)
                }
            }.classes("link").id("replies-$index").accessibilityLabel(label).configureElement {
                it.Attributes["aria-expanded"] = if (open) "true" else "false"
                if (open) it.Attributes["aria-controls"] = "reply-list-$index"
            }
            Spacer()
        }.key("toggle-$index").fixed()
        if (!open || thread == null) return
        VStack(14) {
            if (thread.rows.isNotEmpty()) node(thread.content)
            when {
                thread.fetching -> Text("正在加载回复…").key("reply-loading").classes("hint").fixed()
                thread.error.isNotEmpty() -> VStack(4) {
                    Text(thread.error).classes("note").fillWidth().id("reply-error-$index")
                    Button("重试加载回复") { load(thread) }.classes("link").id("reply-retry-$index")
                }.fixed()
                thread.rows.isEmpty() -> Text("暂无回复").classes("hint").fixed()
                thread.feed.More -> Button("加载更多回复") { load(thread) }
                    .classes("link").id("reply-more-$index").css("align-self:flex-start")
            }
        }.key("reply-list-$index").id("reply-list-$index").ref(thread.bounds).fixed()
            .css("margin-left:13px;padding-left:14px;border-left:1px solid var(--input);min-width:0")
    }

    private fun UiScope.categories(inHeader: Boolean) {
        HStack(3) {
            for (target in listOf(-1, -2, -3)) {
                if (has(target)) {
                    val label = if (target == -3) "作家说" else if (target == -2) "章末" else "章评"
                    val n = count(target)
                    Button("$label " + if (n > 999) "999+" else n.toString()) { open(target, "") }
                        .segment(para == target).expanded().id("switch-$target")
                        .accessibilityLabel("$label，$n 条评论")
                }
            }
        }.classes("segments").css(if (inHeader) "width:300px" else "margin-bottom:10px")
    }

    fun panel(scope: UiScope, viewport: Viewport, sheet: ReviewSheet) = with(scope) {
        val overlay = !viewport.dockReviews
        val title = caption(para)
        val total = count(para)
        val short = overlay && viewport.height < 480
        val margin = ((viewport.width - 600) / 2).coerceAtLeast(6)
        val showCategories = has(-1) || has(-2) || has(-3)
        val inline = short && viewport.width >= 540 && showCategories
        if (overlay) Button("") { sheet.Dismiss() }
            .id("dismiss-reviews").key("reviews-scrim").accessibilityLabel("关闭评论")
            .classes("reviewScrim").css("position:fixed;left:0;top:0;width:100%;height:100%").ref(sheet.Scrim)
        VStack {
            if (overlay) HStack {
                VStack {}.width(38).height(5).cornerRadius(3).classes("reviewGrip")
            }.fillWidth().height(if (short) 14 else 22).fixed().id("review-handle")
                .css("justify-content:center;align-items:center")
            HStack(7) {
                Text(title).classes("heading").id("review-title")
                if (total > 0) Text("$total").classes("hint")
                Spacer()
                if (inline) {
                    categories(true)
                    Spacer()
                }
                symbol("x", "关闭评论") { if (overlay) sheet.Dismiss() else close() }.id("close-reviews")
            }.height(if (overlay && !inline) 44 else 50).fixed().id("review-header")
                .css(if (inline) "margin-bottom:8px;align-items:center" else "")
            if (showCategories && !inline) categories(false)
            ScrollView {
                if (excerpt.isNotBlank()) {
                    val quote = Text(if (excerpt.length > 90) excerpt.take(89) + "…" else excerpt)
                        .classes("plate note").padding(if (short) 8 else 12).fillWidth().fixed()
                    if (short) quote.single()
                }
                if (main.rows.isNotEmpty()) node(main.content)
                // Keep the loading row distinct from the footer. Otherwise
                // scroll anchoring can follow the reused Text to the very end.
                if (main.fetching) Text("正在加载…").key("review-loading").classes("note").padding(12).fixed()
                else if (main.error.isNotEmpty()) {
                    Text(main.error).classes("note").css("margin:14px 0 8px").fixed().id("comment-error")
                    Button("重新加载") { load(main) }.classes("outline").id("review-retry")
                } else if (main.rows.isEmpty()) {
                    VStack(9) {
                        Icon("message-circle").size(24)
                        Text("暂无评论")
                    }.classes("muted").css("align-items:center;padding:40px 0").fixed().id("no-comments")
                } else if (main.feed.More) {
                    Button("加载更多") { load(main) }.classes("outline").fillWidth()
                        .css("margin-top:14px").id("review-more")
                } else Text("已显示全部").key("review-end").classes("hint").padding(14).css("text-align:center").fixed().id("comments-end")
            }.expanded().key("thread-$para").id("review-list")
                .ref(pictures.list)
                .css(if (overlay) "overscroll-behavior-y:none" else "")
                .css("min-height:0;padding-bottom:12px")
        }.classes(if (overlay) "discussion reviewSheet" else "discussion").key("reviews").id("reviews")
            .css(if (overlay) "left:${margin}px;width:${viewport.width - margin * 2}px;height:${if (short) 82 else 72}%"
                 else "width:${viewport.reviewsWidth}px")
            .configureElement {
                it.Role = if (overlay) Role.Dialog else Role.Region
                it.AriaLabel = title
                if (overlay) {
                    it.Ref = sheet.Panel
                    it.Attributes["aria-modal"] = "true"
                }
            }
    }
}
