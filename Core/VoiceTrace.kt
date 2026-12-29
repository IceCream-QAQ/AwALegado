package Legado

import System.Environment
import System.Exception
import System.Guid
import System.Net.Http.*
import System.Text.Encoding
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Uri

// Opt-in, one random correlation ID per tap. Never print the URL, host,
// headers, exception text or response data, even when a request fails.
internal class VoiceTrace {
    private val enabled = Environment.GetEnvironmentVariable("AWALEGADO_VOICE_DIAGNOSTICS") == "1"
    private val id = if (enabled) Guid.NewGuid().ToString("N").take(8) else ""
    private val start = Environment.TickCount64
    var stage = "address"

    fun event(summary: String) {
        if (!enabled) return
        try {
            System.Console.Error.WriteLine("[Voice] id=$id ms=${Environment.TickCount64 - start} stage=$stage $summary")
        } catch (_: Exception) { }
    }

    fun request(url: Uri, hop: Int) {
        stage = "request"
        if (enabled) event("hop=$hop scheme=${url.Scheme} query=${url.Query.isNotEmpty()}")
    }

    fun redirect(url: Uri, next: Uri, reply: HttpResponseMessage) {
        if (!enabled) return
        event("same_host=${url.IdnHost == next.IdnHost} scheme=${next.Scheme} " +
            "same_uri=${url == next} same_path=${url.AbsolutePath == next.AbsolutePath} " +
            "same_query=${url.Query == next.Query} set_cookie=${reply.Headers.Contains("Set-Cookie")}")
    }

    fun response(reply: HttpResponseMessage, status: Int) {
        stage = "response"
        if (!enabled) return
        val type = when (val value = reply.Content.Headers.ContentType?.MediaType?.lowercase()) {
            "audio/mpeg", "audio/mp4", "audio/wav", "audio/aac", "audio/amr", "audio/ogg", "audio/webm",
            "audio/flac", "application/octet-stream", "text/html", "text/plain", "application/json",
            "application/xml", "text/xml", "application/vnd.apple.mpegurl" -> value
            null -> "missing"
            else -> "other"
        }
        event("status=$status type=$type length=${reply.Content.Headers.ContentLength ?: -1L}")
    }

    // Only recognise fixed error categories in a short, non-persistent prefix.
    // A failed diagnostic read cannot replace the original playback error.
    suspend fun rejection(reply: HttpResponseMessage, token: CancellationToken) {
        if (!enabled) return
        val limit = CancellationTokenSource.CreateLinkedTokenSource(token)
        try {
            limit.CancelAfter(1500)
            val stream = reply.Content.ReadAsStreamAsync(limit.Token).await()
            val bytes = UByteArray(4096)
            val n = stream.ReadAsync(bytes, 0, bytes.size, limit.Token).await()
            event("reason=" + classify(Encoding.UTF8.GetString(bytes, 0, n)))
        } catch (_: Exception) { event("reason=unavailable") }
        finally { limit.Dispose() }
    }

    fun payload(bytes: UByteArray) {
        stage = "format"
        if (!enabled) return
        val prefix = Encoding.ASCII.GetString(bytes, 0, minOf(64, bytes.size)).trimStart()
        val kind = when {
            "#!SILK" in prefix -> "silk"
            prefix.startsWith("#EXTM3U") -> "playlist"
            prefix.startsWith("<") -> "markup"
            prefix.startsWith("{") -> "json"
            else -> "binary"
        }
        event("bytes=${bytes.size} kind=$kind")
    }

    private fun classify(prefix: String): String {
        val text = prefix.lowercase()
        return when {
            text.isBlank() -> "empty"
            "request has expired" in text || "expiredtoken" in text || "url expired" in text ||
                "signature expired" in text || "requestexpired" in text || "已过期" in text -> "expired"
            "requesttimetooskewed" in text -> "time_skew"
            "signaturedoesnotmatch" in text || "invalidsignature" in text -> "signature_mismatch"
            "nosuchkey" in text || "blobnotfound" in text -> "object_not_found"
            "referer" in text || "referrer" in text || "hotlink" in text || "防盗链" in text -> "referer"
            "accessdenied" in text || "access denied" in text -> "access_denied"
            "too many requests" in text || "slowdown" in text -> "rate_limit"
            "cloudflare" in text -> "cloudflare"
            "forbidden" in text -> "forbidden"
            else -> "unspecified"
        }
    }
}
