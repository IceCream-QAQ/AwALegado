using System.Net;
using System.Security.Cryptography;
using AwAUI.UI;
using AwAUI.WebView;
using Legado;

namespace Legado.Verification;

// A disposable WebKit surface. No login form, session cookies, JWT, API key
// or password enter this document. Only Cap's public endpoint is supplied.
public sealed class CapView : Component
{
    private readonly WebViewController controller;
    private readonly Action<string> solved, failed;
    private readonly Action ready;
    private readonly Uri page;
    private readonly string html;
    private readonly string prefix = Convert.ToHexString(RandomNumberGenerator.GetBytes(18)) + ":";
    private readonly CancellationTokenSource lifetime = new();
    private bool finished, loaded, navigated, checking, scriptPolicyNotice;

    public CapView(Challenge config, bool dark, Action<string> solved, Action<string> failed, Action ready)
    {
        this.solved = solved;
        this.failed = failed;
        this.ready = ready;
        page = new Uri(config.Origin + "/");
        html = Document(new Uri(config.Endpoint), dark, prefix);
        var options = new WebViewCreationOptions {
            IsIncognito = true, EnableDevTools = false, AllowJavaScript = true,
            InjectBridgeScript = true, MaxWebMessageBytes = 32768
        };
        options.AllowedMessageOrigins.Add(config.Origin);
        controller = new WebViewController(options);
        controller.NavigationStarting += e =>
        {
            // Permit only the initial LoadHtml and Cap's local instrumentation frame.
            if (!e.IsMainFrame) { e.Cancel = e.Uri.Scheme is not ("about" or "blob" or "data"); return; }
            e.Cancel = navigated || e.IsRedirect || (e.Uri != page && e.Uri.AbsoluteUri != "about:blank");
            if (!e.Cancel) navigated = true;
        };
        controller.NewWindowRequested += e => e.Handled = true;
        controller.PermissionRequested += e => e.Decision = WebPermissionDecision.Deny;
        controller.DownloadRequested += e => e.Cancel = true;
        controller.InitializationFailed += _ => Fail("无法打开系统 WebView，请检查 WebKit 或改用 API Key。");
        controller.ProcessTerminated += _ => Fail("验证窗口已退出，请重试。");
        controller.NavigationCompleted += e => { if (!e.IsSuccess && !loaded) Fail("验证界面加载失败，请重试。"); };
        controller.WebMessageReceived += e =>
        {
            if (finished || !string.Equals(e.SourceOrigin, config.Origin, StringComparison.OrdinalIgnoreCase) ||
                !e.Message.StartsWith(prefix, StringComparison.Ordinal)) return;
            var value = e.Message[prefix.Length..];
            if (value == "ready" && !loaded)
            {
                loaded = true;
                Post(ready);
            }
            else if (value == "script-policy") scriptPolicyNotice = true;
            else if (value == "started" && loaded && !checking)
            {
                checking = true;
                _ = WatchAttempt(lifetime.Token);
            }
            else if (value.StartsWith("error:", StringComparison.Ordinal))
                Fail(CapErrors.Explain(value[6..], scriptPolicyNotice));
            else if (loaded && value.StartsWith("verified:", StringComparison.Ordinal))
            {
                var proof = value[9..];
                if (proof.Length is 0 or > 24576 || proof.Any(char.IsControl)) { Fail("无效的验证结果，请重试。"); return; }
                finished = true;
                Post(() => solved(proof));
            }
        };
    }

    private void Post(Action action)
    {
        var dispatcher = Root?.Host?.Dispatcher;
        dispatcher?.Post(() => { if (IsMounted && !lifetime.IsCancellationRequested) action(); });
    }

    private void Fail(string message)
    {
        if (finished) return;
        finished = true;
        Post(() => failed(message));
    }

    protected override void OnMount()
    {
        base.OnMount();
        _ = WatchLoad(lifetime.Token);
    }

    private async Task WatchLoad(CancellationToken ct)
    {
        try { await Task.Delay(TimeSpan.FromSeconds(15), ct).ConfigureAwait(false); }
        catch (OperationCanceledException) { return; }
        Post(() => { if (!loaded) Fail("验证页面加载超时，请重试或使用 API Key。"); });
    }

