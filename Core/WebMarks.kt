package Legado

import System.Net.Http.Json.JsonContent
import System.Text.Json.JsonException
import System.Threading.CancellationToken

interface IAnnotatedLibrary {
    val Marks: IMarkSource
}

class RemoteMark(val Id: Long, val Value: MarkText, val Created: Long)

interface IMarkSource {
    val Scope: String
    suspend fun List(book: Long, highlight: Boolean, ct: CancellationToken): Array<RemoteMark>
    suspend fun Add(book: Long, highlight: Boolean, value: MarkText, ct: CancellationToken): RemoteMark
    suspend fun Edit(id: Long, highlight: Boolean, value: MarkText, ct: CancellationToken)
    suspend fun Delete(id: Long, highlight: Boolean, ct: CancellationToken)
}

// Independent providers exchange stable local IDs, never a Legado row id, key or
// session. Each provider owns its cursor. No other cloud is enabled by default.
class CloudMark(val Id: String, val Highlight: Boolean, val Value: MarkText, val Deleted: Boolean, val Modified: Long)
class CloudChanges(val Cursor: String, val Items: Array<CloudMark>)
interface IAnnotationCloud {
    val ProviderId: String
    suspend fun Exchange(bookUuid: String, cursor: String, local: Array<CloudMark>, ct: CancellationToken): CloudChanges
}

internal class WebMarks(private val client: Transport, override val Scope: String, private val ticket: String?) : IMarkSource {
    private fun kind(highlight: Boolean) = if (highlight) "highlights" else "bookmarks"
    private fun path(book: Long, highlight: Boolean) =
        (if (ticket == null) "books/" else "shelf/") + book + "/" + kind(highlight)

    private fun checked(item: WebMark?, book: Long, highlight: Boolean): RemoteMark {
        if (item == null || item.BookId != book || item.Id <= 0 || item.ChapterIndex < 0 || item.ChapterPos < 0 ||
            (highlight && (item.ChapterPosEnd <= item.ChapterPos || item.BookText.isEmpty())) ||
            (!highlight && item.ChapterPos > 10000)) throw JsonException()
        val v = MarkText()
        v.ChapterIndex = item.ChapterIndex
        v.ChapterName = item.ChapterName
        v.ChapterPos = item.ChapterPos
        v.BookText = item.BookText
        v.Note = (if (highlight) item.Note else item.Content) ?: throw JsonException()
        if (highlight) {
            v.ChapterPosEnd = item.ChapterPosEnd
            v.Style = item.Style
        }
        return RemoteMark(item.Id, v, item.CreatedAt)
    }

    override suspend fun List(book: Long, highlight: Boolean, ct: CancellationToken): Array<RemoteMark> {
        val items = client.send(path(book, highlight), Wire.Default.WebMarkArray, ct, ticket)
        return checkedList(items, book, highlight)
    }

    private fun checkedList(items: Array<WebMark>, book: Long, highlight: Boolean): Array<RemoteMark> {
        val seen = mutableSetOf<Long>()
        return items.map {
            val row = checked(it, book, highlight)
            if (!seen.add(row.Id)) throw JsonException()
            row
        }.toTypedArray()
    }

    override suspend fun Add(book: Long, highlight: Boolean, value: MarkText, ct: CancellationToken): RemoteMark {
        val body = if (highlight) JsonContent.Create(HighlightBody(value.ChapterIndex, value.ChapterName,
            value.ChapterPos, value.ChapterPosEnd, value.BookText, value.Note, value.Style), Wire.Default.HighlightBody)
        else JsonContent.Create(BookmarkBody(value.ChapterIndex, value.ChapterName, value.ChapterPos,
            value.BookText, value.Note), Wire.Default.BookmarkBody)
        return checked(client.send(path(book, highlight), Wire.Default.WebMark, ct, ticket, body = body), book, highlight)
    }

    override suspend fun Edit(id: Long, highlight: Boolean, value: MarkText, ct: CancellationToken) {
        val body = if (highlight) JsonContent.Create(HighlightEdit(value.Note, value.Style), Wire.Default.HighlightEdit)
            else JsonContent.Create(BookmarkEdit(value.Note), Wire.Default.BookmarkEdit)
        if (!client.send(kind(highlight) + "/" + id, Wire.Default.Acknowledgement, ct, ticket,
                body = body, update = true).Ok) throw ReaderError("服务端未确认修改。")
    }

    override suspend fun Delete(id: Long, highlight: Boolean, ct: CancellationToken) {
        val body = JsonContent.Create(DeleteMarks(arrayOf(id)), Wire.Default.DeleteMarks)
        if (!client.send(kind(highlight) + "/delete", Wire.Default.Acknowledgement, ct, ticket, body = body).Ok)
            throw ReaderError("服务端未确认删除。")
    }
}
