package Legado

import System.Collections.Generic.Dictionary
import System.Text.Encoding
import System.Threading.CancellationToken

internal class Samples : ILibrary, IReviewSource {
    private val details = mutableListOf<Detail>()
    private val pages = mutableListOf<Array<Page>>()

    init {
        val text = Encoding.UTF8.GetString(Resources.Read("Samples.txt")).replace("\r\n", "\n")
        for (block in text.split("@@ ")) {
            if (block.isBlank()) continue
            val parts = block.trim().split("\n## ")
            val meta = parts.first().split('|')
            val id = details.size.toLong() + 1
            val book = Book().apply {
                Id = id
                HasReview = id == 1L
                Name = meta[0]
                Author = meta[1]
                OriginName = "试读"
                TotalChapterNum = parts.size - 1
            }
            val content = Array(book.TotalChapterNum) { index ->
                val chapter = parts[index + 1]
                Page(id, index, chapter.substringBefore('\n').trim(), chapter.substringAfter('\n').trim(),
                    if (index > 0) index - 1 else null, if (index + 1 < book.TotalChapterNum) index + 1 else null)
            }
            pages.add(content)
            details.add(Detail(book, Array(content.size) { Chapter(it, content[it].Title, false) }))
        }
    }

    override suspend fun Shelf(ct: CancellationToken) = details.map { it.Book }.toTypedArray()
    override suspend fun Details(bookId: Long, ct: CancellationToken) = details[bookId.toInt() - 1]
    override suspend fun Read(bookId: Long, index: Int, ct: CancellationToken) = pages[bookId.toInt() - 1][index]
    override suspend fun Save(bookId: Long, progress: Progress, ct: CancellationToken) {}

    override suspend fun Summary(id: Long, index: Int, ct: CancellationToken): ReviewSummary {
        val counts = Dictionary<Int, Int>()
        counts[-1] = 3
        counts[2] = 3
        counts[4] = 1
        counts[-2] = 1
        return ReviewSummary(counts, Dictionary<Int, String>())
    }

    private fun note(id: String, name: String, body: String) = ReviewItem().apply {
        Id = id
        Name = name
        Content = body
    }

    override suspend fun Comments(query: ReviewQuery, ct: CancellationToken): ReviewPage {
        val preview = note("a", "迟夏", "我也这样想。")
        if (query.ReviewId.isNotEmpty()) return ReviewPage(arrayOf(preview,
            note("b", "岛屿", "再读一遍，原来前面已经埋了伏笔。").apply { ReplyToName = "小满" }), null, false)
        if (query.Page > 1) return ReviewPage(arrayOf(
            note("3", "安禾", "读完我也想给远方的朋友寄封手写信了。").apply { Time = "周日" }), null, false)
        val text = if (query.Index == 0 && query.Para == 2) "猫把人领到邮局，再把票还给他。看来它才是这里最熟悉航班的邮差。"
            else "读到这里，已经能听见木船靠岸的声音了。"
        val first = note("1", "小满", text).apply {
            Time = "昨天"
            LikeCount = 12
            ReplyCount = 2
            Replies = arrayOf(preview)
        }
        if (query.Para != -1 && query.Para != 2) return ReviewPage(arrayOf(first), null, false)
        val second = note("2", "泊舟", "喜欢这样的叙述，像从一个很慢的梦里醒来。").apply {
            Time = "周一"
            LikeCount = 5
        }
        return ReviewPage(arrayOf(first, second), null, true)
    }
}
