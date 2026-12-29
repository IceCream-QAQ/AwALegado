package Legado

import System.Guid
import System.TimeSpan
import System.Uri
import System.UriKind
import System.Net.DecompressionMethods
import System.Net.Http.*
import System.Net.Http.Headers.AuthenticationHeaderValue
import System.Net.Http.Json.JsonContent
import System.Text.Json.*
import System.Text.Json.Serialization.Metadata.JsonTypeInfo1
import System.Threading.CancellationToken
import System.Threading.CancellationTokenSource
import System.Threading.Tasks.*
import kotlin.clr.byref

interface ILibrary {
    suspend fun Shelf(ct: CancellationToken): Array<Book>
    suspend fun Details(bookId: Long, ct: CancellationToken): Detail
    suspend fun Read(bookId: Long, index: Int, ct: CancellationToken): Page
    suspend fun Save(bookId: Long, progress: Progress, ct: CancellationToken)
}

internal fun absoluteHttp(address: String?): Uri? {
    var uri: Uri? = null
    if (address.isNullOrBlank() || '\r' in address || '\n' in address ||
        !Uri.TryCreate(address.trim(), UriKind.Absolute, byref(uri))) return null
    val url = uri ?: return null
    if ((url.Scheme != "http" && url.Scheme != "https") || url.Host.isEmpty() ||
        url.UserInfo.isNotEmpty() || url.Query.isNotEmpty() || url.Fragment.isNotEmpty()) return null
    return url
}

internal fun printable(value: String) = value.all { it.code in 33..126 }

private val sharedClient = HttpClient(HttpClientHandler().apply {
    AllowAutoRedirect = false
    UseCookies = false
    AutomaticDecompression = DecompressionMethods.All
}).apply {
    Timeout = TimeSpan.FromSeconds(45.0)
    MaxResponseContentBufferSize = 32L * 1024 * 1024
}

// A request is bound to a single base path. Polling inherits auth and timeout,
// never the original body. Anonymous requests cannot turn into a job.
internal class Transport(private val root: Uri, transport: HttpClient?, private val key: String? = null) {
    private val http = transport ?: sharedClient
    private val clientId = Guid.NewGuid().ToString("N")

    // Only the connected Legado Web server receives credentials. The server
    // applies the book source's headers/cookies when fetching the original.
    suspend fun image(bookId: Long, url: String, inline: Boolean, ticket: String, ct: CancellationToken,
                      cover: Boolean = false): UByteArray {
        val local = "/api/shelf/$bookId/local/cover"
        val route = if (cover && url.substringBefore('?') == local)
            "shelf/$bookId/local/cover"
        else "proxy/image?url=" + Uri.EscapeDataString(url) + "&bookId=$bookId" +
            when { cover -> "&cover=true"; inline -> "&avatar=true"; else -> "" }
        val limit = CancellationTokenSource.CreateLinkedTokenSource(ct)
        try {
            limit.CancelAfter(TimeSpan.FromSeconds(25.0))
            val token = limit.Token
            val request = HttpRequestMessage(HttpMethod.Get, Uri(root, route))
            try {
                request.Headers.Authorization = AuthenticationHeaderValue("Bearer", ticket)
                request.Headers.Add("X-Client-Id", clientId)
                request.Headers.Accept.ParseAdd("image/*")
                val response = http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, token).await()
                try {
                    if (!response.IsSuccessStatusCode) throw ReaderError("评论图片加载失败。")
                    response.Content.LoadIntoBufferAsync(maxImageBytes.toLong(), token).await()
                    return response.Content.ReadAsByteArrayAsync(token).await()
                } finally { response.Dispose() }
            } finally { request.Dispose() }
        } finally { limit.Dispose() }
    }

    suspend fun <T : Any> send(path: String, type: JsonTypeInfo1<T>, ct: CancellationToken,
                              ticket: String? = null, login: Credentials? = null, progress: Progress? = null,
                              body: HttpContent? = null, update: Boolean = false): T {
        val limit = CancellationTokenSource.CreateLinkedTokenSource(ct)
        try {
            limit.CancelAfter(TimeSpan.FromMinutes(3.0))
            val token = limit.Token
            var route = path
            var attempt = 0
            while (true) {
                val endpoint = Uri(root, route)
                if (!root.IsBaseOf(endpoint)) throw ReaderError("服务地址无效。")
                val method = when {
                    attempt > 0 -> HttpMethod.Get
                    progress != null || update -> HttpMethod.Put
                    login != null || body != null -> HttpMethod.Post
                    else -> HttpMethod.Get
                }
                val req = HttpRequestMessage(method, endpoint)
                try {
                    if (attempt == 0) {
                        if (body != null) req.Content = body
                        if (login != null) req.Content = JsonContent.Create(login, Wire.Default.Credentials)
                        if (progress != null) req.Content = JsonContent.Create(progress, Wire.Default.Progress)
                    }
                    if (key != null) req.Headers.Add("X-API-Key", key)
                    else if (ticket != null) req.Headers.Authorization = AuthenticationHeaderValue("Bearer", ticket)
                    req.Headers.Add("X-Client-Id", clientId)
                    req.Headers.AcceptLanguage.ParseAdd("zh-CN")
                    req.Headers.Accept.ParseAdd("application/json")
                    val resp = http.SendAsync(req, token).await()
                    try {
                        val status = System.Convert.ToInt32(resp.StatusCode)
                        val text = resp.Content.ReadAsStringAsync(token).await()
                        if (!resp.IsSuccessStatusCode) throw failure(status, text, ticket, login != null).also { it.Status = status }
                        if (status != 202 || key != null) return decode(text, type)
                        if (ticket == null || attempt >= 12) throw ReaderError("服务器任务未完成，请稍后重试。")
                        val job = decode(text, Wire.Default.PendingJob).Pending
                        if (job.isNullOrEmpty() || job.length > 256 ||
                            !job.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' })
                            throw JsonException()
                        route = "jobs/$job"
                    } finally { resp.Dispose() }
                } finally { req.Dispose() }
                attempt++
                Task.Delay(120, token).await()
            }
        } finally { limit.Dispose() }
    }

    private fun <T : Any> decode(text: String, type: JsonTypeInfo1<T>): T {
        try {
            return JsonSerializer.Deserialize<T>(text, type) ?: throw JsonException()
        } catch (_: System.NullReferenceException) {
            // Missing non-null constructor arguments on JSON input.
            throw JsonException()
        }
    }

    private fun failure(status: Int, text: String, ticket: String?, login: Boolean): ReaderError {
        if (key != null && (status == 401 || status == 403)) return ReaderError(WebLibrary.KeyRejected)
        if (ticket != null && status == 401) return ReaderError(AccountLibrary.Expired)
        if (key == null && status == 429) return ReaderError("操作过于频繁，请稍后重试。")
        if (status in 300..399) return ReaderError(if (key == null) "服务返回重定向，请填写最终的服务地址。"
            else "服务返回了重定向，请填写跳转后的服务器地址。")
        val message = try { decode(text, Wire.Default.Problem).Error.orEmpty() } catch (_: JsonException) { "" }
        // Anonymous failures can echo passwords and proofs. Emit fixed messages only.
        if (login) {
            if ("人机验证服务暂时不可用" in message) return ReaderError("服务器暂时无法联系 Cap 验票服务，请稍后重试。")
            if ("人机验证" in message || message.contains("captcha", ignoreCase = true))
                return ReaderError("服务端验票失败或票据已过期，请重新验证。")
            if (status == 400 || status == 401) return ReaderError("无法登录，请检查用户名和密码后重试。")
        }
        val secret = key ?: ticket
        if (secret != null && message.length in 1..99 && !message.contains(secret)) return ReaderError(message)
        if (key != null && status == 404) return ReaderError("找不到书籍或接口，请确认服务地址和版本。")
        return ReaderError(if (key != null) "服务器请求失败（HTTP $status）。" else "Legado Web 请求失败（HTTP $status）。")
    }
}

