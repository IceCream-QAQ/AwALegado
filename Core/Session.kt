package Legado

import System.Action
import System.Exception
import System.NotSupportedException
import System.OperationCanceledException
import System.TimeSpan
import System.Net.Http.HttpRequestException
import System.Text.Json.JsonException
import System.Threading.*
import System.Threading.Tasks.*

class Session internal constructor(
    private val library: ILibrary, val Label: String, private val dispatch: (Action) -> Unit
) {
    private constructor(library: ILibrary, dispatch: (Action) -> Unit) :
        this(library, if (library is WebLibrary) library.Endpoint.Authority else "试读书架", dispatch)

    constructor(address: String, key: String, sample: Boolean, dispatch: (Action) -> Unit) :
        this(if (sample) Samples() else WebLibrary(address, key), dispatch)

    companion object {
        fun Local(storage: ReaderStorage, dispatch: (Action) -> Unit) =
            Session(LocalLibrary(storage), "本地书架", dispatch)

        fun Explain(ex: Exception): String = when (ex) {
            is ReaderError -> ex.Message
            is OperationCanceledException -> "连接超时，请稍后重试。"
            is JsonException, is NotSupportedException -> "服务返回的格式不对，请确认地址指向 Legado Web。"
            is HttpRequestException -> "无法连接服务器，请检查地址、端口、网络及 HTTPS 证书。"
            else -> "请求未完成，请重试。"
        }
    }

    val IsSample = library is Samples
    val IsLocal = library is LocalLibrary
    val Scope = (library as? IAnnotatedLibrary)?.Marks?.Scope ?: if (IsSample) "samples" else "local"
    var Notes: NotebookSync? = null
        private set
    var Pictures: ThumbnailStore? = null
        private set
    fun Attach(storage: ReaderStorage) {
        Notes?.Close()
        val marks = (library as? IAnnotatedLibrary)?.Marks
        Pictures = if (marks == null) null else ThumbnailStore(library as? AccountLibrary, marks.Scope, storage.Folder)
        Notes = NotebookSync(marks, storage,
            if (IsSample) "samples" else "local", dispatch)
    }
    val IsAccount = library is AccountLibrary
    val SupportsReviews = library is IReviewSource
    private val request = RequestSlot(dispatch)
    private val inventory = RequestSlot(dispatch)
    // Neither neighbour should cancel or block the other (or a direct jump).
    private val previousChapter = RequestSlot(dispatch)
    private val nextChapter = RequestSlot(dispatch)
    private var saves = ProgressWriter(library)
    private var closed = false

    fun Reviews(book: Book, page: Page): ChapterReviews? =
        if (book.HasReview && library is IReviewSource) ChapterReviews(library, page, dispatch) else null

    fun Thumbnail(id: Long, url: String, cover: Boolean, done: (UByteArray) -> Unit, fail: () -> Unit): () -> Unit {
        val images = checkNotNull(Pictures)
        val slot = RequestSlot(dispatch)
        slot.run({ images.Load(id, url, cover, it) }, { slot.close(); done(it) }, { slot.close(); fail() })
        return { slot.close() }
    }

    fun CancelPreloads() {
        previousChapter.cancel()
        nextChapter.cancel()
    }

    fun Cancel() {
        request.cancel()
        CancelPreloads()
    }

    fun Shelf(done: (Array<Book>) -> Unit, error: (String) -> Unit) =
        inventory.run({ library.Shelf(it) }, { Notes?.Shelf(it); done(it) }, error)

    fun Import(load: suspend (LocalLibrary, CancellationToken) -> Book?, done: (Book?) -> Unit, error: (String) -> Unit) {
        val local = library as? LocalLibrary ?: return
        request.run({ ct ->
            try { load(local, ct) }
            catch (ex: ReaderError) { throw ex }
            catch (_: Exception) { throw ReaderError("无法导入，请检查文件格式、访问权限及剩余空间。") }
        }, done, error)
    }

    fun RemoveLocal(id: Long, done: () -> Unit, error: (String) -> Unit) {
        val local = library as? LocalLibrary ?: return
        request.run({ local.Remove(id); true }, { done() }, error)
    }

    fun Open(id: Long, done: (Detail, Page) -> Unit, error: (String) -> Unit, chapter: Int? = null) {
        request.run({ ct ->
            val detail = library.Details(id, ct)
            if (chapter != null && detail.Chapters.none { it.Index == chapter && !it.IsVolume })
                throw ReaderError("原章节已不在目录中，笔记仍保存在本机。")
            val page = library.Read(id, chapter ?: detail.ResumeIndex(), ct)
            detail to page
        }, {
            saves = ProgressWriter(library)
            done(it.first, it.second)
        }, error)
    }

    fun Chapter(id: Long, index: Int, done: (Page) -> Unit, error: (String) -> Unit) =
        request.run({ library.Read(id, index, it) }, done, error)

    fun Preload(id: Long, index: Int, forward: Boolean, done: (Page) -> Unit, error: (String) -> Unit) {
        val slot = if (forward) nextChapter else previousChapter
        slot.run({ ct ->
            if (library is AccountLibrary) library.readChapter(id, index, true, ct)
            else library.Read(id, index, ct)
        }, done, error)
    }

    fun Save(book: Book, page: Page, pos: Int, immediate: Boolean, done: (String) -> Unit) {
        val value = Progress(page.Index, pos.coerceIn(0, 10000), page.Title)
        book.MoveTo(value)
        notify(saves.Queue(book.Id, value, immediate), done)
    }

    fun Flush(done: (String) -> Unit) = notify(saves.Flush(), done)

    private fun notify(result: Task1<String>, done: (String) -> Unit) {
        backgroundTask {
            val message = result.await()
            if (message != superseded) dispatch { if (!closed) done(message) }
        }
    }

    fun Dispose() {
        if (closed) return
        closed = true
        Pictures = null
        Notes?.Close()
        inventory.close()
        request.close()
        previousChapter.close()
        nextChapter.close()
        saves.Flush().Wait(TimeSpan.FromSeconds(2.0))
    }
}

