package awalegado

import AwAUI.Platform.PreferencesStore
import Legado.*
import System.Exception
import System.Linq.Enumerable
import awaui.kotlin.*

// A provider owns its connection, requests, cover cache and book namespace.
// Book.IsLocal refers to storage on the server and cannot identify this device.
internal class LibraryProvider(val key: String, val address: String = "", var saved: SavedConnection? = null) {
    val local get() = key == "local"
    val sample get() = key == "sample"
    val remote get() = !local && !sample
    var session by state<Session?>(null)
    var restoring: SignIn? = null
    var books by state(emptyArray<Book>())
    var loading by state(false)
    var error by state("")
    var alias by state("")
        private set
    val covers = ThumbnailList(true)
    private var prefs: PreferencesStore? = null
    private val finished = mutableMapOf<Long, Int>()
    private var progressKey = ""
    val title get() = when {
        local -> "本地书架"
        sample -> "试读书架"
        alias.isNotBlank() -> alias
        else -> session?.Label ?: AccountLibrary.Site(address).Authority
    }

    fun attach(connection: Session, store: PreferencesStore?) {
        session = connection
        prefs = store
        progressKey = "AwALegado.finished." + connection.Scope
        finished.clear()
        if (store != null && store.IsSupported) try {
            if (remote && saved != null) alias = store.GetString("AwALegado.libraryName." + connection.Scope, "").orEmpty()
            for (row in store.GetString(progressKey, "").orEmpty().split(',')) {
                val id = row.substringBefore(':').toLongOrNull() ?: continue
                val count = row.substringAfter(':').toIntOrNull() ?: continue
                finished[id] = count
            }
        } catch (_: Exception) { }
    }

    fun rename(value: String): Boolean {
        val clean = value.trim()
        val connection = session ?: return false
        if (saved != null) {
            val store = prefs ?: return false
            if (!store.IsSupported) return false
            try {
                store.SetString("AwALegado.libraryName." + connection.Scope, clean)
                store.Flush()
            } catch (_: Exception) { return false }
        }
        alias = clean
        return true
    }

    fun complete(book: Book) = book.TotalChapterNum > 0 &&
        (finished[book.Id] == book.TotalChapterNum || book.Percent == 100)

    fun rememberEnd(book: Book, read: Boolean) {
        if (read) finished[book.Id] = book.TotalChapterNum else finished.remove(book.Id)
        val store = prefs ?: return
        if (store.IsSupported) try {
            store.SetString(progressKey, finished.keys.joinToString(",") { "$it:${finished[it]}" })
            store.Flush()
        } catch (_: Exception) { }
    }

    fun close() {
        restoring?.Dispose()
        restoring = null
        covers.clear()
        session?.Dispose()
        session = null
    }
}

internal class ShelfEntry(val provider: LibraryProvider, val book: Book, val mark: Mark? = null) {
    val key get() = provider.key + "-" + book.Id + if (mark == null) "" else "-" + mark.Id
    val finished get() = provider.complete(book)
    val progress get() = if (finished) "已读完" else if (book.Started) "已读 ${book.Percent}%" else "共 ${book.TotalChapterNum} 章"
    fun matches(query: String) = query.isEmpty() || book.Name.contains(query, true) ||
        book.Author.orEmpty().contains(query, true) || mark?.Value?.BookText.orEmpty().contains(query, true) ||
        mark?.Value?.Note.orEmpty().contains(query, true) || mark?.Value?.ChapterName.orEmpty().contains(query, true)
}

internal class ShelfNotebooks(val source: LibraryProvider, val books: Array<Book>, val store: Notebooks)

// Closed generic calls avoid a runtime-generated comparator under NativeAOT.
internal fun ordered(entries: List<ShelfEntry>, byName: Boolean): List<ShelfEntry> {
    val all = System.Collections.Generic.List<ShelfEntry>()
    for (entry in entries) all.Add(entry)
    return if (byName) Enumerable.ToArray<ShelfEntry>(
        Enumerable.OrderBy<ShelfEntry, String>(all, { it.book.Name }, System.StringComparer.CurrentCultureIgnoreCase)).toList()
    else Enumerable.ToArray<ShelfEntry>(Enumerable.OrderByDescending<ShelfEntry, Long>(all, {
        it.mark?.Modified ?: it.book.DurChapterTime
    })).toList()
}
