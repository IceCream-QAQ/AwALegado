package tests

import Legado.*
import System.Exception
import System.Net.Http.*
import System.Net.HttpStatusCode
import System.Text.Encoding
import System.Text.Json.*
import System.Threading.CancellationToken
import System.Threading.Tasks.*

internal val ct = CancellationToken.None
internal const val endpoint = "https://example.invalid/reader/openapi/v1/"
internal const val accountSite = "https://server.invalid:8999/legado/"

internal class Server(private val openApi: Boolean = false) : HttpMessageHandler() {
    private class Step(val path: String, val json: String, val status: HttpStatusCode)
    private val steps = mutableListOf<Step>()
    private val clients = mutableSetOf<String>()
    var body = ""
        private set
    var status = HttpStatusCode.OK
    var reply = ""
    val paths = mutableListOf<String>()
    var method = HttpMethod.Get
    val done get() = steps.isEmpty()
    fun next(path: String, json: String, status: HttpStatusCode = HttpStatusCode.OK) {
        steps.add(Step(path, json, status))
    }

    private fun header(request: HttpRequestMessage, name: String): String =
        System.Linq.Enumerable.Single<String>(request.Headers.GetValues(name))

    override fun SendAsync(request: HttpRequestMessage, cancellationToken: CancellationToken): Task1<HttpResponseMessage> =
        backgroundTask {
            val uri = request.RequestUri!!.AbsoluteUri
            method = request.Method
            paths.add(uri)
            clients.add(header(request, "X-Client-Id"))
            check(clients.size == 1)
            if (openApi) {
                check(header(request, "X-API-Key") == "lgd_test" && "lgd_" !in uri)
                check(request.Headers.Authorization == null)
            } else {
                val step = steps.removeAt(0)
                check(uri == accountSite + "api/" + step.path) { "Wrong route for ${step.path}" }
                check(!request.Headers.Contains("X-API-Key"))
                val anonymous = step.path == "auth/login" || step.path == "auth/config"
                val expected = if (anonymous) null else "Bearer sample-session"
                check(request.Headers.Authorization?.ToString() == expected)
                check(method == when {
                    step.path == "auth/login" -> HttpMethod.Post
                    step.path.endsWith("/progress") -> HttpMethod.Put
                    else -> HttpMethod.Get
                })
                status = step.status
                reply = step.json
            }
            val content = request.Content
            body = if (content == null) "" else content.ReadAsStringAsync(cancellationToken).await()
            HttpResponseMessage(status).apply { Content = StringContent(reply, Encoding.UTF8, "application/json") }
        }
}

internal suspend fun rejected(reason: String = "", operation: suspend () -> Unit) {
    try { operation() }
    catch (err: ReaderError) {
        check(err.Message.contains(reason) && !err.Message.contains("test-password"))
        return
    }
    error("Expected reader error $reason")
}

internal suspend fun invalidJson(operation: suspend () -> Unit) {
    try { operation() } catch (_: JsonException) { return }
    error("Expected a JSON error")
}

internal fun inspect(json: String, checkBody: (JsonElement) -> Unit) {
    val doc = JsonDocument.Parse(json)
    try { checkBody(doc.RootElement) } finally { doc.Dispose() }
}

private suspend fun openApi() {
    check(WebLibrary.Normalize("https://example.invalid/reader/").AbsoluteUri == endpoint)
    check(WebLibrary.Normalize(endpoint).AbsoluteUri == endpoint)
    for (bad in listOf("", "ftp://abc", "example.invalid", "http://x?api_key=hidden", "https://me@x", "http://x/#foo"))
        rejected { WebLibrary.Normalize(bad) }
    rejected { WebLibrary(endpoint, "lgd_a\r\nHeader: test") }

    val wire = Server(true)
    val transport = HttpClient(wire)
    val client = WebLibrary(endpoint, "lgd_test", transport)
    wire.reply = """[{"id":4294967391,"name":"山水记","author":"甲","coverUrl":"https://img.invalid/a","customCoverUrl":"https://img.invalid/b","durChapterIndex":1,"durChapterPos":4567,"totalChapterNum":4}]"""
    val book = client.Shelf(ct).single()
    check(book.CoverUrl == "https://img.invalid/a" && book.CustomCoverUrl == "https://img.invalid/b")
    check(book.Percent == 36 && book.Id == 4294967391L)
    check(wire.paths.single() == endpoint + "shelf")
    wire.reply = """{"book":{"id":4294967391,"name":"山水记","durChapterIndex":1},
        "chapters":[{"index":0,"title":"一"},{"index":1,"title":"卷二","isVolume":true},{"index":2,"title":"二"}]}"""
    val detail = client.Details(book.Id, ct)
    check(detail.ResumeIndex() == 2)
    detail.Book.DurChapterIndex = 999
    check(detail.ResumeIndex() == 2)
    rejected { Detail(book, emptyArray()).ResumeIndex() }
    rejected { Detail(book, arrayOf(Chapter(0, "卷一", true))).ResumeIndex() }
    wire.reply = """{"bookId":4294967391,"index":2,"title":"二","prevIndex":0,"content":"  <b>湖水</b>\r\n\n <img src='test'> "}"""
    val page = client.Read(book.Id, 2, ct)
    check(wire.paths.last() == endpoint + "books/4294967391/content?index=2&saveProgress=false")
    check(page.Previous == 0 && page.Next == -1 && page.Blocks().map { it.Text } == listOf("湖水","〔插图〕"))
    invalidJson { client.Read(book.Id, 3, ct) }
    wire.reply = """{"ok":true}"""
    client.Save(book.Id, Progress(2, 20000, "二"), ct)
    check(wire.paths.last() == endpoint + "books/4294967391/progress" && wire.method == HttpMethod.Put)
    inspect(wire.body) {
        check(it.GetProperty("index").GetInt32() == 2 && it.GetProperty("pos").GetInt32() == 10000)
        check(it.GetProperty("title").GetString() == "二")
    }
    wire.reply = "[]"
    check(client.Shelf(ct).isEmpty())
    wire.reply = """[{"id":1,"name":"书","author":null,"originName":null,"bookUrl":null}]"""
    val sparse = client.Shelf(ct).single()
    check(sparse.IsText && sparse.Author.isNullOrEmpty() && sparse.OriginName.isNullOrEmpty())
    for (bad in listOf("[null]", "[{}]", "<html>wrong address</html>")) {
        wire.reply = bad
        invalidJson { client.Shelf(ct) }
    }
    for (code in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.BadGateway, HttpStatusCode.Redirect)) {
        wire.status = code
        rejected { client.Shelf(ct) }
    }
    transport.Dispose()
    println("PASS OpenAPI, headers, base paths, invalid responses, navigation and payloads")
}

fun main() {
    backgroundTask {
        openApi()
        thumbnails()
        voices()
        accounts()
        logins()
        writes()
        notebooks()
        updates()
        "done"
    }.GetAwaiter().GetResult()
}
