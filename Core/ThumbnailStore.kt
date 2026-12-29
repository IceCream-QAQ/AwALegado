package Legado

import System.DateTime
import System.Exception
import System.Guid
import System.IO.*
import System.Net.Http.*
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Threading.Monitor
import System.Threading.SemaphoreSlim
import System.TimeSpan
import System.Uri

// OpenAPI supplies image addresses but not an authenticated image proxy.
// Keep the public fetcher independent of both authenticated transports.
private val publicImages = HttpClient(HttpClientHandler().apply {
    AllowAutoRedirect = false
    UseCookies = false
    UseDefaultCredentials = false
})

private const val memoryLimit = 8 * 1024 * 1024
private const val diskLimit = 64L * 1024 * 1024
private const val maxAge = 7L * 24 * 60 * 60 * 10000000
private val cacheLock = Any()

private class CachedImage(val name: String, val data: UByteArray, val time: Long)

// One in-memory cache per session. The disk budget is shared by all sessions,
// but filenames are scoped to the server, account or key, book and image role.
class ThumbnailStore(
    private val account: AccountLibrary?, private val scope: String, folder: String,
    private val anonymous: HttpClient = publicImages
) {
    private val directory = Path.Combine(folder, "thumbnails")
    private val hot = mutableListOf<CachedImage>()
    private var used = 0
    private val slots = SemaphoreSlim(4, 4)

    private fun name(id: Long, url: String, cover: Boolean) =
        fingerprint("$scope\n$id\n$cover\n$url") + ".img"

    private fun remember(item: CachedImage) {
        val old = hot.firstOrNull { it.name == item.name }
        if (old != null) {
            hot.remove(old)
            used -= old.data.size
        }
        hot.add(item)
        used += item.data.size
        while (used > memoryLimit || hot.size > 128) used -= hot.removeAt(0).data.size
    }

    private fun cached(name: String): UByteArray? {
        Monitor.Enter(cacheLock)
        try {
            val earliest = DateTime.UtcNow.Ticks - maxAge
            val match = hot.firstOrNull { it.name == name && it.time >= earliest }
            if (match != null) {
                remember(match)
                return match.data
            }
            val file = FileInfo(Path.Combine(directory, name))
            if (!file.Exists) return null
            if (file.Length !in 1L..maxImageBytes.toLong() || file.LastWriteTimeUtc.Ticks < earliest) {
                file.Delete()
                return null
            }
            val bytes = File.ReadAllBytes(file.FullName)
            remember(CachedImage(name, bytes, file.LastWriteTimeUtc.Ticks))
            return bytes
        } catch (_: Exception) { return null }
        finally { Monitor.Exit(cacheLock) }
    }

    private fun trim() {
        val earliest = DateTime.UtcNow.Ticks - maxAge
        val files = mutableListOf<FileInfo>()
        var size = 0L
        for (file in DirectoryInfo(directory).GetFiles("*.img")) {
            if (file.LastWriteTimeUtc.Ticks < earliest) file.Delete()
            else {
                files.add(file)
                size += file.Length
            }
        }
        while (files.isNotEmpty() && (size > diskLimit || files.size > 1024)) {
            var oldest = files.first()
            for (file in files) if (file.LastWriteTimeUtc.Ticks < oldest.LastWriteTimeUtc.Ticks) oldest = file
            size -= oldest.Length
            oldest.Delete()
            files.remove(oldest)
        }
    }

    private fun save(name: String, bytes: UByteArray) {
        Monitor.Enter(cacheLock)
        try {
            remember(CachedImage(name, bytes, DateTime.UtcNow.Ticks))
            Directory.CreateDirectory(directory)
            val temp = Path.Combine(directory, Guid.NewGuid().ToString("N") + ".part")
            try {
                File.WriteAllBytes(temp, bytes)
                File.Move(temp, Path.Combine(directory, name), true)
            } finally { if (File.Exists(temp)) File.Delete(temp) }
            trim()
        } catch (_: Exception) { /* A read-only cache must not hide a valid image. */ }
        finally { Monitor.Exit(cacheLock) }
    }

    // Do not let a broken response keep a repaired image hidden for a week.
    fun Reject(id: Long, raw: String, cover: Boolean) {
        if (raw.startsWith("data:", true)) return
        backgroundTask {
            val key = name(id, raw, cover)
            Monitor.Enter(cacheLock)
            try {
                val old = hot.firstOrNull { it.name == key }
                if (old != null) { hot.remove(old); used -= old.data.size }
                File.Delete(Path.Combine(directory, key))
            } catch (_: Exception) { }
            finally { Monitor.Exit(cacheLock) }
        }
    }

    suspend fun Load(id: Long, raw: String, cover: Boolean, ct: CancellationToken): UByteArray {
        if (id <= 0 || raw.isBlank()) throw ReaderError("图片地址无效。")
        slots.WaitAsync(ct).await()
        try {
            ct.ThrowIfCancellationRequested()
            if (raw.startsWith("data:", true)) return inlineImage(raw)
            val key = name(id, raw, cover)
            cached(key)?.let { return it }
            val bytes = when {
                account == null -> fetch(raw, ct)
                cover -> account.Cover(id, raw, ct)
                else -> account.ReviewImage(id, ReviewPart("头像", raw, true), ct)
            }
            ct.ThrowIfCancellationRequested()
            if (bytes.isEmpty() || bytes.size > maxImageBytes) throw ReaderError("图片大小无效。")
            save(key, bytes)
            return bytes
        } finally { slots.Release() }
    }

    private fun address(value: String): Uri {
        val safe = mediaAddress(value)
        if (safe.isEmpty()) throw ReaderError("图片地址无效。")
        return Uri(safe)
    }

    private suspend fun fetch(raw: String, ct: CancellationToken): UByteArray {
        var url = address(raw)
        val timeout = CancellationTokenSource.CreateLinkedTokenSource(ct)
        try {
            timeout.CancelAfter(TimeSpan.FromSeconds(20.0))
            val token = timeout.Token
            var redirects = 0
            while (true) {
                val request = HttpRequestMessage(HttpMethod.Get, url)
                try {
                    request.Headers.Accept.ParseAdd("image/*")
                    val response = anonymous.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, token).await()
                    try {
                        val status = System.Convert.ToInt32(response.StatusCode)
                        if (status in listOf(301, 302, 303, 307, 308)) {
                            val location = response.Headers.Location
                            if (location == null || ++redirects > 3) throw ReaderError("图片地址无效。")
                            val next = address(Uri(url, location).AbsoluteUri)
                            if (url.Scheme == "https" && next.Scheme != "https") throw ReaderError("图片地址无效。")
                            url = next
                            continue
                        }
                        if (status != 200 || (response.Content.Headers.ContentLength ?: 0L) > maxImageBytes)
                            throw ReaderError("图片加载失败。")
                        response.Content.LoadIntoBufferAsync(maxImageBytes.toLong(), token).await()
                        return response.Content.ReadAsByteArrayAsync(token).await()
                    } finally { response.Dispose() }
                } finally { request.Dispose() }
            }
        } finally { timeout.Dispose() }
    }
}
