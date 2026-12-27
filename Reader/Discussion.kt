package awalegado

import AwAUI.UI.Role
import Legado.*
import Legado.Paging.ReviewSheet
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

// Each mounted chapter owns its summary, reply thread and request lifetime.
internal class Discussion(private val session: Session, private val book: Book, private val reflow: () -> Unit) {
    private var requests: ChapterReviews? = null
    private var summary by state<ReviewSummary?>(null)
    private var summaryError by state("")
    private var para by state(0)
    private var excerpt by state("")
    private var parent by state<ReviewItem?>(null)
    private var main = ReviewFeed()
    private var replies = ReviewFeed()
    private var rows by state(emptyArray<ReviewItem>())
    private var fetching by state(false)
    private var error by state("")
    private val feed get() = if (parent == null) main else replies
    val supported = book.HasReview && (session.IsAccount || session.IsSample)
    val visible get() = para != 0
    val inReplies get() = parent != null
    val ready get() = summary != null
    val failure get() = summaryError

    fun attach(page: Page) {
        dispose()
        summary = null
        summaryError = ""
        para = 0
        parent = null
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
    }

    fun count(number: Int) = summary?.Count(number) ?: 0
    fun has(number: Int) = summary?.Has(number) == true

    fun open(number: Int, text: String) {
        if (!ready) return
        val first = !visible
        requests?.CancelThread()
        para = number
        excerpt = text
        parent = null
        main = ReviewFeed()
        rows = emptyArray<ReviewItem>()
        error = ""
        fetching = false
        if (first) reflow()
        load()
    }

    fun close() {
        if (!visible) return
        requests?.CancelThread()
        para = 0
        parent = null
        rows = emptyArray<ReviewItem>()
        fetching = false
        error = ""
        reflow()
    }

    fun back() {
        if (parent == null) { close(); return }
        requests?.CancelThread()
        parent = null
        fetching = false
        error = ""
        rows = main.Items
    }

    private fun thread(item: ReviewItem) {
        requests?.CancelThread()
        parent = item
        replies = ReviewFeed(item)
        rows = replies.Items
        fetching = false
        error = ""
        if (replies.More) load()
    }

    private fun load() {
        if (fetching || !feed.More) return
        val target = feed
        error = ""
        fetching = true
        requests?.Read(para, target.ParentId, target.NextPage, target.Cursor, { data ->
            target.AppendPage(data)
            rows = target.Items
            fetching = false
        }, { why -> fetching = false; error = why })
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

    private fun UiScope.entry(item: ReviewItem, index: Int, canOpen: Boolean) {
        VStack(8) {
            HStack(8) {
                VStack {
                    Icon("user-round").size(15)
                }.size(28).cornerRadius(14).classes("avatar").fixed()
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
            SelectableText(item.Body).classes("commentBody").fillWidth().fixed().id("comment-body-$index")
            if (canOpen && item.TotalReplies > 0) {
                val preview = item.Replies?.firstOrNull()
                if (preview != null) {
                    Text(preview.Author + "  " + preview.Body).classes("hint").single()
                        .css("border-left:2px solid var(--input);padding-left:8px")
                }
                if (!item.Replies.isNullOrEmpty() || !item.Id.isNullOrEmpty()) HStack {
                    Button(action = { thread(item) }) {
                        HStack(4) {
                            Text("查看 ${item.TotalReplies} 条回复")
                            Icon("chevron-right").size(13)
                        }
                    }.classes("link").id("replies-$index")
                    Spacer()
                }.fixed()
            }
        }.fillWidth().fixed().css("padding:15px 0;border-bottom:1px solid var(--line)")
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
        val replying = parent
        val title = if (replying != null) "回复" else caption(para)
        val total = replying?.TotalReplies ?: count(para)
        val short = overlay && viewport.height < 480
        val margin = ((viewport.width - 600) / 2).coerceAtLeast(6)
        val showCategories = replying == null && (has(-1) || has(-2) || has(-3))
        val inline = short && viewport.width >= 540 && showCategories
        if (overlay) Button("") { sheet.Dismiss() }
            .id("dismiss-reviews").key("reviews-scrim").accessibilityLabel("关闭评论")
            .classes("reviewScrim").css(viewport.reviewBackdrop).ref(sheet.Scrim)
        VStack {
            if (overlay) HStack {
                VStack {}.width(38).height(5).cornerRadius(3).classes("reviewGrip")
            }.fillWidth().height(if (short) 14 else 22).fixed().id("review-handle")
                .css("justify-content:center;align-items:center")
            HStack(7) {
                if (replying != null) symbol("chevron-left", "返回评论") { back() }.id("review-back")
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
                if (replying != null) VStack(5) {
                    Text(replying.Author).bold().single()
                    Text(replying.Body).classes("note").fillWidth()
                }.classes("plate").padding(12).fixed()
                else if (excerpt.isNotBlank()) {
                    val quote = Text(if (excerpt.length > 90) excerpt.take(89) + "…" else excerpt)
                        .classes("plate note").padding(if (short) 8 else 12).fillWidth().fixed()
                    if (short) quote.single()
                }
                for ((index, item) in rows.withIndex()) entry(item, index, replying == null)
                if (fetching) Text("正在加载…").classes("note").padding(12).fixed()
                else if (error.isNotEmpty()) {
                    Text(error).classes("note").css("margin:14px 0 8px").fixed().id("comment-error")
                    Button("重新加载") {
                        if (parent == null) open(para, excerpt) else load()
                    }.classes("outline").id("review-retry")
                } else if (rows.isEmpty()) {
                    VStack(9) {
                        Icon("message-circle").size(24)
                        Text(if (replying == null) "暂无评论" else "暂无回复")
                    }.classes("muted").css("align-items:center;padding:40px 0").fixed().id("no-comments")
                } else if (feed.More) {
                    Button("加载更多") { load() }.classes("outline").fillWidth()
                        .css("margin-top:14px").id("review-more")
                } else Text("已显示全部").classes("hint").padding(14).css("text-align:center").fixed().id("comments-end")
            }.expanded().key("thread-$para-${replying != null}").id("review-list")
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