internal fun checkedShelf(books: Array<Book>): Array<Book> {
    // JSON arrays may contain null elements despite Kotlin's declared element type.
    val raw: Array<out Book?> = books
    for (book in raw) if (book == null || book.Id <= 0 || book.Name.isBlank()) throw JsonException()
    return books
}

internal fun checkedDetail(id: Long, detail: Detail): Detail {
    if (detail.Book.Id != id || detail.Book.Name.isBlank()) throw JsonException()
    val chapters: Array<out Chapter?> = detail.Chapters
    for (chapter in chapters) if (chapter == null || chapter.Index < 0) throw JsonException()
    return detail
}

internal fun Progress.bounded() = Progress(Index, Pos.coerceIn(0, 10000), Title)

class WebLibrary(address: String, apiKey: String, transport: HttpClient? = null) : ILibrary, IAnnotatedLibrary, IReviewSource {
    companion object {
        const val KeyRejected = "API Key 无效或已撤销，请在 Legado Web 的「我的」中重新创建。"
        fun Normalize(address: String): Uri {
            val url = absoluteHttp(address) ?: throw ReaderError("请填写以 http:// 或 https:// 开头的服务器地址，不要附加密钥或参数。")
            val root = url.AbsoluteUri.trimEnd('/')
            return Uri(if (root.endsWith("/openapi/v1")) "$root/" else "$root/openapi/v1/")
        }
    }

    val Endpoint = Normalize(address)
    private val client: Transport
    override val Marks: IMarkSource

    init {
        val key = apiKey.trim()
        if (!key.startsWith("lgd_") || key.length <= 4 || !printable(key))
            throw ReaderError("请输入在 Legado Web 中创建的 API Key（以 lgd_ 开头）。")
        client = Transport(Endpoint, transport, key)
        // OpenAPI has no /me. Never assume two different keys belong to the same reader.
        Marks = WebMarks(client, fingerprint(Endpoint.AbsoluteUri + "\nkey\n" + key), null)
    }

    override suspend fun Shelf(ct: CancellationToken) = checkedShelf(client.send("shelf", Wire.Default.BookArray, ct))

    override suspend fun Summary(id: Long, index: Int, ct: CancellationToken) =
        client.send("books/$id/review/$index/summary", Wire.Default.ReviewSummary, ct)

    override suspend fun Comments(query: ReviewQuery, ct: CancellationToken) =
        checkedReviews(client.send(query.Path(openApi = true), Wire.Default.ReviewPage, ct))

    override suspend fun Details(bookId: Long, ct: CancellationToken) =
        checkedDetail(bookId, client.send("books/$bookId", Wire.Default.Detail, ct))

    override suspend fun Read(bookId: Long, index: Int, ct: CancellationToken): Page {
        val page = client.send("books/$bookId/content?index=$index&saveProgress=false", Wire.Default.Page, ct)
        if (page.BookId != bookId || page.Index != index) throw JsonException()
        if (page.Content.isBlank()) throw ReaderError("本章暂无正文，请在网页中检查书源或刷新章节。")
        return page
    }

    override suspend fun Save(bookId: Long, progress: Progress, ct: CancellationToken) {
        val ok = client.send("books/$bookId/progress", Wire.Default.Acknowledgement, ct, progress = progress.bounded())
        if (!ok.Ok) throw ReaderError("服务端未确认保存进度。")
    }
}
