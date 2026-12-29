package Legado

import System.Action
import System.DateTimeOffset
import System.Exception
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Threading.Monitor
import System.Threading.Tasks.Task

private class SyncResult(val text: String, val retry: Boolean = false, val skipped: Boolean = false)

// One worker per authenticated session. Foreground edits take priority over
// unopened books. Bodies and chapter lists are never fetched in the background.
class NotebookSync(private val source: IMarkSource?, storage: ReaderStorage, localScope: String,
                   private val dispatch: (Action) -> Unit) {
    val Local = Notebooks(storage, source?.Scope ?: localScope)
    val Enabled get() = source != null
    private val stop = CancellationTokenSource()
    private val lock = Any()
    private val waiting = mutableListOf<Book>()
    private var active = false
    private var watching: Book? = null
    private var receive: ((String) -> Unit)? = null
    private val unsupported = mutableMapOf<Boolean, Long>()
    private val retrying = mutableSetOf<Long>()
    private var lastSweep = 0L
    private var probe = false

    fun Observe(book: Book?, changed: ((String) -> Unit)?) {
        watching = book
        receive = changed
        if (book != null) enqueue(book, true)
    }

    fun Refresh(book: Book) = enqueue(book, true)

    fun Retry(book: Book) {
        Monitor.Enter(lock)
        try { probe = true } finally { Monitor.Exit(lock) }
        enqueue(book, true)
    }

    fun Resume(books: Array<Book>) {
        if (DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - lastSweep > 300000L) Shelf(books)
        watching?.let { Refresh(it) }
    }

    fun Shelf(books: Array<Book>) {
        if (source == null) return
        lastSweep = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        Monitor.Enter(lock)
        try {
            val seen = waiting.map { it.Id }.toMutableSet()
            for (book in books) if (seen.add(book.Id)) waiting.add(book)
            start()
        } finally { Monitor.Exit(lock) }
    }

    private fun enqueue(book: Book, priority: Boolean) {
        if (source == null || stop.IsCancellationRequested) return
        Monitor.Enter(lock)
        try {
            val index = waiting.indexOfFirst { it.Id == book.Id }
            if (priority && index >= 0) waiting.removeAt(index)
            if (priority) waiting.add(0, book) else if (index < 0) waiting.add(book)
            start()
        } finally { Monitor.Exit(lock) }
    }

    private fun start() {
        if (active || waiting.isEmpty()) return
        active = true
        val token = stop.Token
        backgroundTask { run(token) }
    }

    private fun next(): Book? {
        Monitor.Enter(lock)
        try {
            if (probe) {
                unsupported.clear()
                probe = false
            }
            if (waiting.isNotEmpty()) return waiting.removeAt(0)
            active = false
            return null
        } finally { Monitor.Exit(lock) }
    }

    private fun notify(book: Book, status: String) {
        dispatch { if (!stop.IsCancellationRequested && watching?.Id == book.Id) receive?.invoke(status) }
    }

    private suspend fun syncOne(book: Book, kind: Boolean, ct: CancellationToken): SyncResult {
        val now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        val until = unsupported[kind] ?: 0L
        val local = if (kind) "划线仅本地" else "书签仅本地"
        if (until > now) return SyncResult(local, skipped = true)
        val request = CancellationTokenSource.CreateLinkedTokenSource(ct)
        try {
            request.CancelAfter(System.TimeSpan.FromSeconds(18.0))
            Local.Sync(book, kind, checkNotNull(source), request.Token)
            return SyncResult("")
        } catch (ex: ReaderError) {
            if (ex.Status == 404 || ex.Status == 405 || ex.Status == 501) {
                if (ex.Status != 404 || !ex.Message.contains("不存在")) unsupported[kind] = now + 300000
                return SyncResult(local)
            }
            if (ex.Status == 401 || ex.Status == 403) return SyncResult("请重新登录后同步")
            return SyncResult("同步未完成", retry = ex.Status == 0 || ex.Status == 429 || ex.Status >= 500)
        } catch (_: Exception) { return SyncResult("等待重试", retry = true) }
        finally { request.Dispose() }
    }

    private suspend fun run(ct: CancellationToken) {
        try {
            while (!ct.IsCancellationRequested) {
                val book = next() ?: return
                notify(book, "正在同步")
                val first = syncOne(book, false, ct)
                if (ct.IsCancellationRequested) return
                val second = syncOne(book, true, ct)
                if (ct.IsCancellationRequested) return
                val status = if (first.text.isEmpty() && second.text.isEmpty()) "已同步"
                    else if (first.text.isEmpty() || first.text == second.text) second.text
                    else if (second.text.isEmpty()) first.text else "${first.text} · ${second.text}"
                notify(book, status)
                if (first.retry || second.retry) {
                    retry(book, ct)
                    Task.Delay(1200, ct).await()
                } else if (!first.skipped || !second.skipped) Task.Delay(220, ct).await()
            }
        } catch (_: System.OperationCanceledException) { }
    }

    private fun retry(book: Book, ct: CancellationToken) {
        Monitor.Enter(lock)
        try { if (!retrying.add(book.Id)) return } finally { Monitor.Exit(lock) }
        backgroundTask {
            try {
                Task.Delay(60000, ct).await()
                Monitor.Enter(lock)
                try { retrying.remove(book.Id) } finally { Monitor.Exit(lock) }
                if (!ct.IsCancellationRequested) enqueue(book, false)
            } catch (_: System.OperationCanceledException) { }
        }
    }

    fun Close() {
        receive = null
        watching = null
        stop.Cancel()
    }
}