private const val superseded = "superseded"

// A new position only replaces a pending debounce. Even a superseded entry
// waits for its predecessor, so an in-flight PUT cannot overtake a later one.
class ProgressWriter(private val library: ILibrary) {
    private val sync = Any()
    private var delay: TaskCompletionSource1<Boolean>? = null
    private var last = Task.FromResult("")

    fun Queue(id: Long, value: Progress, immediate: Boolean): Task1<String> {
        Monitor.Enter(sync)
        try {
            delay?.TrySetResult(false)
            val trigger = if (immediate) null else TaskCompletionSource1<Boolean>(TaskCreationOptions.RunContinuationsAsynchronously)
            delay = trigger
            val previous = last
            last = backgroundTask { send(previous, id, value, trigger) }
            return last
        } finally { Monitor.Exit(sync) }
    }

    fun Flush(): Task1<String> {
        Monitor.Enter(sync)
        try {
            delay?.TrySetResult(true)
            return last
        } finally { Monitor.Exit(sync) }
    }

    private suspend fun send(previous: Task1<String>, id: Long, value: Progress,
                             trigger: TaskCompletionSource1<Boolean>?): String {
        try {
            previous.await()
            if (trigger != null) {
                Task.WhenAny(trigger.Task, Task.Delay(550)).await()
                trigger.TrySetResult(true)
                if (!trigger.Task.await()) return superseded
            }
            val timeout = CancellationTokenSource(TimeSpan.FromSeconds(9.0))
            try { library.Save(id, value, timeout.Token) }
            finally { timeout.Dispose() }
            return ""
        } catch (ex: Exception) { return Session.Explain(ex) }
    }
}
