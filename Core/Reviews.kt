package Legado

import System.Threading.CancellationToken
import System.Threading.SemaphoreSlim
import System.Threading.Tasks.*
import System.Uri

data class ReviewQuery(val BookId: Long, val Index: Int, val Para: Int, val ParaData: String,
                       val Page: Int, val Cursor: String, val ReviewId: String) {
    fun Path(openApi: Boolean = false): String {
        if (BookId <= 0 || Index < 0 || Para == 0 || Para < -3 || Page <= 0)
            throw ReaderError("评论位置无效。")
        val reply = ReviewId.isNotEmpty()
        val endpoint = if (reply) "replies" else "detail"
        val root = if (openApi) "books" else "shelf"
        var path = "$root/$BookId/review/$Index/$endpoint?para=$Para&page=$Page"
        if (ParaData.isNotEmpty()) path += "&paraData=" + Uri.EscapeDataString(ParaData)
        if (reply) path += "&reviewId=" + Uri.EscapeDataString(ReviewId)
        else if (Cursor.isNotEmpty()) path += "&cursor=" + Uri.EscapeDataString(Cursor)
        return path
    }
}

interface IReviewSource {
    suspend fun Summary(id: Long, index: Int, ct: CancellationToken): ReviewSummary
    suspend fun Comments(query: ReviewQuery, ct: CancellationToken): ReviewPage
}

internal fun checkedReviews(data: ReviewPage): ReviewPage {
    val items: Array<out ReviewItem?> = data.Items
    if (items.any { it == null }) throw System.Text.Json.JsonException()
    return data
}

// A separate feed per target. Inline replies may overlap the first results page.
class ReviewFeed(private val parent: ReviewItem? = null) {
    private val seen = mutableSetOf<String>()
    private val entries = mutableListOf<ReviewItem>()
    var NextPage = 1
        private set
    var Cursor = ""
        private set
    val ParentId get() = parent?.Id.orEmpty()
    val Items get() = entries.toTypedArray()
    var More = true
        private set

    init {
        if (parent != null) {
            parent.Replies?.let { append(it) }
            More = ParentId.isNotEmpty() && entries.size < parent.TotalReplies
        }
    }

    private fun append(items: Array<out ReviewItem?>) {
        for (row in items) {
            if (row == null) continue
            val id = row.Id
            if (id.isNullOrEmpty() || seen.add(id)) entries.add(row)
        }
    }

    fun AppendPage(page: ReviewPage) {
        val before = entries.size
        append(page.Items)
        Cursor = page.NextCursor.orEmpty()
        // A source may include the entire first replies page as a preview.
        // Allow the next page in that case, but stop on later repeated pages.
        val previewPage = parent != null && NextPage == 1 && before > 0 && page.Items.isNotEmpty()
        More = page.HasMore && (entries.size > before || previewPage) && (parent == null || entries.size < parent.TotalReplies)
        NextPage++
    }
}

// The main list and each expanded comment can be loading independently.
class ChapterReviews internal constructor(private val source: IReviewSource, page: Page, private val dispatch: (System.Action) -> Unit) {
    private val bookId = page.BookId
    private val index = page.Index
    private val summaryRequest = RequestSlot(dispatch)
    private val lists = mutableMapOf<ReviewFeed, RequestSlot>()
    private val imageLimit = SemaphoreSlim(3, 3)
    private var summary: ReviewSummary? = null

    fun Load(done: (ReviewSummary) -> Unit, fail: (String) -> Unit) {
        summaryRequest.run({ source.Summary(bookId, index, it) }, { summary = it; done(it) }, fail)
    }

    fun Read(para: Int, feed: ReviewFeed, done: (Array<ReviewItem>) -> Unit, fail: (String) -> Unit) {
        val query = ReviewQuery(bookId, index, para, summary?.Key(para).orEmpty(), feed.NextPage, feed.Cursor, feed.ParentId)
        val slot = lists.getOrPut(feed) { RequestSlot(dispatch) }
        slot.run({ source.Comments(query, it) }, { feed.AppendPage(it); done(feed.Items) }, fail)
    }

    // Each visible image has independent cancellation. Scrolling a picture
    // out of range must not cancel a page of comments or another image.
    fun Image(part: ReviewPart, done: (UByteArray) -> Unit, fail: () -> Unit): () -> Unit {
        val slot = RequestSlot(dispatch)
        slot.run({
            imageLimit.WaitAsync(it).await()
            try {
                if (part.Url.startsWith("data:", true)) inlineImage(part.Url)
                else (source as? AccountLibrary)?.ReviewImage(bookId, part, it)
                    ?: throw ReaderError("评论图片不可用。")
            } finally { imageLimit.Release() }
        }, { slot.close(); done(it) }, { slot.close(); fail() })
        return { slot.close() }
    }

    fun Audio(url: String, done: (VoiceRecording) -> Unit, fail: (String) -> Unit): () -> Unit {
        val slot = RequestSlot(dispatch)
        slot.run({ VoiceLoader().Load(url, it) }, { slot.close(); done(it) }, { slot.close(); fail(it) })
        return { slot.close() }
    }

    fun Cancel(feed: ReviewFeed) { lists.remove(feed)?.close() }

    fun CancelThread() {
        for (slot in lists.values) slot.close()
        lists.clear()
    }

    fun Dispose() {
        CancelThread()
        summaryRequest.close()
    }
}
