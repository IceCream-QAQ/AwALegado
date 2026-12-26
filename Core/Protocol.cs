using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.Json.Serialization.Metadata;

namespace Legado;

public sealed class Book
{
    public required long Id { get; init; }
    public required string Name { get; init; }
    public string Author { get; init => field = value ?? ""; } = "";
    public string OriginName { get; init => field = value ?? ""; } = "";
    public int TotalChapterNum { get; set; }
    public string? DurChapterTitle { get; set; }
    public int DurChapterIndex { get; set; }
    public int DurChapterPos { get; set; }
    public long DurChapterTime { get; set; }
    public bool HasReview { get; init; }
    public bool IsLocal { get; init; }
    public bool IsAudio { get; init; }
    public bool IsVideo { get; init; }
    public bool IsImage { get; init; }
    public string BookUrl { get; init => field = value ?? ""; } = "";

    [JsonIgnore] public bool IsText => !(IsAudio || IsVideo || IsImage || IsLocal && BookUrl.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase));
    [JsonIgnore] public bool Started => DurChapterIndex > 0 || DurChapterPos > 0 || !string.IsNullOrWhiteSpace(DurChapterTitle);
    [JsonIgnore] public int Percent => TotalChapterNum <= 0 ? 0 :
        (int)Math.Clamp((DurChapterIndex + DurChapterPos / 10000d) * 100 / TotalChapterNum, 0, 100);

    // DotKt's generic sortedWith calls a dynamic star-projection helper in 0.9.37.
    // Use a closed comparer so NativeAOT can see all generic instantiations.
    public static Book[] Order(Book[] books, bool name) => name
        ? books.OrderBy(b => b.Name, StringComparer.CurrentCultureIgnoreCase).ToArray()
        : books.OrderByDescending(b => b.DurChapterTime).ToArray();

    public void MoveTo(Progress value)
    {
        DurChapterTitle = value.Title;
        DurChapterIndex = value.Index;
        DurChapterPos = value.Pos;
        DurChapterTime = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
    }
}

public sealed record Chapter(int Index, string Title, bool IsVolume);
public sealed record Detail(Book Book, Chapter[] Chapters)
{
    public int ResumeIndex()
    {
        if (!Book.IsText) throw new ReaderError("暂时只支持文字书，请在网页中打开这本书。");
        var items = Chapters.Where(c => !c.IsVolume);
        return (items.FirstOrDefault(c => c.Index >= Book.DurChapterIndex) ?? items.LastOrDefault())?.Index
            ?? throw new ReaderError("这本书还没有可读章节，请先在网页更新目录。");
    }
}
public sealed record Page(long BookId, int Index, string Title, string Content, int? PrevIndex, int? NextIndex)
{
    [JsonIgnore] public string AuthorText { get; init; } = "";
    [JsonIgnore] public string AuthorName { get; init; } = "";
    public string[] Paragraphs() => Blocks().Select(p => p.Text).ToArray();
    public ParagraphBlock[] Blocks()
    {
        var result = new List<ParagraphBlock>();
        int number = 0;
        foreach (var raw in Content.ReplaceLineEndings("\n").Split('\n'))
        {
            var line = raw.Trim();
            if (line.Length == 0) continue;
            // Number nonempty source lines BEFORE filtering markup. A removed
            // line or an inline image must not move comments to the next paragraph.
            number++;
            if (line.Contains('<')) line = InlineMarkup.Tags().Replace(line,
                m => m.Value.StartsWith("<img", StringComparison.OrdinalIgnoreCase) ? "〔插图〕" : "");
            if (!string.IsNullOrWhiteSpace(line)) result.Add(new(number, line));
        }
        return result.ToArray();
    }
    [JsonIgnore] public int Previous => PrevIndex ?? -1;
    [JsonIgnore] public int Next => NextIndex ?? -1;
}
public sealed record ParagraphBlock(int Number, string Text);
public sealed record Progress(int Index, int Pos, string Title);
internal sealed record Acknowledgement(bool Ok);
internal sealed record Problem(string Error);
public sealed class ReaderError(string message) : Exception(message);

[JsonSourceGenerationOptions(PropertyNamingPolicy = JsonKnownNamingPolicy.CamelCase)]
[JsonSerializable(typeof(Book[])), JsonSerializable(typeof(Detail)), JsonSerializable(typeof(Page))]
[JsonSerializable(typeof(Progress)), JsonSerializable(typeof(Acknowledgement)), JsonSerializable(typeof(Problem))]
[JsonSerializable(typeof(PublicConfig)), JsonSerializable(typeof(Credentials)), JsonSerializable(typeof(AuthResult))]
[JsonSerializable(typeof(Me)), JsonSerializable(typeof(ChapterContent)), JsonSerializable(typeof(Chapter[]))]
[JsonSerializable(typeof(Book)), JsonSerializable(typeof(ReviewSummary)), JsonSerializable(typeof(ReviewPage))]
internal partial class Wire : JsonSerializerContext;

public interface ILibrary
{
    Task<Book[]> Shelf(CancellationToken ct);
    Task<Detail> Details(long bookId, CancellationToken ct);
    Task<Page> Read(long bookId, int index, CancellationToken ct);
    Task Save(long bookId, Progress progress, CancellationToken ct);
}

