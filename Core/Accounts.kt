package Legado

import System.Net.Http.HttpClient
import System.Text.Json.JsonException
import System.Threading.CancellationToken
import System.Uri
import System.UriPartial

class Challenge(val Origin: String, val Endpoint: String) {
    val Required get() = Endpoint.isNotEmpty()
}

class AccountLibrary(address: String, transport: HttpClient? = null) : ILibrary, IReviewSource, IAnnotatedLibrary {
    companion object {
        const val Expired = "账号登录已过期，请重新登录。"
        fun Site(address: String) = Uri(WebLibrary.Normalize(address).AbsoluteUri.removeSuffix("openapi/v1/"))

        fun IsSitePage(site: Uri, page: Uri?): Boolean =
            page != null && page.IsAbsoluteUri && page.UserInfo.isEmpty() &&
                page.Scheme.equals(site.Scheme, ignoreCase = true) && page.IdnHost.equals(site.IdnHost, ignoreCase = true) &&
                page.Port == site.Port && page.AbsolutePath.startsWith(site.AbsolutePath)
    }

    private val api = Uri(Site(address), "api/")
    private val client = Transport(api, transport)
    private var token: String? = null
    private var owner = 0L
    override val Marks: IMarkSource get() = WebMarks(client, fingerprint(api.AbsoluteUri + "\naccount\n" + owner), Ticket)
    private var current: Detail? = null
    val Origin get() = api.GetLeftPart(UriPartial.Authority)
    var Account = ""
        private set
    val Label get() = if (Account.isEmpty()) api.Authority else "$Account · ${api.Authority}"
    internal val Ticket get() = token ?: throw ReaderError("请重新登录。")

    suspend fun Configuration(ct: CancellationToken): Challenge {
        val config = client.send("auth/config", Wire.Default.PublicConfig, ct)
        if (config.HasUsers == false) throw ReaderError("服务器尚无账号，请先在网页版注册。")
        if (config.HasUsers == null && config.Captcha == null) throw JsonException()
        val captcha = config.Captcha ?: return Challenge(Origin, "")
        if (captcha.Provider != "cap") throw ReaderError("当前版本仅支持 Cap 人机验证。")
        val uri = absoluteHttp(captcha.Endpoint)
        if (uri == null || (api.Scheme == "https" && uri.Scheme != "https"))
            throw ReaderError("验证地址无效，或 HTTPS 服务配置了不安全的验证地址。")
        return Challenge(Origin, uri.AbsoluteUri.trimEnd('/') + "/")
    }

    private fun accountName(user: Profile?): String {
        if (user == null || user.Username.isBlank() || user.Id <= 0) throw JsonException()
        owner = user.Id
        return user.Username
    }

    private fun setTicket(value: String) {
        if (value.isBlank() || value.length > 16384 || !printable(value))
            throw ReaderError("服务未返回有效的登录凭据。")
        token = value
    }

    suspend fun Login(username: String, password: String, proof: String?, ct: CancellationToken) {
        if (username.isBlank() || password.isEmpty()) throw ReaderError("请输入用户名和密码。")
        val credentials = Credentials(username.trim(), password, proof?.takeIf { it.isNotEmpty() })
        val auth = client.send("auth/login", Wire.Default.AuthResult, ct, login = credentials)
        val name = accountName(auth.User)
        setTicket(auth.Token)
        Account = name
    }

    suspend fun Resume(savedTicket: String, ct: CancellationToken) {
        setTicket(savedTicket)
        Account = accountName(client.send("auth/me", Wire.Default.Me, ct, Ticket).User)
    }

    override suspend fun Shelf(ct: CancellationToken) =
        checkedShelf(client.send("shelf", Wire.Default.BookArray, ct, Ticket))

    override suspend fun Details(bookId: Long, ct: CancellationToken): Detail {
        val book = client.send("shelf/$bookId", Wire.Default.Book, ct, Ticket)
        if (book.Id != bookId || book.Name.isBlank()) throw JsonException()
        val chapters = client.send("shelf/$bookId/chapters", Wire.Default.ChapterArray, ct, Ticket)
        val detail = checkedDetail(bookId, Detail(book, chapters))
        ct.ThrowIfCancellationRequested()
        current = detail
        return detail
    }

    override suspend fun Read(bookId: Long, index: Int, ct: CancellationToken) = readChapter(bookId, index, false, ct)

    internal suspend fun readChapter(id: Long, index: Int, background: Boolean, ct: CancellationToken): Page {
        val detail = current?.takeIf { it.Book.Id == id } ?: Details(id, ct)
        val path = "shelf/$id/content/$index" + if (background) "?background=true" else ""
        val text = client.send(path, Wire.Default.ChapterContent, ct, Ticket)
        if (text.Index != index) throw JsonException()
        if (text.Video || text.Content.isBlank()) throw ReaderError("本章没有可读的文字内容。")
        val previous = detail.Chapters.lastOrNull { !it.IsVolume && it.Index < index }
        val next = detail.Chapters.firstOrNull { !it.IsVolume && it.Index > index }
        return Page(id, index, text.Title, text.Content, previous?.Index, next?.Index).withNote(text.AuthorSay)
    }

    override suspend fun Save(bookId: Long, progress: Progress, ct: CancellationToken) {
        val ok = client.send("shelf/$bookId/progress", Wire.Default.Acknowledgement, ct, Ticket, progress = progress.bounded())
        if (!ok.Ok) throw ReaderError("服务端未确认保存进度。")
    }

    override suspend fun Summary(id: Long, index: Int, ct: CancellationToken) =
        client.send("shelf/$id/review/$index/summary", Wire.Default.ReviewSummary, ct, Ticket)

    suspend fun ReviewImage(id: Long, part: ReviewPart, ct: CancellationToken): UByteArray {
        ct.ThrowIfCancellationRequested()
        val url = imageAddress(part.Url)
        if (id <= 0 || url.isEmpty()) throw ReaderError("评论图片地址无效。")
        if (url.startsWith("data:", true)) return inlineImage(url)
        return client.image(id, url, part.Inline, Ticket, ct)
    }

    suspend fun Cover(id: Long, raw: String, ct: CancellationToken): UByteArray {
        if (id <= 0) throw ReaderError("书籍编号无效。")
        // Server-imported books have a separate, authenticated route. Build
        // it from the book ID, never follow a source-supplied path with a JWT.
        val url = if (raw.substringBefore('?') == "/api/shelf/$id/local/cover") raw else imageAddress(raw)
        if (url.isEmpty()) throw ReaderError("封面地址无效。")
        if (url.startsWith("data:", true)) return inlineImage(url)
        return client.image(id, url, false, Ticket, ct, cover = true)
    }

    override suspend fun Comments(query: ReviewQuery, ct: CancellationToken) =
        checkedReviews(client.send(query.Path(), Wire.Default.ReviewPage, ct, Ticket))
}
