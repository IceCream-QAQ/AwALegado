package Legado

import System.Convert
import System.Net.Http.*
import System.Text.Encoding
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.TimeSpan
import System.Uri
import System.UriKind

// This client never carries a Legado session, cookies or default credentials.
// Only a deliberate tap downloads media. Keep redirects subject to the same
// policy and hand a bounded recording (never a source-controlled URI) to the OS.
private val voiceHttp = HttpClient(HttpClientHandler().apply {
    AllowAutoRedirect = false
    UseCookies = false
})
private const val maxVoiceBytes = 12 * 1024 * 1024

class VoiceRecording(val Bytes: UByteArray, val Mime: String)

private fun recording(bytes: UByteArray): VoiceRecording {
    if (bytes.size < 12 || bytes.size > maxVoiceBytes) throw ReaderError("语音文件无效")
    // Sources often use signed URLs without extensions, or octet-stream.
    // Recognise the container rather than trusting a file name or playlist.
    val head = Encoding.ASCII.GetString(bytes, 0, 12)
    val mime = when {
        head.startsWith("RIFF") && head.endsWith("WAVE") -> "audio/wav"
        head.substring(4, 8) == "ftyp" -> "audio/mp4"
        head.startsWith("OggS") -> "audio/ogg"
        head.startsWith("fLaC") -> "audio/flac"
        head.startsWith("#!AMR") -> "audio/amr"
        head.startsWith("ID3") -> "audio/mpeg"
        bytes[0].toInt() == 255 && (bytes[1].toInt() and 0xf6) == 0xf0 -> "audio/aac"
        bytes[0].toInt() == 255 && (bytes[1].toInt() and 0xe0) == 0xe0 -> "audio/mpeg"
        bytes[0].toInt() == 0x1a && bytes[1].toInt() == 0x45 && bytes[2].toInt() == 0xdf && bytes[3].toInt() == 0xa3 -> "audio/webm"
        else -> throw ReaderError("不支持的语音格式")
    }
    return VoiceRecording(bytes, mime)
}

class VoiceLoader(private val http: HttpClient = voiceHttp) {
    private fun address(raw: String): Uri {
        val value = mediaAddress(raw.trim())
        if (value.isEmpty()) throw ReaderError("语音地址无效")
        return Uri(value, UriKind.Absolute)
    }

    suspend fun Load(raw: String, ct: CancellationToken): VoiceRecording {
        val trace = VoiceTrace()
        trace.event("start")
        try {
            return load(raw, ct, trace)
        } catch (ex: System.Exception) {
            val reason = when (ex) {
                is System.OperationCanceledException -> if (ct.IsCancellationRequested) "cancelled" else "timeout"
                is HttpRequestException -> "http_" + ex.HttpRequestError.toString()
                is ReaderError -> "rejected"
                else -> "unexpected"
            }
            trace.event("failure=$reason")
            throw ex
        }
    }

    private suspend fun load(raw: String, ct: CancellationToken, trace: VoiceTrace): VoiceRecording {
        ct.ThrowIfCancellationRequested()
        val url = address(raw)
        val timeout = CancellationTokenSource.CreateLinkedTokenSource(ct)
        try {
            timeout.CancelAfter(TimeSpan.FromSeconds(25.0))
            return fetch(url, timeout.Token, trace, 0)
        } finally { timeout.Dispose() }
    }

    // With DotKt 0.9.37 a suspended SendAsync in the old continue/finally
    // loop could resume on the same 302 without issuing the next request.
    // One invocation per hop, sharing one deadline. Always dispose the prior
    // response before following Location. The depth is at most four.
    private suspend fun fetch(url: Uri, token: CancellationToken, trace: VoiceTrace, hop: Int): VoiceRecording {
        token.ThrowIfCancellationRequested()
        trace.request(url, hop)
        val request = HttpRequestMessage(HttpMethod.Get, url)
        val next: Uri
        try {
            request.Headers.Accept.ParseAdd("audio/*, application/octet-stream")
            val response = http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, token).await()
            try {
                val status = Convert.ToInt32(response.StatusCode)
                trace.response(response, status)
                if (status in listOf(301, 302, 303, 307, 308)) {
                    trace.stage = "redirect"
                    val location = response.Headers.Location
                    if (location == null || hop >= 3) throw ReaderError("语音地址无效")
                    next = address(Uri(url, location).AbsoluteUri)
                    trace.redirect(url, next, response)
                    if (url.Scheme == "https" && next.Scheme != "https") throw ReaderError("语音地址无效")
                } else {
                    if (!response.IsSuccessStatusCode) {
                        trace.rejection(response, token)
                        throw ReaderError("语音加载失败")
                    }
                    trace.stage = "download"
                    if ((response.Content.Headers.ContentLength ?: 0L) > maxVoiceBytes)
                        throw ReaderError("语音超过 12 MiB")
                    response.Content.LoadIntoBufferAsync(maxVoiceBytes.toLong(), token).await()
                    val bytes = response.Content.ReadAsByteArrayAsync(token).await()
                    trace.payload(bytes)
                    val audio = recording(bytes)
                    trace.event("ready=${audio.Mime}")
                    return audio
                }
            } finally { response.Dispose() }
        } finally { request.Dispose() }
        return fetch(next, token, trace, hop + 1)
    }
}
