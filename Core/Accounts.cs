using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.Json.Serialization.Metadata;

namespace Legado;

internal sealed record PublicConfig(bool? HasUsers, CaptchaConfig? Captcha);
internal sealed record CaptchaConfig(string Provider, string Endpoint);
internal sealed record Credentials(string Username, string Password, string? CaptchaToken);
internal sealed record AuthResult(string Token, Profile User);
internal sealed record Me(Profile User);
internal sealed record Profile(long Id, string Username);
internal sealed record ChapterContent(int Index, string Title, string Content, bool Video, AuthorNote? AuthorSay);
internal sealed record AuthorNote(string? Name, string? Text);
public sealed record Challenge(string Origin, string Endpoint)
{
    public bool Required => Endpoint.Length > 0;
}


// JWT and API keys belong to different namespaces. Never attach the login
// credentials or Bearer header to the captcha endpoint, redirects or book URLs.
public sealed class AccountLibrary : ILibrary, IReviewSource
{
    private readonly HttpClient http;
    private readonly string clientId = Guid.NewGuid().ToString("N");
    private readonly Uri api;
    private string? token;
    private Detail? current;
    public string Origin => api.GetLeftPart(UriPartial.Authority);
    public string Account { get; private set; } = "";
    public string Label => Account.Length > 0 ? $"{Account} · {api.Authority}" : api.Authority;
    internal string Ticket => token ?? throw new ReaderError("请重新登录。");
    public const string Expired = "账号登录已过期，请重新登录。";

    public static Uri Site(string address) =>
        new(WebLibrary.Normalize(address).AbsoluteUri[..^"openapi/v1/".Length]);

    public static bool IsSitePage(Uri site, Uri? page) =>
        page is { IsAbsoluteUri: true } && page.UserInfo.Length == 0 &&
        string.Equals(page.Scheme, site.Scheme, StringComparison.OrdinalIgnoreCase) &&
        string.Equals(page.IdnHost, site.IdnHost, StringComparison.OrdinalIgnoreCase) &&
        page.Port == site.Port && page.AbsolutePath.StartsWith(site.AbsolutePath, StringComparison.Ordinal);

    public AccountLibrary(string address, HttpClient? transport = null)
    {
        api = new Uri(Site(address), "api/");
        http = transport ?? WebLibrary.Shared;
    }

    public async Task<Challenge> Configuration(CancellationToken ct)
    {
        var config = await Send("auth/config", Wire.Default.PublicConfig, ct, anonymous: true);
        if (config.HasUsers == false) throw new ReaderError("服务器尚无账号，请先在网页版注册。");
        if (config.HasUsers == null && config.Captcha == null) throw new JsonException();
        if (config.Captcha is not { } captcha) return new(Origin, "");
        if (captcha.Provider != "cap") throw new ReaderError("当前版本仅支持 Cap 人机验证。");
        if (!Uri.TryCreate(captcha.Endpoint, UriKind.Absolute, out var uri) ||
            uri.Scheme is not ("http" or "https") || uri.UserInfo.Length != 0 ||
            uri.Query.Length != 0 || uri.Fragment.Length != 0 ||
            api.Scheme == "https" && uri.Scheme != "https")
            throw new ReaderError("验证地址无效，或 HTTPS 服务配置了不安全的验证地址。");
        return new(Origin, uri.AbsoluteUri.TrimEnd('/') + "/");
    }

    public async Task Login(string username, string password, string? proof, CancellationToken ct)
    {
        if (string.IsNullOrWhiteSpace(username) || password.Length == 0)
            throw new ReaderError("请输入用户名和密码。");
        var body = new Credentials(username.Trim(), password, string.IsNullOrEmpty(proof) ? null : proof);
        var auth = await Send("auth/login", Wire.Default.AuthResult, ct,
            JsonContent.Create(body, Wire.Default.Credentials), anonymous: true);
        if (string.IsNullOrWhiteSpace(auth.User?.Username) || auth.User.Id <= 0) throw new JsonException();
        SetTicket(auth.Token);
        Account = auth.User.Username;
    }

    private void SetTicket(string value)
    {
        if (string.IsNullOrWhiteSpace(value) || value.Length > 16384 || value.Any(c => c < 33 || c > 126))
            throw new ReaderError("服务未返回有效的登录凭据。");
        token = value;
    }

    public async Task Resume(string savedTicket, CancellationToken ct)
    {
        SetTicket(savedTicket);
        var profile = await Send("auth/me", Wire.Default.Me, ct);
        if (string.IsNullOrWhiteSpace(profile.User?.Username) || profile.User.Id <= 0) throw new JsonException();
        Account = profile.User.Username;
    }

