package Legado

import System.DateTimeOffset
import System.Guid
import System.Text.Json.JsonSerializer
import System.Threading.CancellationToken

private fun now() = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
private fun uuid() = Guid.NewGuid().ToString("N")
private fun fresh(highlight: Boolean, value: MarkText) = Mark().also {
    it.Id = uuid()
    it.Highlight = highlight
    it.Value = value
    it.Modified = now()
}

fun Mark.pending(): Boolean = !Conflict && (if (Deleted) RemoteId > 0 || Sending != null else !Value.same(Base))

// Read fresh data for every commit. A user can edit while a remote request is
// in flight. Acknowledging that request only advances Base, never that edit.
class Notebooks(private val db: ReaderStorage, private val scope: String) {
    private fun key(book: Long) = "annotations:v1:$scope:$book"
    private fun load(book: Long): Notebook {
        val text = db.Read(key(book)) ?: return Notebook().apply { Id = fingerprint(key(book)).take(32) }
        return checkNotNull(JsonSerializer.Deserialize<Notebook>(text, Wire.Default.Notebook))
    }
    fun Read(book: Long): Notebook = db.locked { load(book) }

    private fun commit(book: Book, change: (Notebook) -> Boolean): Notebook = db.locked {
        val data = load(book.Id)
        if (change(data)) {
            data.Title = book.Name
            db.Write(key(book.Id), JsonSerializer.Serialize<Notebook>(data, Wire.Default.Notebook))
        }
        data
    }

    fun Save(book: Book, highlight: Boolean, value: MarkText, original: Mark? = null): Notebook {
        if (value.ChapterIndex < 0 || value.ChapterPos < 0 || (!highlight && value.ChapterPos > 10000) ||
            (highlight && (value.ChapterPosEnd <= value.ChapterPos || value.BookText.isBlank())))
            throw ReaderError("请选择正文中的文字。")
        if (value.Note.length > 2000 || value.BookText.length > 2000) throw ReaderError("摘录和笔记各限 2000 字。")
        if (value.Style.length > 4000) throw ReaderError("划线样式过长。")
        return commit(book) { data ->
            val old = data.Items.firstOrNull { it.Id == original?.Id && !it.Deleted }
            if (old == null || !old.Value.same(original?.Value)) {
                val added = fresh(highlight, value)
                added.Conflict = original != null
                data.Items = (data.Items.toList() + added).toTypedArray()
            } else {
                old.Value = value
                old.Conflict = false
                old.Modified = now()
            }
            true
        }
    }

    fun Delete(book: Book, original: Mark): Notebook = commit(book) { data ->
        val item = data.Items.firstOrNull { it.Id == original.Id && !it.Deleted }
            ?: throw ReaderError("记录已删除。")
        if (!item.Value.same(original.Value)) throw ReaderError("记录已更新，请重新查看后再删除。")
        item.Deleted = true
        item.Conflict = false
        item.Modified = now()
        true
    }

    private fun merge(book: Book, highlight: Boolean, received: Array<RemoteMark>): Notebook = commit(book) { data ->
        val remote = received.associateBy { it.Id }.toMutableMap()
        val additions = mutableListOf<Mark>()
        var changed = false
        for (item in data.Items) {
            if (item.Highlight != highlight || item.RemoteId == 0L) continue
            val other = remote.remove(item.RemoteId)
            if (other == null) {
                // Only a successfully decoded complete list is evidence of deletion.
                item.Conflict = !item.Deleted && item.pending()
                item.Deleted = !item.Conflict
                item.RemoteId = 0
                item.Base = null
                item.Modified = now()
                changed = true
            } else if (!other.Value.same(item.Base)) {
                if (item.pending() && !item.Deleted && !item.Value.same(other.Value)) {
                    additions.add(fresh(highlight, item.Value).apply { Conflict = true })
                }
                // If someone edited a locally deleted record, ask again instead
                // of deleting the new remote content.
                item.Conflict = item.Deleted
                item.Deleted = false
                item.Value = other.Value
                item.Base = other.Value
                item.Modified = now()
                changed = true
            }
        }
        // Reconcile an interrupted POST against unclaimed rows only. A second
        // identical bookmark created on purpose still gets a distinct ID.
        for (item in data.Items) {
            if (item.Highlight != highlight || item.Sending == null) continue
            val match = remote.values.firstOrNull { it.Value.same(item.Sending) }
            if (match != null) {
                item.RemoteId = match.Id
                item.Base = match.Value
                remote.remove(match.Id)
            }
            item.Sending = null
            changed = true
        }
        for (other in remote.values) {
            val mark = fresh(highlight, other.Value)
            mark.RemoteId = other.Id
            mark.Base = other.Value
            if (other.Created > 0) mark.Modified = other.Created
            additions.add(mark)
        }
        if (additions.isNotEmpty()) data.Items = (data.Items.toList() + additions).toTypedArray()
        changed || additions.isNotEmpty()
    }

    private fun change(book: Book, id: String, update: (Mark) -> Unit) {
        commit(book) { data ->
            val item = data.Items.first { it.Id == id }
            update(item)
            true
        }
    }

    // The caller serialises sync rounds for this account. Each write is
    // preceded by a complete pull for the same book and annotation type.
    suspend fun Sync(book: Book, highlight: Boolean, source: IMarkSource, ct: CancellationToken) {
        check(source.Scope == scope)
        val remote = source.List(book.Id, highlight, ct)
        ct.ThrowIfCancellationRequested()
        val snapshot = merge(book, highlight, remote)
        for (item in snapshot.Items) {
            if (item.Highlight != highlight || !item.pending()) continue
            ct.ThrowIfCancellationRequested()
            val rid = item.RemoteId
            if (item.Deleted) {
                source.Delete(rid, highlight, ct)
                change(book, item.Id) { it.RemoteId = 0; it.Base = null }
            } else if (rid == 0L) {
                change(book, item.Id) { it.Sending = item.Value }
                val reply = source.Add(book.Id, highlight, item.Value, ct)
                change(book, item.Id) {
                    it.RemoteId = reply.Id
                    it.Base = reply.Value
                    if (it.Value.same(item.Value)) it.Value = reply.Value
                    it.Sending = null
                }
            } else {
                source.Edit(rid, highlight, item.Value, ct)
                change(book, item.Id) { it.Base = item.Value }
            }
        }
    }
}
