package Legado

import System.Threading.CancellationToken
import System.Uri

data class ReviewQuery(val BookId: Long, val Index: Int, val Para: Int, val ParaData: String,
                       val Page: Int, val Cursor: String, val ReviewId: String) {
    fun Path(): String {
        if (BookId <= 0 || Index < 0 || Para == 0 || Para < -3 || Page <= 0)
            throw ReaderError("评论位置无效。")
        val reply = ReviewId.isNotEmpty()
        val endpoint = if (reply) "replies" else "detail"
        var path = "shelf/$BookId/review/$Index/$endpoint?para=$Para&page=$Page"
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
        More = page.HasMore && entries.size > before && (parent == null || entries.size < parent.TotalReplies)
        NextPage++
    }
}

// Independent request slots keep a late summary or reply from replacing a newer thread.
class ChapterReviews internal constructor(private val source: IReviewSource, page: Page, dispatch: (System.Action) -> Unit) {
    private val bookId = page.BookId
    private val index = page.Index
    private val summaryRequest = RequestSlot(dispatch)
    private val detailRequest = RequestSlot(dispatch)
    private var summary: ReviewSummary? = null

    fun Load(done: (ReviewSummary) -> Unit, fail: (String) -> Unit) {
        summaryRequest.run({ source.Summary(bookId, index, it) }, { summary = it; done(it) }, fail)
    }

    fun Read(para: Int, reviewId: String, page: Int, cursor: String, done: (ReviewPage) -> Unit, fail: (String) -> Unit) {
        val query = ReviewQuery(bookId, index, para, summary?.Key(para).orEmpty(), page, cursor, reviewId)
        detailRequest.run({ source.Comments(query, it) }, done, fail)
    }

    fun CancelThread() = detailRequest.cancel()

    fun Dispose() {
        detailRequest.close()
        summaryRequest.close()
    }
}
