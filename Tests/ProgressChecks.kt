package tests

import Legado.*
import System.Net.Http.HttpRequestException
import System.Threading.CancellationToken
import System.Threading.Tasks.*
import System.TimeSpan

private class WriteProbe : ILibrary {
    val started = TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously)
    val allow = TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously)
    private val single = System.Threading.SemaphoreSlim(1, 1)
    var fail = false
    val writes = mutableListOf<Int>()
    override suspend fun Shelf(ct: CancellationToken): Array<Book> = error("Unexpected shelf")
    override suspend fun Details(bookId: Long, ct: CancellationToken): Detail = error("Unexpected details")
    override suspend fun Read(bookId: Long, index: Int, ct: CancellationToken): Page = error("Unexpected read")
    override suspend fun Save(bookId: Long, progress: Progress, ct: CancellationToken) {
        if (fail) throw HttpRequestException()
        check(single.Wait(0)) { "Progress PUTs overlapped" }
        try {
            started.TrySetResult()
            allow.Task.WaitAsync(ct).await()
            writes.add(progress.Pos)
        } finally { single.Release() }
    }
}

internal suspend fun writes() {
    val db = WriteProbe()
    val writer = ProgressWriter(db)
    val old = writer.Queue(1, Progress(2, 2111, "二"), false)
    val latest = writer.Queue(1, Progress(2, 2333, "二"), false)
    val flush = writer.Flush()
    db.started.Task.WaitAsync(TimeSpan.FromSeconds(2.0)).await()
    val next = writer.Queue(1, Progress(4, 0, "三"), true)
    check(!next.IsCompleted)
    db.allow.TrySetResult()
    val timeout = TimeSpan.FromSeconds(3.0)
    check(old.WaitAsync(timeout).await() == "superseded")
    check(latest.WaitAsync(timeout).await().isEmpty())
    check(flush.WaitAsync(timeout).await().isEmpty())
    check(next.WaitAsync(timeout).await().isEmpty())
    writer.Flush().await()
    check(db.writes == listOf(2333, 0))
    db.fail = true
    check(writer.Queue(1, Progress(4, 200, "三"), true).await().isNotEmpty())
    db.fail = false
    check(writer.Queue(1, Progress(4, 201, "三"), true).await().isEmpty())
    println("PASS debounce, ordered writes, flush, failure and retry")
}
