package Legado

import System.DateTimeOffset
import System.StringComparer
import System.Linq.Enumerable

class ReaderError(message: String) : Exception(message) {
    var Status = 0
}

// Public CLR properties are the wire contract consumed by the JSON source generator.
// No record-style toString on objects carrying credentials.
class Book {
    var Id = 0L
    var Name = ""
    var Author: String? = null
    var OriginName: String? = null
    var CoverUrl: String? = null
    var CustomCoverUrl: String? = null
    var TotalChapterNum = 0
    var DurChapterTitle: String? = null
    var DurChapterIndex = 0
    var DurChapterPos = 0
    var DurChapterTime = 0L
    var HasReview = false
    var IsLocal = false
    var IsAudio = false
    var IsVideo = false
    var IsImage = false
    var BookUrl: String? = null

    val IsText get() = !(IsAudio || IsVideo || IsImage || IsLocal && BookUrl.orEmpty().endsWith(".pdf", ignoreCase = true))
    val Started get() = DurChapterIndex > 0 || DurChapterPos > 0 || !DurChapterTitle.isNullOrBlank()
    val Percent get() = if (TotalChapterNum <= 0) 0 else
        ((DurChapterIndex + DurChapterPos / 10000.0) * 100 / TotalChapterNum).coerceIn(0.0, 100.0).toInt()

    fun MoveTo(value: Progress) {
        DurChapterTitle = value.Title
        DurChapterIndex = value.Index
        DurChapterPos = value.Pos
        DurChapterTime = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
    }

    companion object {
        // Use closed LINQ calls: sortedWith's dynamic projection is not safe in NativeAOT.
        fun Order(books: Array<Book>, name: Boolean): Array<Book> {
            val source = System.Collections.Generic.List<Book>()
            for (book in books) source.Add(book)
            return if (name) Enumerable.ToArray<Book>(
                Enumerable.OrderBy<Book, String>(source, { it.Name }, StringComparer.CurrentCultureIgnoreCase))
            else Enumerable.ToArray<Book>(Enumerable.OrderByDescending<Book, Long>(source, { it.DurChapterTime }))
        }
    }
}

class Chapter(val Index: Int, val Title: String, val IsVolume: Boolean)
class Detail(val Book: Book, val Chapters: Array<Chapter>) {
    fun ResumeIndex(): Int {
        if (!Book.IsText) throw ReaderError("暂时只支持文字书，请在网页中打开这本书。")
        var last: Int? = null
        for (chapter in Chapters) {
            if (chapter.IsVolume) continue
            if (chapter.Index >= Book.DurChapterIndex) return chapter.Index
            last = chapter.Index
        }
        return last ?: throw ReaderError("这本书还没有可读章节，请先在网页更新目录。")
    }
}

class Page(val BookId: Long, val Index: Int, val Title: String, val Content: String,
           val PrevIndex: Int?, val NextIndex: Int?) {
    var AuthorText = ""
        private set
    var AuthorName = ""
        private set
    fun withNote(note: AuthorNote?): Page {
        AuthorText = note?.Text.orEmpty()
        AuthorName = note?.Name.orEmpty()
        return this
    }
    val Previous get() = PrevIndex ?: -1
    val Next get() = NextIndex ?: -1
}

class Progress(val Index: Int, val Pos: Int, val Title: String)
class Acknowledgement(val Ok: Boolean)
class Problem(val Error: String?)
class PublicConfig(val HasUsers: Boolean?, val Captcha: CaptchaConfig?)
class CaptchaConfig(val Provider: String, val Endpoint: String)
class Credentials(val Username: String, val Password: String, val CaptchaToken: String?)
class AuthResult(val Token: String, val User: Profile?)
class Me(val User: Profile?)
class Profile(val Id: Long, val Username: String)
class ChapterContent(val Index: Int, val Title: String, val Content: String, val Video: Boolean, val AuthorSay: AuthorNote?)
class AuthorNote(val Name: String?, val Text: String?)
class PendingJob(val Pending: String?)
