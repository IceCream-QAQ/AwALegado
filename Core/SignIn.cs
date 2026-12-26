namespace Legado;

// One foreground login attempt. No password is persisted or passed to WebKit.
public sealed class SignIn(string address, Action<Action> dispatch) : IDisposable
{
    private readonly AccountLibrary web = new(address);
    private readonly CancellationTokenSource cancel = new();
    private Challenge? challenge;
    private bool submitted;
    private bool disposed;
    public string Account => web.Account;

    private void Run<T>(Func<CancellationToken, Task<T>> operation, Action<T> done, Action<string> failed)
    {
        if (disposed) return;
        var token = cancel.Token;
        _ = Task.Run(async () =>
        {
            try
            {
                var value = await operation(token).ConfigureAwait(false);
                if (!token.IsCancellationRequested) dispatch(() => { if (!token.IsCancellationRequested) done(value); });
            }
            catch (Exception e)
            {
                if (!token.IsCancellationRequested) dispatch(() => { if (!token.IsCancellationRequested) failed(Session.Explain(e)); });
            }
        }, token);
    }

    public void Check(Action<Challenge> done, Action<string> failed) =>
        Run(web.Configuration, result => { challenge = result; done(result); }, failed);

    public void Submit(string username, string password, string proof, Action<Session, string> success, Action<string> failed)
    {
        if (disposed || submitted) return;
        if (challenge == null || challenge.Required && string.IsNullOrWhiteSpace(proof))
        {
            failed("请先完成人机验证。");
            return;
        }
        submitted = true;
        Run(async ct => { await web.Login(username, password, proof, ct); return web.Ticket; },
            ticket => success(new Session(web, dispatch), ticket), failed);
    }

    public void Restore(string saved, Action<Session, string> success, Action<string> failed)
    {
        Run(async ct => { await web.Resume(saved, ct); return web.Ticket; },
            ticket => success(new Session(web, dispatch), ticket), failed);
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        cancel.Cancel();
        cancel.Dispose();
    }
}
