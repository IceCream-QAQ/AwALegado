package tests

import Legado.*
import System.IO.*
import System.Net.Http.*
import System.Net.HttpStatusCode
import System.Text.Encoding
import System.Threading.CancellationToken
import System.Threading.Tasks.*
import System.Uri

private class Images : HttpMessageHandler() {
    var redirect = ""
    var count = 0
    var length = 0L
    override fun SendAsync(request: HttpRequestMessage, cancellationToken: CancellationToken): Task1<HttpResponseMessage> {
        check(request.Method == HttpMethod.Get && request.Headers.Authorization == null)
        for (header in listOf("Cookie", "X-API-Key", "X-Client-Id")) check(!request.Headers.Contains(header))
        count++
        val reply = if (redirect.isNotEmpty()) HttpResponseMessage(HttpStatusCode.Redirect).apply {
            Headers.Location = Uri(redirect, System.UriKind.RelativeOrAbsolute)
            redirect = ""
        } else HttpResponseMessage(HttpStatusCode.OK).apply {
            Content = ByteArrayContent(Encoding.ASCII.GetBytes("image-$count"))
            if (length != 0L) Content.Headers.ContentLength = length
        }
        return Task.FromResult(reply)
    }
}

internal suspend fun thumbnails() {
    val dir = Directory.CreateTempSubdirectory("awalegado-thumbnails-")
    val handler = Images()
    val http = HttpClient(handler)
    val wire = Server(true)
    val client = HttpClient(wire)
    try {
        val key = WebLibrary(endpoint, "lgd_test", client)
        val photo = "https://art.invalid/image.jpg?size=42"
        wire.reply = """{"items":[{"avatar":"$photo","replies":[{"avatar":"$photo"}]}],"hasMore":false}"""
        val row = key.Comments(ReviewQuery(7, 0, 2, "", 1, "", ""), ct).Items.single()
        check(row.Avatar == photo && row.Replies?.single()?.Avatar == photo)
        val scope = key.Marks.Scope
        val store = ThumbnailStore(null, scope, dir.FullName, http)
        handler.redirect = "/large.jpg"
        check(Encoding.ASCII.GetString(store.Load(7, photo, true, ct)) == "image-2")
        check(store.Load(7, photo, true, ct).size == 7 && handler.count == 2)
        val cached = Directory.GetFiles(Path.Combine(dir.FullName, "thumbnails")).single()
        check("lgd_" !in cached && "art.invalid" !in cached)
        val reopened = ThumbnailStore(null, scope, dir.FullName, http)
        check(reopened.Load(7, photo, true, ct).size == 7 && handler.count == 2)
        check(reopened.Load(7, photo, false, ct).size == 7 && handler.count == 3)
        val other = ThumbnailStore(null, WebLibrary(endpoint, "lgd_other").Marks.Scope, dir.FullName, http)
        check(other.Load(7, photo, true, ct).size == 7 && handler.count == 4)
        File.SetLastWriteTimeUtc(cached, System.DateTime.UtcNow.AddDays(-10.0))
        check(ThumbnailStore(null, scope, dir.FullName, http).Load(7, photo, true, ct).size == 7 && handler.count == 5)
        check(store.Load(7, "data:image/png;base64,YWJj", false, ct).size == 3)
        for (url in listOf("/api/shelf/7/local/cover", "file:///image", "https://user@host.invalid/a", "javascript:void(0)"))
            rejected("地址无效") { store.Load(7, url, true, ct) }
        check(handler.count == 5)
        handler.redirect = "http://art.invalid/downgrade"
        rejected("地址无效") { store.Load(8, photo, true, ct) }
        handler.length = 9L * 1024 * 1024
        rejected { store.Load(8, photo, false, ct) }
        println("PASS API Key thumbnails, anonymous redirects, max size, inline images, isolated memory and disk caches, expiry")
    } finally { http.Dispose(); client.Dispose(); dir.Delete(true) }
}
