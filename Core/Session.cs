using System.Text.Json;

namespace Legado;

// Only the foreground operation owns the screen. A cancelled download may finish,
// but it cannot navigate or change reading progress once a new request has begun.
public sealed class Session : IDisposable
{
    private readonly ILibrary library;
    private readonly Action<Action> dispatch;
    private ProgressWriter saves;
    private CancellationTokenSource? request;
    private bool closed;
    public bool IsSample { get; }
    public bool IsAccount => library is AccountLibrary;
    public ChapterReviews? Reviews(Book book, Page page) =>
        book.HasReview && library is IReviewSource source ? new ChapterReviews(source, page, dispatch) : null;

    internal Session(AccountLibrary account, Action<Action> dispatch)
    {
        this.dispatch = dispatch;
        library = account;
        Label = account.Label;
        saves = new ProgressWriter(library);
    }

    public string Label { get; }
    public static readonly byte[] Artwork = Resources.Read("Paper.png");

    public Session(string address, string key, bool sample, Action<Action> dispatch)
    {
        IsSample = sample;
        this.dispatch = dispatch;
        if (sample)
        {
            library = new Samples();
            Label = "试读书架";
        }
        else
        {
            var web = new WebLibrary(address, key);
            Label = web.Endpoint.Authority;
            library = web;
        }
        saves = new ProgressWriter(library);
    }

    public void Cancel()
    {
        request?.Cancel();
        request?.Dispose();
        request = null;
    }

    private void Request<T>(Func<CancellationToken, Task<T>> task, Action<T> done, Action<string> error)
    {
        Cancel();
        request = new CancellationTokenSource();
        var token = request.Token;
        _ = Task.Run(async () =>
        {
            try
            {
                var value = await task(token).ConfigureAwait(false);
                if (!token.IsCancellationRequested) dispatch(() => { if (!token.IsCancellationRequested) done(value); });
            }
            catch (Exception ex)
            {
                var message = Explain(ex);
                if (!token.IsCancellationRequested) dispatch(() => { if (!token.IsCancellationRequested) error(message); });
            }
        }, token);
    }

    public static string Explain(Exception ex) => ex switch
    {
        ReaderError e => e.Message,
        OperationCanceledException => "连接超时，请稍后重试。",
        JsonException or NotSupportedException => "服务返回的格式不对，请确认地址指向 Legado Web。",
        HttpRequestException => "无法连接服务器，请检查地址、端口、网络及 HTTPS 证书。",
        _ => "请求未完成，请重试。"
    };

    public void Shelf(Action<Book[]> done, Action<string> error) =>
        Request(library.Shelf, done, error);

    public void Open(long id, Action<Detail, Page> done, Action<string> error) =>
        Request(async ct =>
        {
            var detail = await library.Details(id, ct);
            var page = await library.Read(id, detail.ResumeIndex(), ct);
            return (detail, page);
        }, pair => {
            saves = new ProgressWriter(library);
            done(pair.detail, pair.page);
        }, error);

    // Both types of chapter load share one cancellable request slot. A jump
    // supersedes a speculative read, but neither can cancel a progress write.
    public void Chapter(long id, int index, bool background, Action<Page> done, Action<string> error) =>
        Request(ct => library is AccountLibrary account
            ? account.ReadChapter(id, index, background, ct)
            : library.Read(id, index, ct), done, error);

    public void Save(Book book, Page page, int pos, bool immediate, Action<string> done)
    {
        var value = new Progress(page.Index, Math.Clamp(pos, 0, 10000), page.Title);
        book.MoveTo(value);
        var result = saves.Queue(book.Id, value, immediate);
        _ = Notify(result, done);
    }

    public void Flush(Action<string> done) => _ = Notify(saves.Flush(), done);
    private async Task Notify(Task<string> result, Action<string> done)
    {
        var message = await result.ConfigureAwait(false);
        if (!closed && message != ProgressWriter.Superseded)
            dispatch(() => { if (!closed) done(message); });
    }

    public void Dispose()
    {
        if (closed) return;
        closed = true;
        Cancel();
        saves.Flush().Wait(TimeSpan.FromSeconds(2));
    }
}

// One writer per reading session. Only coalesce positions that have not yet
// been sent. A later PUT must never race an earlier PUT on the server.
public sealed class ProgressWriter(ILibrary library)
{
    internal const string Superseded = "superseded";
    private TaskCompletionSource<bool>? delay;
    private Task<string> last = Task.FromResult("");
    private readonly object sync = new();

    public Task<string> Queue(long id, Progress value, bool immediate)
    {
        lock (sync)
        {
            delay?.TrySetResult(false);
            delay = immediate ? null : new(TaskCreationOptions.RunContinuationsAsynchronously);
            return last = Send(last, id, value, delay);
        }
    }

    public Task<string> Flush()
    {
        lock (sync)
        {
            delay?.TrySetResult(true);
            return last;
        }
    }

    private async Task<string> Send(Task<string> previous, long id, Progress value, TaskCompletionSource<bool>? trigger)
    {
        try
        {
            // Await the predecessor even when this entry has already been
            // superseded. An older in-flight write must finish before later ones.
            await previous.ConfigureAwait(false);
            if (trigger != null)
            {
                await Task.WhenAny(trigger.Task, Task.Delay(550)).ConfigureAwait(false);
                trigger.TrySetResult(true);
                if (!await trigger.Task.ConfigureAwait(false)) return Superseded;
            }
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(9));
            await library.Save(id, value, timeout.Token).ConfigureAwait(false);
            return "";
        }
        catch (Exception ex) { return Session.Explain(ex); }
    }
}