// kukume/legado-web OpenAPI v1. All requests stay on the configured server, even on 30x.
public sealed class WebLibrary : ILibrary
{
    internal static readonly HttpClient Shared = new(new HttpClientHandler {
        AllowAutoRedirect = false, UseCookies = false, AutomaticDecompression = DecompressionMethods.All
    }) { Timeout = TimeSpan.FromSeconds(45), MaxResponseContentBufferSize = 32 * 1024 * 1024 };
    private readonly HttpClient http;
    private readonly string key;
    private readonly string clientId = Guid.NewGuid().ToString("N");
    public Uri Endpoint { get; }
    public const string KeyRejected = "API Key 无效或已撤销，请在 Legado Web 的「我的」中重新创建。";

    public static Uri Normalize(string address)
    {
        if (address.Contains('\r') || address.Contains('\n') ||
            !Uri.TryCreate(address.Trim(), UriKind.Absolute, out var url) ||
            url.Scheme is not ("http" or "https") || string.IsNullOrEmpty(url.Host) ||
            url.UserInfo != "" || url.Query != "" || url.Fragment != "")
            throw new ReaderError("请填写以 http:// 或 https:// 开头的服务器地址，不要附加密钥或参数。");
        var root = url.AbsoluteUri.TrimEnd('/');
        if (!root.EndsWith("/openapi/v1", StringComparison.Ordinal)) root += "/openapi/v1";
        return new Uri(root + "/");
    }

    public WebLibrary(string address, string apiKey, HttpClient? transport = null)
    {
        Endpoint = Normalize(address);
        key = apiKey.Trim();
        if (!key.StartsWith("lgd_", StringComparison.Ordinal) || key.Length <= 4 ||
            key.Any(c => c < 33 || c > 126)) throw new ReaderError("请输入在 Legado Web 中创建的 API Key（以 lgd_ 开头）。");
        http = transport ?? Shared;
    }

    private async Task<T> Request<T>(string path, JsonTypeInfo<T> type, CancellationToken ct, Progress? body = null)
    {
        using var req = new HttpRequestMessage(body is null ? HttpMethod.Get : HttpMethod.Put, new Uri(Endpoint, path));
        req.Headers.Add("X-API-Key", key);
        req.Headers.Add("X-Client-Id", clientId);
        req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        req.Headers.AcceptLanguage.ParseAdd("zh-CN");
        if (body != null) req.Content = JsonContent.Create(body, Wire.Default.Progress);
        using var resp = await http.SendAsync(req, ct).ConfigureAwait(false);
        if (resp.StatusCode is HttpStatusCode.Unauthorized or HttpStatusCode.Forbidden)
            throw new ReaderError(KeyRejected);
        if (!resp.IsSuccessStatusCode)
        {
            if ((int)resp.StatusCode is >= 300 and < 400)
                throw new ReaderError("服务返回了重定向，请填写跳转后的服务器地址。");
            string? info = null;
            try { info = (await resp.Content.ReadFromJsonAsync(Wire.Default.Problem, ct))?.Error; }
            catch (JsonException) { }
            if (info is { Length: > 0 and < 100 } && !info.Contains(key)) throw new ReaderError(info);
            if (resp.StatusCode == HttpStatusCode.NotFound)
                throw new ReaderError("找不到书籍或接口，请确认服务地址和版本。");
            throw new ReaderError($"服务器请求失败（HTTP {(int)resp.StatusCode}）。");
        }
        return await resp.Content.ReadFromJsonAsync(type, ct).ConfigureAwait(false)
            ?? throw new JsonException();
    }

    public async Task<Book[]> Shelf(CancellationToken ct)
    {
        var shelf = await Request("shelf", Wire.Default.BookArray, ct);
        if (shelf.Any(b => b is null || b.Id <= 0 || string.IsNullOrEmpty(b.Name))) throw new JsonException();
        return shelf;
    }

    public async Task<Detail> Details(long bookId, CancellationToken ct)
    {
        var result = await Request($"books/{bookId}", Wire.Default.Detail, ct);
        if (result.Book?.Id != bookId || string.IsNullOrEmpty(result.Book.Name) ||
            result.Chapters == null ||
            result.Chapters.Any(c => c?.Title == null || c.Index < 0)) throw new JsonException();
        return result;
    }

    public async Task<Page> Read(long bookId, int index, CancellationToken ct)
    {
        var page = await Request($"books/{bookId}/content?index={index}&saveProgress=false", Wire.Default.Page, ct);
        if (page.BookId != bookId || page.Index != index || page.Title == null) throw new JsonException();
        if (string.IsNullOrWhiteSpace(page.Content)) throw new ReaderError("本章暂无正文，请在网页中检查书源或刷新章节。");
        return page;
    }

    public async Task Save(long bookId, Progress progress, CancellationToken ct)
    {
        var result = await Request($"books/{bookId}/progress", Wire.Default.Acknowledgement, ct,
            progress with { Pos = Math.Clamp(progress.Pos, 0, 10000) });
        if (!result.Ok) throw new ReaderError("服务端未确认保存进度。");
    }
}

internal static partial class InlineMarkup
{
    [System.Text.RegularExpressions.GeneratedRegex(@"</?[a-zA-Z][^>]*>", System.Text.RegularExpressions.RegexOptions.CultureInvariant, 1000)]
    internal static partial System.Text.RegularExpressions.Regex Tags();
}