    private async Task<T> Send<T>(string path, JsonTypeInfo<T> type, CancellationToken ct,
        HttpContent? body = null, bool anonymous = false, bool put = false)
    {
        using var limit = CancellationTokenSource.CreateLinkedTokenSource(ct);
        limit.CancelAfter(TimeSpan.FromMinutes(3));
        for (var attempt = 0; ; attempt++)
        {
            var method = attempt != 0 || body == null ? HttpMethod.Get : put ? HttpMethod.Put : HttpMethod.Post;
            var endpoint = new Uri(api, path);
            if (!api.IsBaseOf(endpoint)) throw new ReaderError("服务地址无效。");
            using var request = new HttpRequestMessage(method, endpoint);
            if (attempt == 0) request.Content = body;
            if (!anonymous) request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", Ticket);
            request.Headers.Add("X-Client-Id", clientId);
            request.Headers.AcceptLanguage.ParseAdd("zh-CN");
            request.Headers.Accept.ParseAdd("application/json");
            using var response = await http.SendAsync(request, limit.Token).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                if (response.StatusCode == HttpStatusCode.Unauthorized && !anonymous) throw new ReaderError(Expired);
                if (response.StatusCode == HttpStatusCode.TooManyRequests)
                    throw new ReaderError("操作过于频繁，请稍后重试。");
                if ((int)response.StatusCode is >= 300 and < 400)
                    throw new ReaderError("服务返回重定向，请填写最终的服务地址。");
                var message = await ErrorText(response, limit.Token);
                if (anonymous && body != null)
                {
                    // Never copy server text that might echo private fields into the UI.
                    if (message.Contains("人机验证服务暂时不可用"))
                        throw new ReaderError("服务器暂时无法联系 Cap 验票服务，请稍后重试。");
                    if (message.Contains("人机验证") || message.Contains("captcha", StringComparison.OrdinalIgnoreCase))
                        throw new ReaderError("服务端验票失败或票据已过期，请重新验证。");
                    if (response.StatusCode is HttpStatusCode.BadRequest or HttpStatusCode.Unauthorized)
                        throw new ReaderError("无法登录，请检查用户名和密码后重试。");
                }
                if (!anonymous && message.Length is > 0 and < 100 && !message.Contains(Ticket))
                    throw new ReaderError(message);
                throw new ReaderError($"Legado Web 请求失败（HTTP {(int)response.StatusCode}）。");
            }
            if (response.StatusCode == HttpStatusCode.Accepted)
            {
                if (anonymous || attempt >= 12) throw new ReaderError("服务器任务未完成，请稍后重试。");
                using var data = JsonDocument.Parse(await response.Content.ReadAsByteArrayAsync(limit.Token));
                if (!data.RootElement.TryGetProperty("pending", out var id) || id.GetString() is not { Length: > 0 and <= 256 } key ||
                    !key.All(c => char.IsAsciiLetterOrDigit(c) || c is '-' or '_')) throw new JsonException();
                path = "jobs/" + key;
                await Task.Delay(120, limit.Token);
                continue;
            }
            return await response.Content.ReadFromJsonAsync(type, limit.Token).ConfigureAwait(false) ?? throw new JsonException();
        }
    }

    private static async Task<string> ErrorText(HttpResponseMessage response, CancellationToken ct)
    {
        try { return (await response.Content.ReadFromJsonAsync(Wire.Default.Problem, ct))?.Error ?? ""; }
        catch (JsonException) { return ""; }
    }

    public async Task<Book[]> Shelf(CancellationToken ct)
    {
        var items = await Send("shelf", Wire.Default.BookArray, ct);
        if (items.Any(b => b == null || b.Id <= 0 || string.IsNullOrWhiteSpace(b.Name))) throw new JsonException();
        return items;
    }

    public async Task<Detail> Details(long id, CancellationToken ct)
    {
        var book = await Send($"shelf/{id}", Wire.Default.Book, ct);
        if (book.Id != id || string.IsNullOrWhiteSpace(book.Name)) throw new JsonException();
        var chapters = await Send($"shelf/{id}/chapters", Wire.Default.ChapterArray, ct);
        if (chapters.Any(c => c?.Title == null || c.Index < 0)) throw new JsonException();
        var detail = new Detail(book, chapters);
        ct.ThrowIfCancellationRequested();
        current = detail;
        return detail;
    }

    public Task<Page> Read(long id, int index, CancellationToken ct) =>
        ReadChapter(id, index, false, ct);

    internal async Task<Page> ReadChapter(long id, int index, bool background, CancellationToken ct)
    {
        var detail = current;
        if (detail?.Book.Id != id) detail = await Details(id, ct);
        var path = $"shelf/{id}/content/{index}" + (background ? "?background=true" : "");
        var text = await Send(path, Wire.Default.ChapterContent, ct);
        if (text.Index != index || text.Title == null) throw new JsonException();
        if (text.Video || string.IsNullOrWhiteSpace(text.Content)) throw new ReaderError("本章没有可读的文字内容。");
        var chapters = detail.Chapters;
        return new Page(id, index, text.Title, text.Content,
            chapters.LastOrDefault(c => c.Index < index && !c.IsVolume)?.Index,
            chapters.FirstOrDefault(c => c.Index > index && !c.IsVolume)?.Index) {
            AuthorText = text.AuthorSay?.Text ?? "", AuthorName = text.AuthorSay?.Name ?? ""
        };
    }

    public async Task Save(long id, Progress progress, CancellationToken ct)
    {
        var body = JsonContent.Create(progress with { Pos = Math.Clamp(progress.Pos, 0, 10000) }, Wire.Default.Progress);
        var ok = await Send($"shelf/{id}/progress", Wire.Default.Acknowledgement, ct, body, put: true);
        if (!ok.Ok) throw new ReaderError("服务端未确认保存进度。");
    }

    public async Task<ReviewSummary> Summary(long id, int index, CancellationToken ct)
    {
        var data = await Send($"shelf/{id}/review/{index}/summary", Wire.Default.ReviewSummary, ct);
        if (data.Counts == null || data.Keys == null) throw new JsonException();
        return data;
    }

    public async Task<ReviewPage> Comments(ReviewQuery query, CancellationToken ct)
    {
        var data = await Send(query.Path(), Wire.Default.ReviewPage, ct);
        if (data.Items == null || data.Items.Any(x => x == null)) throw new JsonException();
        return data;
    }
}
