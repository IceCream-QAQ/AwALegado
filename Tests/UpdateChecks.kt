package tests

import Legado.*
import System.IO.*
import System.Net.Http.*
import System.Net.HttpStatusCode
import System.Security.Cryptography.SHA256
import System.Text.Encoding
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Threading.Tasks.*
import System.Uri

private const val origin = "https://github.com/IceCream-QAQ/AwALegado/releases"
private const val api = "https://api.github.com/repos/IceCream-QAQ/AwALegado/releases/latest"

private class GithubFixture : HttpMessageHandler() {
    val bytes = Encoding.UTF8.GetBytes("test payload")
    val hash = System.Convert.ToHexString(SHA256.HashData(bytes))
    var asset = "AwALegado-windows-amd64.exe"
    var redirect = "https://release-assets.githubusercontent.com/test"
    var count = 0

    fun json(name: String = asset): String =
        """{"tag_name":"v1.10.0","body":"## 变更\n修复阅读位置","draft":false,"prerelease":false,"assets":[
        {"name":"$name","state":"uploaded","size":${bytes.size},"digest":"sha256:$hash",
         "browser_download_url":"$origin/download/v1.10.0/$name"}]}"""

    override fun SendAsync(request: HttpRequestMessage, cancellationToken: CancellationToken): Task1<HttpResponseMessage> {
        count++
        check(request.Headers.Authorization == null && !request.Headers.Contains("X-API-Key") &&
            !request.Headers.Contains("Cookie") && request.Method == HttpMethod.Get)
        val url = request.RequestUri!!.AbsoluteUri
        val response = when (url) {
            api -> HttpResponseMessage(HttpStatusCode.OK).apply { Content = StringContent(json()) }
            "$origin/download/v1.10.0/$asset" -> HttpResponseMessage(HttpStatusCode.Redirect).apply {
                Headers.Location = Uri(redirect)
            }
            "https://release-assets.githubusercontent.com/test" ->
                HttpResponseMessage(HttpStatusCode.OK).apply { Content = ByteArrayContent(bytes) }
            else -> error("Unexpected update request")
        }
        return Task.FromResult(response)
    }
}

internal suspend fun updates() {
    val fixture = GithubFixture()
    val http = HttpClient(fixture)
    val folder = Directory.CreateTempSubdirectory("awalegado-updates-")
    try {
        val client = ReleaseClient(UpdateTarget.Windows, "1.9.9", http)
        val update = checkNotNull(client.Check(ct))
        check(fixture.count == 1 && update.Tag == "v1.10.0" && update.Body == "## 变更\n修复阅读位置")
        check(update.Asset == "AwALegado-windows-amd64.exe" && update.Page == "$origin/tag/v1.10.0")
        val json = fixture.json()
        val sha = "a".repeat(40)
        fun promoted(build: Int, source: String = sha) =
            json.replace("## 变更", "<!-- awalegado build=$build commit=$source -->\\n## 变更")
        val dev = ReleaseClient(UpdateTarget.Windows, "1.9.9", http, 40, sha)
        check(dev.Parse(promoted(40)) == null)
        check(dev.Parse(promoted(41)) == null)
        check(dev.Parse(promoted(39, "b".repeat(40))) == null)
        check(dev.Parse(promoted(40, "b".repeat(40))) == null)
        val newer = promoted(41, "b".repeat(40))
        check(dev.Parse(newer)?.Body == update.Body)
        check(ReleaseClient(UpdateTarget.Windows, "1.10.0", http, 40, sha).Parse(newer)?.CanDownload == true)
        check(dev.Parse(json) != null)
        check(ReleaseClient.installedBuild() > 0)
        System.Environment.GetEnvironmentVariable("AWALEGADO_COMMIT")?.let {
            check(ReleaseClient.installedCommit() == it)
        }
        check(ReleaseClient(UpdateTarget.Windows, "1.10.0").Parse(json) == null)
        check(ReleaseClient(UpdateTarget.Windows, "2.0.0").Parse(json) == null)
        check(ReleaseClient(UpdateTarget.Windows, "1.10.0-rc.1").Parse(json)?.CanDownload == true)
        check(client.Parse(json.replace("false", "true")) == null)
        check(client.Parse(json.replace("v1.10.0", "v1.10.0-beta.1")) == null)
        check(client.Parse(json.replace(fixture.hash, ""))?.CanDownload == false)
        check(client.Parse(json.replace("github.com", "else.invalid"))?.CanDownload == false)
        check(client.Parse(fixture.json("AwALegado-android-arm64-release.apk"))?.CanDownload == false)
        check(ReleaseClient(UpdateTarget.Mac, "1.0.0").Parse(fixture.json("AwALegado-macos-arm64.dmg"))?.CanDownload == true)
        val android = ReleaseClient(UpdateTarget.Android, "1.0.0")
        check(android.Parse(fixture.json("AwALegado-android-arm64-release.apk"))?.CanDownload == true)
        check(android.Parse(fixture.json("AwALegado-android-arm64-debug.apk"))?.CanDownload == false)

        val linux = ReleaseClient(UpdateTarget.NotifyOnly, "1.0.0", http)
        val notice = checkNotNull(linux.Check(ct))
        check(!notice.CanDownload && notice.Body == update.Body)
        rejected { linux.Download(notice, folder.FullName, ct) { } }
        rejected { linux.Download(update, folder.FullName, ct) { } }
        check(fixture.count == 2)

        var percent = 0
        val file = client.Download(update, folder.FullName, ct) { percent = it }
        check(percent == 100 && File.ReadAllText(file) == "test payload")
        val other = client.Download(update, folder.FullName, ct) { }
        check(other != file && File.Exists(file))
        val bad = checkNotNull(client.Parse(json.replace(fixture.hash, "A".repeat(64))))
        rejected("校验失败") { client.Download(bad, folder.FullName, ct) { } }
        val wrongSize = checkNotNull(client.Parse(json.replace("\"size\":${fixture.bytes.size}", "\"size\":42")))
        rejected("大小不符") { client.Download(wrongSize, folder.FullName, ct) { } }
        val stop = CancellationTokenSource()
        try {
            client.Download(update, folder.FullName, stop.Token) { stop.Cancel() }
            error("Expected cancellation")
        } catch (_: System.OperationCanceledException) { }
        finally { stop.Dispose() }
        fixture.redirect = "https://release-assets.githubusercontent.com.example.org/not-github"
        rejected("地址无效") { client.Download(update, folder.FullName, ct) { } }
        check(Directory.GetFiles(folder.FullName).size == 2)
        check(ReleaseClient.installedVersion().isNotBlank())
        println("PASS Release checks, v${ReleaseClient.installedVersion()}, stable version ordering, targets, Linux notice, integrity, cancellation and no overwrite")
    } finally { http.Dispose(); folder.Delete(true) }
}