    private async Task WatchAttempt(CancellationToken ct)
    {
        try { await Task.Delay(TimeSpan.FromSeconds(90), ct).ConfigureAwait(false); }
        catch (OperationCanceledException) { return; }
        Post(() => Fail(CapErrors.Explain("timeout", scriptPolicyNotice)));
    }

    protected override void OnUnmount()
    {
        finished = true;
        lifetime.Cancel();
        controller.Dispose();
        lifetime.Dispose();
        base.OnUnmount();
    }

    protected override Node Build() => new WebView {
        Controller = controller, Html = html, HtmlBaseUri = page,
        AriaLabel = "Cap 人机验证", Id = "cap-widget", TabIndex = 0,
        Style = "width:100%;height:226px;flex-shrink:0;border-radius:8px;overflow:hidden"
    };

    private static string Asset(string name)
    {
        using var stream = typeof(CapView).Assembly.GetManifestResourceStream(name) ?? throw new InvalidOperationException(name);
        using var bytes = new MemoryStream();
        stream.CopyTo(bytes);
        return Convert.ToBase64String(bytes.ToArray());
    }

    private static string Document(Uri endpoint, bool dark, string instance)
    {
        var nonce = Convert.ToBase64String(RandomNumberGenerator.GetBytes(20));
        var origin = WebUtility.HtmlEncode(endpoint.GetLeftPart(UriPartial.Authority));
        var address = WebUtility.HtmlEncode(endpoint.AbsoluteUri);
        var background = dark ? "#191919" : "#fafafa";
        var ink = dark ? "#f5f5f5" : "#171717";
        return $$"""
            <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="referrer" content="no-referrer">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; base-uri 'none'; form-action 'none'; script-src 'nonce-{{nonce}}' 'wasm-unsafe-eval'; style-src 'nonce-{{nonce}}'; connect-src {{origin}} data: blob:; frame-src 'self' blob:; worker-src blob:; img-src data:">
            <style nonce="{{nonce}}">body {display:grid; place-items:center; height:100vh; margin:0; background:{{background}}; color:{{ink}}; font:14px -apple-system,sans-serif}
            cap-widget {--cap-background:{{background}};--cap-color:{{ink}};--cap-border-color:#888;--cap-checkbox-border:#888;--cap-spinner-color:{{ink}}}</style>
            </head><body>
            <cap-widget data-cap-api-endpoint="{{address}}" data-cap-i18n-initial-state="确认你是真人"
              data-cap-i18n-verifying-label="正在验证…" data-cap-i18n-solved-label="已验证"
              data-cap-i18n-error-label="请重新验证" data-cap-i18n-verify-aria-label="点击确认你是真人"></cap-widget>
            <script nonce="{{nonce}}">
            window.CAP_SCRIPT_NONCE=window.CAP_CSS_NONCE="{{nonce}}";
            window.CAP_CUSTOM_WASM_URL="data:application/wasm;base64,{{Asset("cap_wasm_bg.wasm")}}";
            window.CAP_CUSTOM_HASHWX_URL="data:application/wasm;base64,{{Asset("hashwx.wasm")}}";
            </script>
            <script nonce="{{nonce}}" src="data:text/javascript;base64,{{Asset("cap.min.js")}}"></script>
            <script nonce="{{nonce}}">
            (() => {
              const notify = value => window.awaui.postMessage("{{instance}}" + value);
              const widget = document.querySelector("cap-widget");
              if (!customElements.get("cap-widget") || !window.WebAssembly || !window.Worker) { notify("error:unsupported"); return; }
              document.addEventListener("securitypolicyviolation", e => {
                if (e.effectiveDirective.startsWith("script-src")) notify("script-policy");
              });
              widget.addEventListener("click", () => notify("started"), {once:true});
              widget.addEventListener("solve", event => {
                if (typeof event.detail?.token === "string") notify("verified:" + event.detail.token);
              }, {once:true});
              widget.addEventListener("error", event => {
                const code = event.detail?.code;
                notify("error:" + (typeof code === "string" && /^[a-z_]{1,40}$/.test(code) ? code : "unknown"));
              }, {once:true});
              notify("ready");
            })();
            </script></body></html>
            """;
    }
}
