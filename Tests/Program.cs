using System.Net;
using System.Text;
using System.Text.Json;
using Legado;

static void Expect(bool ok, string message)
{
    if (!ok) throw new InvalidOperationException(message);
}

static async Task Reject<T>(Func<Task> operation) where T : Exception
{
    try { await operation(); }
    catch (T) { return; }
    throw new InvalidOperationException($"Expected {typeof(T).Name}");
}

var endpoint = "https://example.invalid/reader/openapi/v1/";
Expect(WebLibrary.Normalize("https://example.invalid/reader/").AbsoluteUri == endpoint, "proxy base path");
Expect(WebLibrary.Normalize(endpoint).AbsoluteUri == endpoint, "explicit OpenAPI path");
foreach (var bad in new[]{ "", "ftp://abc", "example.invalid", "http://x?api_key=hidden", "https://me@x", "http://x/#foo" })
    await Reject<ReaderError>(() => Task.FromResult(WebLibrary.Normalize(bad)));
await Reject<ReaderError>(() => Task.FromResult(new WebLibrary(endpoint, "lgd_a\r\nHeader: test")));

var wire = new Recorder();
var client = new WebLibrary(endpoint, "lgd_test", new HttpClient(wire));
var ct = CancellationToken.None;
wire.Reply = """[{"id":4294967391,"name":"山水记","author":"甲","durChapterIndex":1,"durChapterPos":4567,"totalChapterNum":4}]""";
var shelf = await client.Shelf(ct);
var book = shelf.Single();
Expect(book.Percent == 36 && book.Id == 4294967391, "chapter + position, 64-bit ID");
Expect(wire.Paths.Single() == endpoint + "shelf", "route");
wire.Reply = """
{"book":{"id":4294967391,"name":"山水记","durChapterIndex":1},
 "chapters":[{"index":0,"title":"一"},{"index":1,"title":"卷二","isVolume":true},{"index":2,"title":"二"}]}
""";
var detail = await client.Details(book.Id, ct);
Expect(detail.ResumeIndex() == 2, "resume on the first readable chapter");
detail.Book.DurChapterIndex = 999;
Expect(detail.ResumeIndex() == 2, "truncated table of contents");
await Reject<ReaderError>(() => Task.FromResult(new Detail(book, []).ResumeIndex()));
await Reject<ReaderError>(() => Task.FromResult(new Detail(book, [new Chapter(0, "卷一", true)]).ResumeIndex()));
wire.Reply = """
{"bookId":4294967391,"index":2,"title":"二","prevIndex":0,"content":"  <b>湖水</b>\r\n\n <img src=\"test\"> "}
""";
var page = await client.Read(book.Id, 2, ct);
Expect(wire.Paths.Last() == endpoint + "books/4294967391/content?index=2&saveProgress=false", "non-mutating reads");
Expect(page.Previous == 0 && page.Next == -1 && page.Paragraphs().SequenceEqual(["湖水","〔插图〕"]), "content");
await Reject<JsonException>(() => client.Read(book.Id, 3, ct));
wire.Reply = """{"ok":true}""";
await client.Save(book.Id, new Progress(2, 20000, "二"), ct);
using (var saved = JsonDocument.Parse(wire.Body))
{
    var json = saved.RootElement;
    Expect(wire.Paths.Last() == endpoint + "books/4294967391/progress" && wire.Method == HttpMethod.Put, "save route");
    Expect(json.GetProperty("index").GetInt32() == 2 && json.GetProperty("pos").GetInt32() == 10000 &&
        json.GetProperty("title").GetString() == "二", "progress payload");
}
Expect(wire.Clients.Count == 1, "stable X-Client-Id");
wire.Reply = "[]";
Expect((await client.Shelf(ct)).Length == 0, "empty shelf");
wire.Reply = "<html>wrong address</html>";
await Reject<JsonException>(() => client.Shelf(ct));
foreach (var code in new[]{ HttpStatusCode.Unauthorized, HttpStatusCode.BadGateway, HttpStatusCode.Redirect })
{
    wire.Status = code;
    await Reject<ReaderError>(() => client.Shelf(ct));
}
Console.WriteLine("PASS OpenAPI, headers, base paths, invalid responses, navigation and payloads");

await AccountChecks.Run();
await LoginChecks.Run();
var db = new WriteProbe();
var writer = new ProgressWriter(db);
var old = writer.Queue(1, new Progress(2, 2111, "二"), false);
var latest = writer.Queue(1, new Progress(2, 2333, "二"), false);
var flush = writer.Flush();
await db.Started.Task.WaitAsync(TimeSpan.FromSeconds(2));
var next = writer.Queue(1, new Progress(4, 0, "三"), true);
Expect(!next.IsCompleted, "serialize writes");
db.Allow.TrySetResult();
await Task.WhenAll(old, latest, flush, next).WaitAsync(TimeSpan.FromSeconds(3));
await writer.Flush();
Expect(db.ActiveMax == 1 && db.Writes.SequenceEqual([2333,0]), "coalesce scroll, no duplicate PUT on exit");
db.Fail = true;
Expect((await writer.Queue(1, new Progress(4, 200, "三"), true)).Length > 0, "show failed write");
db.Fail = false;
Expect(await writer.Queue(1, new Progress(4, 201, "三"), true) == "", "can retry");
Console.WriteLine("PASS debounce, ordered writes, flush, failure and retry");

sealed class Recorder : HttpMessageHandler
{
    internal HttpStatusCode Status = HttpStatusCode.OK;
    internal string Reply = "";
    internal List<string> Paths = [];
    internal HashSet<string> Clients = [];
    internal string Body = "";
    internal HttpMethod Method = HttpMethod.Get;
    protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage req, CancellationToken ct)
    {
        if (req.Headers.GetValues("X-API-Key").Single() != "lgd_test" ||
            req.RequestUri!.AbsoluteUri.Contains("lgd_")) throw new InvalidOperationException("key transport");
        Paths.Add(req.RequestUri.AbsoluteUri);
        Clients.Add(req.Headers.GetValues("X-Client-Id").Single());
        Method = req.Method;
        if (req.Content != null) Body = await req.Content.ReadAsStringAsync(ct);
        return new HttpResponseMessage(Status) { Content = new StringContent(Reply, Encoding.UTF8, "application/json") };
    }
}

sealed class WriteProbe : ILibrary
{
    internal TaskCompletionSource Started = new(TaskCreationOptions.RunContinuationsAsynchronously);
    internal TaskCompletionSource Allow = new(TaskCreationOptions.RunContinuationsAsynchronously);
    internal int ActiveMax;
    internal bool Fail;
    internal List<int> Writes = [];
    private int active;
    public Task<Book[]> Shelf(CancellationToken ct) => throw new NotSupportedException();
    public Task<Detail> Details(long id, CancellationToken ct) => throw new NotSupportedException();
    public Task<Page> Read(long id, int index, CancellationToken ct) => throw new NotSupportedException();
    public async Task Save(long id, Progress progress, CancellationToken ct)
    {
        if (Fail) throw new HttpRequestException();
        ActiveMax = Math.Max(ActiveMax, Interlocked.Increment(ref active));
        Started.TrySetResult();
        await Allow.Task.WaitAsync(ct);
        Writes.Add(progress.Pos);
        Interlocked.Decrement(ref active);
    }
}
