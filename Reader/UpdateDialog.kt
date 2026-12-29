package awalegado

import AwAUI.Platform.PreferencesStore
import AwAUI.Platform.StorageProvider
import AwAUI.UI.Role
import AwAUI.UI.UIRoot
import Legado.AppRelease
import Legado.ReleaseClient
import Legado.ReaderError
import Legado.backgroundTask
import System.DateTimeOffset
import System.Environment
import System.Exception
import System.IO.File
import System.IO.Path
import System.Text.RegularExpressions.Regex
import System.Text.RegularExpressions.RegexOptions
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Threading.Tasks.*
import System.Uri
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

// Android publishes the verified APK through scoped storage. Desktop downloads
// already reside in the user's Downloads directory.
interface UpdateDestination {
    val StagingFolder: String
    suspend fun Publish(file: String, files: StorageProvider, token: CancellationToken): String?
    fun Reveal(): Boolean
}

private const val lastCheck = "AwALegado.lastUpdateCheck"
private const val ignored = "AwALegado.ignoredRelease"
private const val day = 86400000L
private val link = Regex("""\[([^\]\r\n]+)\]\(https?://[^)\r\n]+\)""", RegexOptions.NonBacktracking)

// Render the release body as selectable text. The only external action goes
// to the known repository. No HTML, remote images or scripts are loaded.
private fun notes(body: String): String {
    val plain = link.Replace(body, "$1")
    return plain.replace("\r\n", "\n").split('\n').joinToString("\n") { raw ->
        val line = raw.trim().trimStart('#').trim()
        val text = if (line.startsWith("- ")) "•  " + line.substring(2) else line
        text.replace("`", "").trimEnd()
    }.trim().ifEmpty { "本次发布没有填写更新说明。" }
}

internal class UpdateDialog(private val client: ReleaseClient) {
    private val installed = "v" + client.Installed + if (client.Build > 0) "  (#${client.Build})" else ""
    var destination: UpdateDestination? = null
    var visible by state(false)
        private set
    private var release by state<AppRelease?>(null)
    private var checking by state(false)
    private var progress by state(-1)
    private var error by state("")
    private var saved by state("")
    private var announcement = ""
    private var request: CancellationTokenSource? = null
    private var root: UIRoot? = null
    private var store: PreferencesStore? = null
    private var checkedAt = 0L
    private var ignoredTag = ""

    fun attach(owner: UIRoot, preferences: PreferencesStore?) {
        root = owner
        store = preferences
        try {
            checkedAt = preferences?.GetString(lastCheck, "0")?.toLongOrNull() ?: 0L
            ignoredTag = preferences?.GetString(ignored, "").orEmpty()
        } catch (_: Exception) { }
        checkLatest(false)
    }

    fun detach() {
        dismiss()
        root = null
        store = null
    }

    private fun remember(key: String, value: String): Boolean {
        val prefs = store ?: return false
        if (!prefs.IsSupported) return false
        return try {
            prefs.SetString(key, value)
            prefs.Flush()
            true
        } catch (_: Exception) { false }
    }

    fun checkLatest(manual: Boolean) {
        val dispatch = root?.Host?.Dispatcher ?: return
        if (manual) visible = true
        if (request != null || !manual && visible) return
        val now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        if (!manual && now >= checkedAt && now - checkedAt < day) return
        val operation = CancellationTokenSource()
        val token = operation.Token
        request = operation
        checking = true
        error = ""
        release = null
        saved = ""
        // Throttle automatic attempts even when the network is unavailable.
        // Manual checks always bypass the timer and the ignored version.
        checkedAt = now
        remember(lastCheck, now.toString())
        backgroundTask {
            try {
                val result = client.Check(token)
                val text = if (result != null) notes(result.Body) else ""
                dispatch.Post {
                    if (finish(operation) && result != null && (manual || visible || result.Tag != ignoredTag)) {
                        announcement = text
                        release = result
                        visible = true
                    }
                }
            } catch (_: Exception) {
                dispatch.Post {
                    if (finish(operation) && visible) error = "暂时无法检查更新，请稍后重试。"
                }
            }
        }
    }

    private fun finish(operation: CancellationTokenSource): Boolean {
        if (request !== operation) return false
        operation.Dispose()
        request = null
        checking = false
        progress = -1
        return true
    }

    fun dismiss() {
        visible = false
        val operation = request ?: return
        operation.Cancel()
        finish(operation)
    }

    private fun ignore(version: String) {
        ignoredTag = version
        if (remember(ignored, version)) dismiss()
        else error = "仅在当前会话中忽略此版本。"
    }

    private fun download(update: AppRelease) {
        val owner = root ?: return
        val dispatch = owner.Host?.Dispatcher ?: return
        if (!update.CanDownload || request != null) return
        val output = destination
        val files = owner.Platform.Files
        val operation = CancellationTokenSource()
        val token = operation.Token
        request = operation
        progress = 0
        error = ""
        backgroundTask {
            try {
                val folder = output?.StagingFolder ?: desktopDownloads()
                val file = client.Download(update, folder, token) { value ->
                    dispatch.Post { if (request === operation) progress = value }
                }
                val result = if (output == null) file else {
                    try { output.Publish(file, files, token) } finally { File.Delete(file) }
                }
                dispatch.Post {
                    if (finish(operation)) saved = result.orEmpty()
                }
            } catch (ex: Exception) {
                val message = if (ex is ReaderError) ex.Message else "下载失败，请检查网络和存储空间，或前往发布页。"
                dispatch.Post { if (finish(operation)) error = message }
            }
        }
    }

