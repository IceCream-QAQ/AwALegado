package Legado.Verification

import AwAUI.UI.*
import AwAUI.WebView.*
import Legado.AccountLibrary
import System.Exception
import System.OperationCanceledException
import System.Text.Json.*
import System.Threading.CancellationTokenSource
import System.Threading.Tasks.*
import System.TimeSpan
import System.Uri
import System.UriPartial
import kotlin.coroutines.*

// Start browser calls on the UI thread. Timeouts and replies post back through
// the component's dispatcher and never access an unmounted component.
internal fun launchViewTask(work: suspend () -> Unit) {
    work.startCoroutine(object : Continuation<Unit> {
        override val context = EmptyCoroutineContext
        override fun resumeWith(result: Result<Unit>) { result.getOrThrow() }
    })
}

class SiteLoginView(address: String, private val notice: (String) -> Unit) : Component() {
    private val site = AccountLibrary.Site(address)
    private val start = Uri(site, "login")
    private val life = CancellationTokenSource()
    private var ready = false
    private var reading = false
    private var disposed = false
    private var navigation = 0
    val Address get() = site.AbsoluteUri
    val HostName get() = site.Authority
    val Secure get() = site.Scheme == "https"

    private val controller = WebViewController(WebViewCreationOptions().apply {
        IsIncognito = true
        AllowJavaScript = true
        EnableDevTools = false
        InjectBridgeScript = false
    })

    init {
        controller.NavigationStarting.subscribe { e ->
            if (e.IsMainFrame) {
                if (!AccountLibrary.IsSitePage(site, e.Uri)) {
                    e.Cancel = true
                    post { notice("已停止跳转到其他站点。请返回并填写最终登录地址。") }
                } else {
                    navigation++
                    ready = false
                }
            }
        }
        controller.NavigationCompleted.subscribe { e ->
            ready = e.IsSuccess && (e.HttpStatusCode ?: 0) < 400 && AccountLibrary.IsSitePage(site, e.Uri)
            post { notice(if (ready) "" else "登录页加载失败，请确认此地址能打开 Legado Web 网页。") }
        }
        controller.InitializationFailed.subscribe { post { notice("系统 WebView 初始化失败，请使用其他登录方式。") } }
        controller.ProcessTerminated.subscribe { post { notice("网页进程已结束，请返回后重新打开。") } }
        controller.PermissionRequested.subscribe { it.Decision = WebPermissionDecision.Deny }
        controller.DownloadRequested.subscribe { it.Cancel = true }
        controller.NewWindowRequested.subscribe { it.Handled = true }
    }

    private fun post(action: () -> Unit) {
        Root?.Host?.Dispatcher?.Post { if (!disposed && IsMounted) action() }
    }

    fun Reload() {
        if (disposed || reading) return
        ready = false
        navigation++
        controller.Navigate(start)
    }

    fun TryGoBack(): Boolean {
        if (disposed || reading || !ready || !controller.CanGoBack) return false
        controller.GoBack()
        return true
    }

    // Only the explicit "连接书架" action may read the session. Recheck the
    // document origin and path in the actual script, including SPA navigation.
    fun Connect(handoff: (String) -> Unit, failed: (String) -> Unit) {
        if (disposed || reading) return
        if (!ready) { failed("请等待登录页载入，或重新加载。"); return }
        reading = true
        val generation = navigation
        launchViewTask { connect(generation, handoff, failed) }
    }

    private suspend fun connect(generation: Int, handoff: (String) -> Unit, failed: (String) -> Unit) {
        var session: String? = null
        var error = "请先在下方网页完成登录，看到书架后再点「连接书架」。"
        val timeout = CancellationTokenSource.CreateLinkedTokenSource(life.Token)
        try {
            timeout.CancelAfter(TimeSpan.FromSeconds(8.0))
            val origin = JsonEncodedText.Encode(site.GetLeftPart(UriPartial.Authority)).ToString()
            val prefix = JsonEncodedText.Encode(site.AbsolutePath).ToString()
            val script = """
                (() => {
                    if (window !== window.top || location.origin !== "$origin" ||
                        !location.pathname.startsWith("$prefix")) return null;
                    return window.localStorage.getItem("legado_token");
                })()
            """
            val result = controller.EvaluateScriptAsync(script, timeout.Token).WaitAsync(timeout.Token).await()
            val json = result.JsonResult
            if (!result.Succeeded) error = "网页没有提供可用的会话，请检查站点兼容性或使用 API Key。"
            else if (json != null && json.length in 1..32768) {
                val doc = JsonDocument.Parse(json)
                try {
                    if (doc.RootElement.ValueKind == JsonValueKind.String) session = doc.RootElement.GetString()
                } finally { doc.Dispose() }
            }
        } catch (_: OperationCanceledException) { error = "连接超时，请重新加载页面后重试。" }
        catch (_: Exception) { error = "无法确认本次登录状态，请重新打开网页。" }
        finally { timeout.Dispose() }
        if (disposed) return
        val value = session
        post {
            reading = false
            if (generation != navigation || !ready) failed("网页发生了跳转，请确认地址后重试。")
            else if (value.isNullOrBlank()) failed(error)
            else handoff(value)
        }
    }

    override fun Build(): Node = WebView().apply {
        Controller = controller
        Source = start
        AriaLabel = "Legado Web 原站登录页"
        Id = "login-webview"
        TabIndex = 0
        Style = StyleValue("width:100%;height:100%;min-height:0;flex:1")
    }

    override fun OnUnmount() {
        disposed = true
        life.Cancel()
        controller.Dispose()
        life.Dispose()
        super.OnUnmount()
    }
}
