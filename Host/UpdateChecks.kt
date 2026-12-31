package awalegado

import AwAUI.Platform.MemoryPreferencesStore
import AwAUI.Platform.StorageProvider
import AwAUI.Size
import Legado.ReleaseClient
import Legado.UpdateTarget
import System.IO.Directory
import System.IO.File
import System.IO.Path
import System.Net.Http.*
import System.Net.HttpStatusCode
import System.Security.Cryptography.SHA256
import System.Text.Encoding
import System.Threading.CancellationToken
import System.Threading.Thread
import System.Threading.Tasks.Task
import System.Threading.Tasks.Task1
import awaui.kotlin.hosting.*

// Exercise the same release parser, HTTP and UI in a NativeAOT --frames run.
// All requests stay in this handler. No package is executed or left on disk.
private class UpdateFixture(override val StagingFolder: String) : HttpMessageHandler(), UpdateDestination {
    var version = "1.0.0"
    var checks = 0
    var downloads = 0
    var saved = false
    private val data = Encoding.UTF8.GetBytes("sample update")
    private val digest = System.Convert.ToHexString(SHA256.HashData(data))
    private val asset = UpdateTarget.Android.Asset

    override fun SendAsync(request: HttpRequestMessage, cancellationToken: CancellationToken): Task1<HttpResponseMessage> {
        val address = checkNotNull(request.RequestUri)
        val response = HttpResponseMessage(HttpStatusCode.OK)
        if (address.Host == "api.github.com") {
            checks++
            val body = """版本 $version · 构建号 40\n\n## 更新日志\n\n- [123abcd](https://github.com/IceCream-QAQ/AwALegado) `新增本地书架，支持导入 TXT 和 EPUB`\n- 书签和笔记支持双向同步\n- 修复阅读面板越界问题""" +
                """\n- 支持阅读位置同步\n- 增加评论语音播放\n- 新增阅读配色\n- 改进横屏布局"""
            response.Content = StringContent("""{"tag_name":"v$version","body":"$body","draft":false,"prerelease":false,"assets":[
                {"name":"$asset","state":"uploaded","size":${data.size},"digest":"sha256:$digest",
                "browser_download_url":"https://github.com/IceCream-QAQ/AwALegado/releases/download/v$version/$asset"}]}""")
        } else {
            downloads++
            response.Content = ByteArrayContent(data)
        }
        return Task.FromResult(response)
    }

    override suspend fun Publish(file: String, files: StorageProvider, token: CancellationToken): String {
        check(File.ReadAllText(file) == "sample update")
        saved = true
        return checkNotNull(Path.GetFileName(file))
    }

    override fun Reveal() = false
}

internal fun checkUpdates(prefix: String) {
    check(ReleaseClient.installedVersion().isNotBlank())
    val dir = Directory.CreateTempSubdirectory("awalegado-update-ui-")
    val storage = MemoryPreferencesStore()
    val mock = UpdateFixture(dir.FullName)
    val http = HttpClient(mock)
    fun launch(target: UpdateTarget, mode: String) {
        val app = Home(true)
        app.readingOptions().Store = storage
        app.enableUpdates(mock, ReleaseClient(target, "0.7.0", http))
        val desktop = target === UpdateTarget.NotifyOnly
        val size = when {
            desktop -> Size(960f, 688f)
            mode == "ignored" -> Size(568f, 320f)
            else -> Size(360f, 640f)
        }
        headless(app, size, styles) { host, platform ->
            fun pump() { Thread.Sleep(15); platform.RunFrame() }
            fun find(id: String) = locate(host.Root.RootElement, id)
            fun click(id: String) { host.Root.Input.DispatchClick(checkNotNull(find(id)) { id }); pump() }
            fun manual() {
                if (find("settings") == null) click("toggle-sidebar")
                click("settings")
                click("check-updates")
            }
            fun waitFor(id: String) {
                for (n in 0..180) { pump(); if (find(id) != null) return }
                error("Missing $id, ${find("update-error")?.TextContent}")
            }
            repeat(10) { pump() }
            if (mode == "ignored" || mode == "throttled") {
                check(find("update-panel") == null && mock.checks == if (mode == "ignored") 3 else 2)
                if (mode == "throttled") return@headless
                manual()
            }
            waitFor("release-body")
            check(find("release-body")!!.TextContent.contains("双向同步"))
            check(find("release-page") != null && find("later-update") != null && find("ignore-update") != null)
            check((find("download-update") == null) == desktop)
            val panel = find("update-panel")!!.BoundingRect
            check(panel.Top >= 0f && panel.Bottom <= size.Height && find("later-update")!!.BoundingRect.Bottom <= panel.Bottom)
            check(checkNotNull(host.Root.RootElement.ScrollController).MaxOffset.Y < 1f)
            saveFrame(host, "$prefix-update-$mode.png")
            when (mode) {
                "ignored" -> {
                    check(mock.checks == 4 && checkNotNull(find("release-scroll")!!.ScrollController).MaxOffset.Y > 0f)
                    click("later-update")
                    check(mock.downloads == 0)
                }
                "mobile" -> {
                    click("later-update")
                    check(find("update-panel") == null && mock.downloads == 0)
                    manual()
                    waitFor("release-body")
                    click("ignore-update")
                    check(find("update-panel") == null && mock.downloads == 0)
                }
                "linux" -> {
                    check(app.navigateBack())
                    pump()
                    check(find("update-panel") == null && mock.downloads == 0)
                }
                else -> {
                    click("download-update")
                    waitFor("show-update")
                    check(mock.downloads == 1 && mock.saved)
                    click("later-update")
                    mock.version = "0.7.0"
                    manual()
                    waitFor("close-update")
                    check(find("update-title")!!.TextContent == "已是最新版本")
                    click("close-update")
                }
            }
        }
        app.close()
    }
    try {
        launch(UpdateTarget.Android, "mobile")
        launch(UpdateTarget.Android, "throttled")
        storage.Remove("AwALegado.lastUpdateCheck")
        launch(UpdateTarget.Android, "ignored")
        storage.Remove("AwALegado.lastUpdateCheck")
        mock.version = "1.1.0"
        launch(UpdateTarget.NotifyOnly, "linux")
        storage.Remove("AwALegado.lastUpdateCheck")
        launch(UpdateTarget.Android, "download")
        println("PASS release body, reminder, ignored version, throttling, Linux notice and user-triggered download")
    } finally { http.Dispose(); dir.Delete(true) }
}
