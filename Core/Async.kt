package Legado

import System.Action
import System.Exception
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Threading.ThreadPool
import System.Threading.Tasks.Task1
import System.Threading.Tasks.TaskCompletionSource1
import System.Threading.Tasks.TaskCreationOptions
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

// Start on the CLR thread pool so neither synchronous store access nor the
// first suspension runs on the UI thread. Resume on the UI dispatcher explicitly.
fun <T> backgroundTask(work: suspend () -> T): Task1<T> {
    val completion = TaskCompletionSource1<T>(TaskCreationOptions.RunContinuationsAsynchronously)
    ThreadPool.QueueUserWorkItem {
        work.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<T>) {
                val error = result.exceptionOrNull()
                if (error == null) completion.SetResult(result.getOrThrow())
                else completion.SetException(error as Exception)
            }
        })
    }
    return completion.Task
}

internal class RequestSlot(private val dispatch: (Action) -> Unit) {
    private var pending: CancellationTokenSource? = null
    private var closed = false

    fun <T> run(work: suspend (CancellationToken) -> T, done: (T) -> Unit, fail: (String) -> Unit) {
        if (closed) return
        cancel()
        val request = CancellationTokenSource()
        pending = request
        val token = request.Token
        backgroundTask {
            try {
                token.ThrowIfCancellationRequested()
                val value = work(token)
                if (!token.IsCancellationRequested) dispatch { if (!token.IsCancellationRequested) done(value) }
            } catch (ex: Exception) {
                val message = Session.Explain(ex)
                if (!token.IsCancellationRequested) dispatch { if (!token.IsCancellationRequested) fail(message) }
            }
        }
    }

    fun cancel() {
        pending?.Cancel()
        pending?.Dispose()
        pending = null
    }

    fun close() {
        closed = true
        cancel()
    }
}
