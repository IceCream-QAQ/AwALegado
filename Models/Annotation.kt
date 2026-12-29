package Legado

// Bookmarks use the chapter ratio. Highlights use UTF-16 offsets in the text
// paragraphs separated by one LF. Never convert either into screen coordinates.
class MarkText {
    var ChapterIndex = 0
    var ChapterName = ""
    var ChapterPos = 0
    var ChapterPosEnd = 0
    var BookText = ""
    var Note = ""
    var Style = ""

    fun same(other: MarkText?) = other != null && ChapterIndex == other.ChapterIndex &&
        ChapterName == other.ChapterName && ChapterPos == other.ChapterPos &&
        ChapterPosEnd == other.ChapterPosEnd && BookText == other.BookText &&
        Note == other.Note && Style == other.Style

    fun edited(note: String, style: String = Style) = MarkText().also {
        it.ChapterIndex = ChapterIndex
        it.ChapterName = ChapterName
        it.ChapterPos = ChapterPos
        it.ChapterPosEnd = ChapterPosEnd
        it.BookText = BookText
        it.Note = note
        it.Style = style
    }
}

class Mark {
    var Id = ""
    var Highlight = false
    var Value = MarkText()
    var Modified = 0L
    var Deleted = false
    var Conflict = false
    // A durable outbox: Base is the last acknowledged server value. Sending
    // survives a lost response or process exit between POST and local commit.
    var RemoteId = 0L
    var Base: MarkText? = null
    var Sending: MarkText? = null
}

class Notebook {
    var Id = ""
    var Title = ""
    var Items = emptyArray<Mark>()
}

class WebMark {
    var Id = 0L
    var BookId = 0L
    var ChapterIndex = -1
    var ChapterName = ""
    var ChapterPos = -1
    var ChapterPosEnd = -1
    var BookText = ""
    var Content: String? = null
    var Note: String? = null
    var Style = ""
    var CreatedAt = 0L
}

class BookmarkBody(val ChapterIndex: Int, val ChapterName: String, val ChapterPos: Int,
                   val BookText: String, val Content: String)
class HighlightBody(val ChapterIndex: Int, val ChapterName: String, val ChapterPos: Int,
                    val ChapterPosEnd: Int, val BookText: String, val Note: String, val Style: String)
class BookmarkEdit(val Content: String)
class HighlightEdit(val Note: String, val Style: String)
class DeleteMarks(val Ids: Array<Long>)
