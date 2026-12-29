package Legado

import System.Convert
import System.Guid
import System.IO.*
import System.Net.Http.*
import System.OperatingSystem
import System.Runtime.InteropServices.Architecture
import System.Runtime.InteropServices.RuntimeInformation
import System.Security.Cryptography.SHA256
import System.Text.Encoding
import System.Text.Json.*
import System.Text.RegularExpressions.Regex
import System.Text.RegularExpressions.RegexOptions
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Threading.Tasks.*
import System.TimeSpan
import System.Uri
import System.Version

private const val repository = "IceCream-QAQ/AwALegado"
private const val releases = "https://github.com/$repository/releases"
private const val latest = "https://api.github.com/repos/$repository/releases/latest"
private const val maxPackage = 512L * 1024 * 1024
private val versionFormat = Regex("""\A(0|[1-9][0-9]{0,4})\.(0|[1-9][0-9]{0,4})\.(0|[1-9][0-9]{0,4})(?:-(beta|rc)\.(0|[1-9][0-9]*))?\z""", RegexOptions.NonBacktracking)
private val digestFormat = Regex("""\Asha256:[0-9a-fA-F]{64}\z""", RegexOptions.NonBacktracking)
private val releaseIdentity = Regex("""\A<!-- awalegado build=([1-9][0-9]{0,4}) commit=([0-9a-f]{40}) -->\r?\n""", RegexOptions.NonBacktracking)

class UpdateTarget private constructor(val Asset: String) {
    companion object {
        val Windows = UpdateTarget("AwALegado-windows-amd64.exe")
        val Mac = UpdateTarget("AwALegado-macos-arm64.dmg")
        val Android = UpdateTarget("AwALegado-android-arm64-release.apk")
        val NotifyOnly = UpdateTarget("")

        fun Current(): UpdateTarget? {
            val arch = RuntimeInformation.ProcessArchitecture
            return when {
                OperatingSystem.IsIOS() || OperatingSystem.IsMacCatalyst() -> null
                OperatingSystem.IsAndroid() -> if (arch == Architecture.Arm64) Android else NotifyOnly
                OperatingSystem.IsMacOS() -> if (arch == Architecture.Arm64) Mac else NotifyOnly
                OperatingSystem.IsWindows() -> if (arch == Architecture.X64) Windows else NotifyOnly
                OperatingSystem.IsLinux() -> NotifyOnly
                else -> null
            }
        }
    }
}

class AppRelease internal constructor(
    val Tag: String, val Body: String, val Asset: String = "", val Size: Long = 0L, val Digest: String = ""
) {
    val Page get() = "$releases/tag/$Tag"
    val CanDownload get() = Asset.isNotEmpty()
    val FileName get() = Asset.replace("AwALegado-", "AwALegado-$Tag-")
}

private val github = HttpClient(HttpClientHandler().apply {
    AllowAutoRedirect = false
    UseCookies = false
}).apply {
    DefaultRequestHeaders.UserAgent.ParseAdd("AwALegado")
}

