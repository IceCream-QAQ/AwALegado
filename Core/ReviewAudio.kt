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
        ct.ThrowIfCancellationRequested()
        var url = address(raw)
        val timeout = CancellationTokenSource.CreateLinkedTokenSource(ct)
        try {
            timeout.CancelAfter(TimeSpan.FromSeconds(25.0))
            val token = timeout.Token
            var redirects = 0
            while (true) {
                val request = HttpRequestMessage(HttpMethod.Get, url)
                try {
                    request.Headers.Accept.ParseAdd("audio/*, application/octet-stream")
                    val response = http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, token).await()
                    try {
                        val status = Convert.ToInt32(response.StatusCode)
                        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                            val location = response.Headers.Location
                            if (location == null || ++redirects > 3) throw ReaderError("语音地址无效")
                            val next = address(Uri(url, location).AbsoluteUri)
                            if (url.Scheme == "https" && next.Scheme != "https") throw ReaderError("语音地址无效")
                            url = next
                            continue
                        }
                        if (!response.IsSuccessStatusCode) throw ReaderError("语音加载失败")
                        if ((response.Content.Headers.ContentLength ?: 0L) > maxVoiceBytes)
                            throw ReaderError("语音超过 12 MiB")
                        response.Content.LoadIntoBufferAsync(maxVoiceBytes.toLong(), token).await()
                        return recording(response.Content.ReadAsByteArrayAsync(token).await())
                    } finally { response.Dispose() }
                } finally { request.Dispose() }
            }
        } finally { timeout.Dispose() }
    }
}
