using System.Text.Json;
using AwAUI.UI;
using AwAUI.WebView;

namespace Legado.Verification;

// Each instance owns one nonpersistent browser and one Legado site.
// No preload script, form interception, web messages, or external browser state.
public sealed class SiteLoginView : Component
{
    private readonly WebViewController controller;
    private readonly Uri start;
    private readonly Uri site;
    private readonly Action<string> notice;
    private readonly CancellationTokenSource life = new();
    private bool ready, reading, disposed;
    private int navigation;
    public string Address => site.AbsoluteUri;
    public string HostName => site.Authority;
    public bool Secure => site.Scheme == Uri.UriSchemeHttps;

    public SiteLoginView(string address, Action<string> notice)
    {
        site = AccountLibrary.Site(address);
        start = new Uri(site, "login");
        this.notice = notice;
        controller = new WebViewController(new WebViewCreationOptions {
            IsIncognito = true, AllowJavaScript = true, EnableDevTools = false, InjectBridgeScript = false
        });
        controller.NavigationStarting += e =>
        {
            if (!e.IsMainFrame) return;
            if (!AccountLibrary.IsSitePage(site, e.Uri))
            {
                e.Cancel = true;
                Post(() => notice("已停止跳转到其他站点。请返回并填写最终登录地址。"));
                return;
            }
            navigation++;
            ready = false;
        };
        controller.NavigationCompleted += e =>
        {
            ready = e.IsSuccess && !(e.HttpStatusCode >= 400) && AccountLibrary.IsSitePage(site, e.Uri);
            Post(() => notice(ready ? "" : "登录页加载失败，请确认此地址能打开 Legado Web 网页。"));
        };
        controller.InitializationFailed += _ => Post(() => notice("系统 WebView 初始化失败，请使用其他登录方式。"));
        controller.ProcessTerminated += _ => Post(() => notice("网页进程已结束，请返回后重新打开。"));
        controller.PermissionRequested += e => e.Decision = WebPermissionDecision.Deny;
        controller.DownloadRequested += e => e.Cancel = true;
        controller.NewWindowRequested += e => e.Handled = true;
    }

    private void Post(Action action) =>
        Root?.Host?.Dispatcher?.Post(() => { if (!disposed && IsMounted) action(); });

    public void Reload()
    {
        if (disposed || reading) return;
        ready = false;
        navigation++;
        controller.Navigate(start);
    }

    public bool TryGoBack()
    {
        if (disposed || reading || !ready || !controller.CanGoBack) return false;
        controller.GoBack();
        return true;
    }

    // This runs once on the user's explicit "连接书架" action. Check the
    // main document again at execution time, including SPA navigations.
    public void Connect(Action<string> handoff, Action<string> failed)
    {
        if (disposed || reading) return;
        if (!ready) { failed("请等待登录页载入，或重新加载。"); return; }
        reading = true;
        _ = ConnectAsync(navigation, handoff, failed);
    }

    private async Task ConnectAsync(int generation, Action<string> handoff, Action<string> failed)
    {
        string? session = null;
        var error = "请先在下方网页完成登录，看到书架后再点「连接书架」。";
        try
        {
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(life.Token);
            timeout.CancelAfter(TimeSpan.FromSeconds(8));
            var origin = JsonEncodedText.Encode(site.GetLeftPart(UriPartial.Authority)).ToString();
            var prefix = JsonEncodedText.Encode(site.AbsolutePath).ToString();
            var result = await controller.EvaluateScriptAsync($$"""
                (() => {
                    if (window !== window.top || location.origin !== "{{origin}}" ||
                        !location.pathname.startsWith("{{prefix}}")) return null;
                    return window.localStorage.getItem("legado_token");
                })()
                """, timeout.Token).WaitAsync(timeout.Token).ConfigureAwait(false);
            if (!result.Succeeded) error = "网页没有提供可用的会话，请检查站点兼容性或使用 API Key。";
            else if (result.JsonResult is { Length: > 0 and <= 32768 } json)
            {
                using var response = JsonDocument.Parse(json);
                if (response.RootElement.ValueKind == JsonValueKind.String)
                    session = response.RootElement.GetString();
            }
        }
        catch (OperationCanceledException) { error = "连接超时，请在网页加载完成后重试。"; }
        catch (Exception) { error = "无法确认本次登录状态，请重新打开登录页。"; }
        if (disposed) return;
        Post(() =>
        {
            reading = false;
            if (generation != navigation || !ready) failed("网页发生了跳转，请确认地址后重试。");
            else if (string.IsNullOrWhiteSpace(session)) failed(error);
            else handoff(session);
        });
    }

    protected override Node Build() => new WebView {
        Controller = controller, Source = start,
        AriaLabel = "Legado Web 原站登录页", Id = "login-webview", TabIndex = 0,
        Style = "width:100%;height:100%;min-height:0;flex:1"
    };

    protected override void OnUnmount()
    {
        disposed = true;
        life.Cancel();
        controller.Dispose();
        life.Dispose();
        base.OnUnmount();
    }
}