// No credentials from the connected library are used for GitHub requests.
class ReleaseClient(val Target: UpdateTarget, val Installed: String, private val http: HttpClient,
                    val Build: Int = 0, private val commit: String = "") {
    constructor(target: UpdateTarget, installed: String) : this(target, installed, github)
    constructor(target: UpdateTarget) : this(target, installedVersion(), github, installedBuild(), installedCommit())

    companion object {
        private val identity = Encoding.UTF8.GetString(Resources.Read("ReaderVersion.txt")).removePrefix("\uFEFF").split('\n')
        fun installedVersion() = identity.first().trim()
        fun installedBuild() = identity.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
        fun installedCommit() = identity.getOrNull(2)?.trim().orEmpty()
    }

    private fun numeric(value: String): Version {
        if (!versionFormat.IsMatch(value)) throw ReaderError("无法识别版本号。")
        return Version(value.substringBefore('-'))
    }

    // Promotions can change the tag without changing the installed binary.
    // Match the commit for identity and use the build number for ordering.
    fun Parse(json: String): AppRelease? {
        val doc = JsonDocument.Parse(json)
        try {
            val info = doc.RootElement
            if (info.GetProperty("draft").GetBoolean() || info.GetProperty("prerelease").GetBoolean()) return null
            val tag = info.GetProperty("tag_name").GetString().orEmpty()
            if (!tag.startsWith("v") || '-' in tag) return null
            val published = numeric(tag.substring(1))
            val notes = info.GetProperty("body").GetString().orEmpty()
            val identity = releaseIdentity.Match(notes)
            if (identity.Success && commit.equals(identity.Groups[2].Value, true)) return null
            if (identity.Success && Build > 0) {
                if (identity.Groups[1].Value.toInt() <= Build) return null
            } else {
                // Older releases do not have a machine-readable identity.
                val compare = published.CompareTo(numeric(Installed))
                if (compare < 0 || compare == 0 && '-' !in Installed) return null
            }
            val body = if (identity.Success) notes.substring(identity.Length) else notes
            val page = AppRelease(tag, body)
            val expected = Target.Asset
            if (expected.isEmpty()) return page
            // Missing or incomplete assets still allow viewing the announcement.
            try {
                val assets = info.GetProperty("assets")
                for (i in 0 until assets.GetArrayLength()) {
                    val file = assets[i]
                    if (file.GetProperty("name").GetString() != expected) continue
                    val size = file.GetProperty("size").GetInt64()
                    val digest = file.GetProperty("digest").GetString().orEmpty()
                    if (file.GetProperty("state").GetString() != "uploaded" || size <= 0 || size > maxPackage ||
                        !digestFormat.IsMatch(digest) ||
                        file.GetProperty("browser_download_url").GetString() != "$releases/download/$tag/$expected") return page
                    return AppRelease(tag, body, expected, size, digest.substring(7))
                }
            } catch (_: System.Exception) { return page }
            return page
        } finally { doc.Dispose() }
    }

    suspend fun Check(ct: CancellationToken): AppRelease? {
        val timeout = CancellationTokenSource.CreateLinkedTokenSource(ct)
        try {
            timeout.CancelAfter(TimeSpan.FromSeconds(15.0))
            val request = HttpRequestMessage(HttpMethod.Get, latest)
            try {
                request.Headers.Accept.ParseAdd("application/vnd.github+json")
                val response = http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, timeout.Token).await()
                try {
                    if (!response.IsSuccessStatusCode) throw ReaderError("无法访问 GitHub Release，请稍后重试。")
                    response.Content.LoadIntoBufferAsync(2L * 1024 * 1024, timeout.Token).await()
                    return Parse(response.Content.ReadAsStringAsync(timeout.Token).await())
                } finally { response.Dispose() }
            } finally { request.Dispose() }
        } finally { timeout.Dispose() }
    }

    private suspend fun open(release: AppRelease, token: CancellationToken): HttpResponseMessage {
        var url = Uri("$releases/download/${release.Tag}/${Target.Asset}")
        var redirects = 0
        while (true) {
            val response = http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, token).await()
            if (Convert.ToInt32(response.StatusCode) == 200) return response
            try {
                val status = Convert.ToInt32(response.StatusCode)
                val location = response.Headers.Location
                if (status !in listOf(301, 302, 303, 307, 308) || location == null || ++redirects > 4)
                    throw ReaderError("下载失败，请稍后重试。")
                val next = Uri(url, location)
                if (next.Scheme != "https" || !next.IsDefaultPort || next.UserInfo.isNotEmpty() ||
                    next.IdnHost !in listOf("github.com", "release-assets.githubusercontent.com",
                        "objects.githubusercontent.com", "github-releases.githubusercontent.com"))
                    throw ReaderError("更新下载地址无效。")
                url = next
            } finally { response.Dispose() }
        }
    }

    // Stage on the destination volume. Do not expose a partial package or
    // overwrite an earlier file. The caller decides how to present it.
    suspend fun Download(release: AppRelease, folder: String, ct: CancellationToken, progress: (Int) -> Unit): String {
        if (!release.CanDownload || release.Asset != Target.Asset || !release.Tag.startsWith("v") ||
            !versionFormat.IsMatch(release.Tag.substring(1)) || release.Size !in 1L..maxPackage)
            throw ReaderError("此平台请前往发布页下载。")
        ct.ThrowIfCancellationRequested()
        Directory.CreateDirectory(folder)
        val temp = Path.Combine(folder, ".awalegado-" + Guid.NewGuid().ToString("N") + ".part")
        val timeout = CancellationTokenSource.CreateLinkedTokenSource(ct)
        try {
            timeout.CancelAfter(TimeSpan.FromMinutes(4.0))
            val token = timeout.Token
            val response = open(release, token)
            try {
                val length = response.Content.Headers.ContentLength
                if (length != null && length != release.Size) throw ReaderError("安装包大小不符，已取消下载。")
                val input = response.Content.ReadAsStreamAsync(token).await()
                val output = FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None)
                try {
                    val buffer = UByteArray(65536)
                    var total = 0L
                    var displayed = -1
                    while (true) {
                        val count = input.ReadAsync(buffer, 0, buffer.size, token).await()
                        if (count == 0) break
                        total += count
                        if (total > release.Size) throw ReaderError("安装包大小不符，已取消下载。")
                        output.Write(buffer, 0, count)
                        val percent = (total * 100 / release.Size).toInt()
                        if (percent != displayed) { displayed = percent; progress(percent) }
                    }
                    if (total != release.Size) throw ReaderError("下载未完成，请重试。")
                } finally { output.Dispose() }
            } finally { response.Dispose() }
            token.ThrowIfCancellationRequested()
            val file = File.OpenRead(temp)
            val hash = try { Convert.ToHexString(SHA256.HashData(file)) } finally { file.Dispose() }
            if (!release.Digest.equals(hash, true)) throw ReaderError("安装包校验失败，请重新下载。")
            token.ThrowIfCancellationRequested()
            val name = release.FileName
            var path = Path.Combine(folder, name)
            var index = 1
            while (File.Exists(path)) {
                path = Path.Combine(folder, Path.GetFileNameWithoutExtension(name) + " (${index++})" + Path.GetExtension(name))
            }
            File.Move(temp, path)
            return path
        } finally {
            timeout.Dispose()
            if (File.Exists(temp)) File.Delete(temp)
        }
    }
}
