package tests

import Legado.*
import System.Net.Http.*
import System.Net.HttpStatusCode
import System.Text.Encoding
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Threading.Tasks.Task
import System.Threading.Tasks.Task1
import System.Uri

private class VoiceServer : HttpMessageHandler() {
    val requests = mutableListOf<String>()
    var redirect = ""
    var payload = "RIFF0000WAVEdata"
    var length = 0L
    var status = HttpStatusCode.OK
    var delayed = false
    var repeatRedirect = false
    override fun SendAsync(request: HttpRequestMessage, cancellationToken: CancellationToken): Task1<HttpResponseMessage> {
        check(request.Method == HttpMethod.Get)
        check(request.Headers.Authorization == null && !request.Headers.Contains("X-API-Key"))
        check(!request.Headers.Contains("Cookie") && !request.Headers.Contains("X-Client-Id"))
        requests.add(checkNotNull(request.RequestUri).AbsoluteUri)
        val reply = if (redirect.isNotEmpty()) HttpResponseMessage(HttpStatusCode.Redirect).apply {
            Headers.Location = Uri(redirect, System.UriKind.RelativeOrAbsolute)
            if (!repeatRedirect) redirect = ""
        } else HttpResponseMessage(status).apply {
            Content = ByteArrayContent(Encoding.ASCII.GetBytes(payload))
            if (length > 0) Content.Headers.ContentLength = length
        }
        return if (delayed) backgroundTask {
            Task.Delay(35, cancellationToken).await()
            reply
        } else Task.FromResult(reply)
    }
}

internal suspend fun voices() {
    val wire = Server(true)
    val client = HttpClient(wire)
    val key = WebLibrary(endpoint, "lgd_test", client)
    val url = "https://files.invalid/note?part=42&lang=zh"
    wire.reply = """{"counts":{"4":1},"keys":{"4":"q & z"}}"""
    val data = key.Summary(3, 2, ct).Key(4)
    check(wire.paths.last() == endpoint + "books/3/review/2/summary")
    val query = ReviewQuery(3, 2, 4, data, 1, "", "")
    wire.reply = """{"items":[{"id":"r","audioUrl":"$url","replies":[{"id":"1","audioUrl":"$url"}]}],"hasMore":false}"""
    val voice = key.Comments(query, ct).Items.single()
    check(wire.paths.last() == endpoint + "books/3/review/2/detail?para=4&page=1&paraData=q%20%26%20z")
    check(voice.AudioUrl == url && voice.Parts().isEmpty() && voice.Body == "〔语音〕")
    check(voice.Replies?.single()?.AudioUrl == url)
    wire.reply = """{"items":[{"id":"2","audioUrl":"$url","content":"附言"}],"hasMore":false}"""
    val reply = key.Comments(query.copy(ReviewId = "r"), ct).Items.single()
    check(wire.paths.last() == endpoint + "books/3/review/2/replies?para=4&page=1&paraData=q%20%26%20z&reviewId=r")
    check(reply.Parts().single().Text == "附言" && reply.AudioUrl == url)
    check(ReviewItem().apply { AudioUrl = "  " }.Parts().single().Text == "暂无文字内容")
    client.Dispose()

    val server = VoiceServer()
    val http = HttpClient(server)
    val loader = VoiceLoader(http)
    try {
        for (bad in listOf("file:///etc/a", "data:text/html,x", "javascript:alert(1)", "content://files/1",
            "https://user:password@files.invalid/", "https://files.invalid/@js:x", "https://files.invalid/\n1", "/foo")) {
            rejected { loader.Load(bad, ct) }
        }
        check(server.requests.isEmpty())
        val stop = CancellationTokenSource()
        stop.Cancel()
        try {
            loader.Load(url, stop.Token)
            error("Expected cancellation")
        } catch (_: System.OperationCanceledException) { }
        stop.Dispose()
        check(server.requests.isEmpty())
        server.redirect = "/final.wav"
        check(loader.Load(url, ct).Mime == "audio/wav")
        check(server.requests == listOf(url, "https://files.invalid/final.wav"))
        server.redirect = "file:///tmp/a"
        rejected { loader.Load(url, ct) }
        server.redirect = "http://files.invalid/media"
        rejected { loader.Load(url, ct) }
        check(server.requests.size == 4)
        // Real redirect chains suspend on both headers, unlike FromResult.
        server.delayed = true
        server.redirect = "https://files.invalid/final.wav"
        try {
            check(loader.Load("http://files.invalid/first", ct).Mime == "audio/wav")
        } finally {
            check(server.requests.size == 6) { "Expected two HTTP calls for 302 then 200, observed ${server.requests.size - 4}" }
        }
        check(server.requests.takeLast(2) == listOf("http://files.invalid/first", "https://files.invalid/final.wav"))
        server.redirect = "/final.wav"
        server.repeatRedirect = true
        rejected("语音地址无效") { loader.Load(url, ct) }
        check(server.requests.size == 10)
        server.redirect = ""
        server.repeatRedirect = false
        server.delayed = false
        server.payload = "ID3-audio-mp3"
        check(loader.Load(url, ct).Mime == "audio/mpeg")
        server.payload = "1234ftypM4A "
        check(loader.Load(url, ct).Mime == "audio/mp4")
        server.length = 13000000L
        rejected("12 MiB") { loader.Load(url, ct) }
        server.length = 0
        for (body in listOf("", "<html>blocked</html>", "#EXTM3U\nfile:///track")) {
            server.payload = body
            rejected { loader.Load(url, ct) }
        }
        server.status = HttpStatusCode.Forbidden
        server.payload = "<Error><Code>AccessDenied</Code><Message>Request has expired</Message><Key>private-body</Key></Error>"
        val previous = System.Environment.GetEnvironmentVariable("AWALEGADO_VOICE_DIAGNOSTICS")
        val original = System.Console.Error
        val output = System.IO.StringWriter()
        try {
            System.Console.SetError(output)
            val signed = "https://audio.invalid/private-path?token=private-query"
            System.Environment.SetEnvironmentVariable("AWALEGADO_VOICE_DIAGNOSTICS", "0")
            rejected("语音加载失败") { loader.Load(signed, ct) }
            check(output.ToString().isEmpty())
            System.Environment.SetEnvironmentVariable("AWALEGADO_VOICE_DIAGNOSTICS", "1")
            rejected("语音加载失败") { loader.Load(signed, ct) }
            val log = output.ToString()
            check("status=403" in log && "reason=expired" in log)
            check("audio.invalid" !in log && "private-" !in log && "token=" !in log)
        } finally {
            System.Console.SetError(original)
            System.Environment.SetEnvironmentVariable("AWALEGADO_VOICE_DIAGNOSTICS", previous)
            output.Dispose()
        }
        println("PASS opt-in voice diagnostics, status and error category without URLs or payload")
    } finally { http.Dispose() }
    println("PASS voice-only and mixed comments, OpenAPI replies, anonymous media requests, limits, redirects and cancellation")
}
