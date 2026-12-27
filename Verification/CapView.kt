package Legado.Verification

import AwAUI.UI.*
import AwAUI.WebView.*
import Legado.CapErrors
import Legado.Challenge
import Legado.Resources
import System.Convert
import System.Net.WebUtility
import System.OperationCanceledException
import System.Security.Cryptography.RandomNumberGenerator
import System.Threading.CancellationTokenSource
import System.Threading.Tasks.*
import System.Uri
import System.UriPartial

// One instance, one origin. The widget receives no login credentials.
class CapView(config: Challenge, dark: Boolean, private val solved: (String) -> Unit,
              private val failed: (String) -> Unit, private val ready: () -> Unit) : Component() {
    private val page = Uri(config.Origin + "/")
    private val prefix = Convert.ToHexString(RandomNumberGenerator.GetBytes(18)) + ":"
    private val html = document(Uri(config.Endpoint), dark, prefix)
    private val lifetime = CancellationTokenSource()
    private var finished = false
    private var loaded = false
    private var navigated = false
    private var checking = false
    private var scriptPolicyNotice = false
    private val controller = WebViewController(WebViewCreationOptions().apply {
        IsIncognito = true
        EnableDevTools = false
        AllowJavaScript = true
        InjectBridgeScript = true
        MaxWebMessageBytes = 32768
        AllowedMessageOrigins.Add(config.Origin)
    })

    init {
        controller.NavigationStarting.subscribe { e ->
            if (!e.IsMainFrame) e.Cancel = e.Uri.Scheme !in listOf("about", "blob", "data")
            else {
                e.Cancel = navigated || e.IsRedirect || (e.Uri != page && e.Uri.AbsoluteUri != "about:blank")
                if (!e.Cancel) navigated = true
            }
        }
        controller.NewWindowRequested.subscribe { it.Handled = true }
        controller.PermissionRequested.subscribe { it.Decision = WebPermissionDecision.Deny }
        controller.DownloadRequested.subscribe { it.Cancel = true }
        controller.InitializationFailed.subscribe { fail("无法打开系统 WebView，请检查 WebKit 或改用 API Key。") }
        controller.ProcessTerminated.subscribe { fail("验证窗口已退出，请重试。") }
        controller.NavigationCompleted.subscribe { if (!it.IsSuccess && !loaded) fail("验证界面加载失败，请重试。") }
        controller.WebMessageReceived.subscribe {
            if (!finished && it.SourceOrigin.equals(config.Origin, ignoreCase = true) && it.Message.startsWith(prefix))
                receive(it.Message.substring(prefix.length))
        }
    }

    private fun receive(value: String) {
        when {
            value == "ready" && !loaded -> { loaded = true; post(ready) }
            value == "script-policy" -> scriptPolicyNotice = true
            value == "started" && loaded && !checking -> { checking = true; watch(true) }
            value.startsWith("error:") -> fail(CapErrors.Explain(value.substring(6), scriptPolicyNotice))
            loaded && value.startsWith("verified:") -> {
                val proof = value.substring(9)
                if (proof.length !in 1..24576 || proof.any { System.Char.IsControl(it) }) {
                    fail("无效的验证结果，请重试。")
                    return
                }
                finished = true
                post { solved(proof) }
            }
        }
    }

    private fun post(action: () -> Unit) {
        Root?.Host?.Dispatcher?.Post { if (IsMounted && !lifetime.IsCancellationRequested) action() }
    }

    private fun fail(message: String) {
        if (finished) return
        finished = true
        post { failed(message) }
    }

    override fun OnMount() {
        super.OnMount()
        watch(false)
    }

    private fun watch(attempt: Boolean) {
        launchViewTask {
            try {
                Task.Delay(if (attempt) 90000 else 15000, lifetime.Token).await()
                post {
                    if (attempt) fail(CapErrors.Explain("timeout", scriptPolicyNotice))
                    else if (!loaded) fail("验证页面加载超时，请重试或使用 API Key。")
                }
            } catch (_: OperationCanceledException) { /* unmounted */ }
        }
    }

    override fun OnUnmount() {
        finished = true
        lifetime.Cancel()
        controller.Dispose()
        lifetime.Dispose()
        super.OnUnmount()
    }

    override fun Build(): Node = WebView().apply {
        Controller = controller
        Html = html
        HtmlBaseUri = page
        AriaLabel = "Cap 人机验证"
        Id = "cap-widget"
        TabIndex = 0
        Style = StyleValue("width:100%;height:226px;flex-shrink:0;border-radius:8px;overflow:hidden")
    }
}

private fun asset(name: String) = Convert.ToBase64String(Resources.Read(name))

private fun document(endpoint: Uri, dark: Boolean, instance: String): String {
    val nonce = Convert.ToBase64String(RandomNumberGenerator.GetBytes(20))
    val origin = WebUtility.HtmlEncode(endpoint.GetLeftPart(UriPartial.Authority))
    val address = WebUtility.HtmlEncode(endpoint.AbsoluteUri)
    val background = if (dark) "#191919" else "#fafafa"
    val ink = if (dark) "#f5f5f5" else "#171717"
    return """
            <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="referrer" content="no-referrer">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; base-uri 'none'; form-action 'none'; script-src 'nonce-${nonce}' 'wasm-unsafe-eval'; style-src 'nonce-${nonce}'; connect-src ${origin} data: blob:; frame-src 'self' blob:; worker-src blob:; img-src data:">
            <style nonce="${nonce}">body {display:grid; place-items:center; height:100vh; margin:0; background:${background}; color:${ink}; font:14px -apple-system,sans-serif}
            cap-widget {--cap-background:${background};--cap-color:${ink};--cap-border-color:#888;--cap-checkbox-border:#888;--cap-spinner-color:${ink}}</style>
            </head><body>
            <cap-widget data-cap-api-endpoint="${address}" data-cap-i18n-initial-state="确认你是真人"
              data-cap-i18n-verifying-label="正在验证…" data-cap-i18n-solved-label="已验证"
              data-cap-i18n-error-label="请重新验证" data-cap-i18n-verify-aria-label="点击确认你是真人"></cap-widget>
            <script nonce="${nonce}">
            window.CAP_SCRIPT_NONCE=window.CAP_CSS_NONCE="${nonce}";
            window.CAP_CUSTOM_WASM_URL="data:application/wasm;base64,${asset("cap_wasm_bg.wasm")}";
            window.CAP_CUSTOM_HASHWX_URL="data:application/wasm;base64,${asset("hashwx.wasm")}";
            </script>
            <script nonce="${nonce}" src="data:text/javascript;base64,${asset("cap.min.js")}"></script>
            <script nonce="${nonce}">
            (() => {
              const notify = value => window.awaui.postMessage("${instance}" + value);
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
            """.trimIndent()
}