    private fun desktopDownloads(): String {
        val home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile)
        if (home.isBlank()) throw ReaderError("无法定位下载目录，请前往发布页。")
        return Path.Combine(home, "Downloads")
    }

    private fun open(update: AppRelease, showFile: Boolean) {
        val owner = root ?: return
        val dispatch = owner.Host?.Dispatcher ?: return
        val path = saved
        val output = destination
        val launcher = owner.Platform.Launcher
        error = ""
        try {
            if (showFile && output != null) {
                if (!output.Reveal()) error = "请在系统文件管理器中查看已保存的安装包。"
                return
            }
            val task = if (showFile) launcher.RevealAsync(path, CancellationToken.None)
                else launcher.LaunchUriAsync(Uri(update.Page))
            backgroundTask {
                val ok = try { task.await() } catch (_: Exception) { false }
                if (!ok) dispatch.Post {
                    if (release === update && visible) error = if (showFile) "安装包保存在 $path" else update.Page
                }
            }
        } catch (_: Exception) { error = if (showFile) "安装包保存在 $path" else update.Page }
    }

    fun entry(scope: UiScope) = with(scope) {
        HStack(6) {
            Text(installed).classes("hint").single().expanded()
            Button("检查更新") { checkLatest(true) }.id("check-updates").classes("link")
        }.fillWidth().fixed().css("padding:3px 6px")
    }

    fun panel(scope: UiScope, appearance: Appearance, viewport: Viewport) = with(scope) {
        val update = release
        val compact = viewport.compact
        val short = viewport.height < 400
        val maxHeight = when {
            update == null -> 212
            announcement.length > 200 -> 620
            else -> 456
        }
        val downloading = progress >= 0
        val completed = saved.isNotBlank()
        val size = if (update != null && update.Size > 0)
            "  ·  " + ((update.Size + 1048575) / 1048576).toString() + " MiB" else ""
        VStack {
            VStack(if (short) 6 else 12) {
                HStack(10) {
                    VStack { Icon("arrow-up-circle").size(21) }.classes("mark").size(36)
                    VStack(2) {
                        Text(when {
                            checking -> "正在检查更新…"
                            completed -> "安装包已下载"
                            update != null -> "发现新版本 " + update.Tag
                            error.isNotEmpty() -> "检查更新失败"
                            else -> "已是最新版本"
                        }).classes("heading").single().id("update-title")
                        Text("当前版本 " + installed + size).classes("hint").single()
                    }.expanded().css("min-width:0")
                }.fixed().fillWidth()
                if (update != null) {
                    VStack(6) {
                        if (!short) Text("更新公告").classes("label").fixed()
                        ScrollView {
                            SelectableText(if (short) announcement.replace("\n\n", "\n") else announcement)
                                .classes("releaseBody").fillWidth().fixed().id("release-body")
                        }.expanded().fillWidth().css("min-height:0;overscroll-behavior:contain").id("release-scroll")
                    }.expanded().fillWidth().css("min-height:0")
                } else Spacer()
                if (error.isNotBlank()) Text(error).classes("note").fixed().id("update-error")
                if (downloading) VStack(5) {
                    Text(if (progress == 100) "正在校验并保存…" else "正在下载 $progress%").classes("hint")
                    HStack { VStack {}.height(4).css("width:$progress%;background-color:var(--primary)") }
                        .height(4).fillWidth().classes("rule")
                }.fillWidth().fixed()
                if (completed) Text("已校验 SHA-256 · " + Path.GetFileName(saved)).classes("hint").single().fixed()
                if (checking || downloading) {
                    Button("取消") { dismiss() }.classes("outline").fillWidth().id("cancel-update")
                } else if (update != null) {
                    HStack(8) {
                        Button("查看发布页") { open(update, false) }.classes(if (update.CanDownload) "outline" else "primary")
                            .expanded().id("release-page")
                        if (completed) Button("查看下载") { open(update, true) }.classes("primary").expanded().id("show-update")
                        else if (update.CanDownload) Button("立即更新") { download(update) }
                            .classes("primary").expanded().id("download-update")
                    }.fixed().fillWidth()
                    HStack(8) {
                        if (!completed) Button("忽略此版本") { ignore(update.Tag) }.classes("link").id("ignore-update")
                        Spacer()
                        Button(if (completed) "完成" else "暂不更新") { dismiss() }.classes("link").id("later-update")
                    }.fixed().fillWidth()
                } else HStack(8) {
                    if (error.isNotBlank()) Button("重试") { checkLatest(true) }.classes("outline").expanded()
                    Button("完成") { dismiss() }.classes("primary").expanded().id("close-update")
                }.fixed().fillWidth()
            }.fixed().classes("settingsPanel").width((viewport.width - 24).coerceIn(1, if (update == null) 400 else 540))
                .height((viewport.height - 24).coerceIn(1, maxHeight))
                .padding(if (short) 10 else if (compact) 15 else 20).id("update-panel")
                .configureElement { it.Role = Role.Dialog; it.AriaLabel = "应用更新"; it.Attributes["aria-modal"] = "true" }
        }.screen(appearance, viewport).key("update-layer")
            .css("position:fixed;left:0;top:0;z-index:20;align-items:center;justify-content:center;background-color:#00000050")
    }
}
