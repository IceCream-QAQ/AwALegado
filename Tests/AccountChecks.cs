using System.Net;
using System.Text;
using System.Text.Json;
using Legado;

internal static class AccountChecks
{
    private static void Check(bool pass, string message)
    {
        if (!pass) throw new InvalidOperationException(message);
    }

    private sealed class Server : HttpMessageHandler
    {
        private readonly Queue<(string Path, string Body, HttpStatusCode Status)> steps = new();
        internal string LastBody = "";
        internal bool Done => steps.Count == 0;
        internal void Next(string path, string body, HttpStatusCode status = HttpStatusCode.OK) =>
            steps.Enqueue((path, body, status));

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            var step = steps.Dequeue();
            Check(request.RequestUri!.AbsoluteUri == "https://server.invalid:8999/legado/api/" + step.Path,
                $"Wrong route for {step.Path}");
            Check(!request.Headers.Contains("X-API-Key"), "Never attach an OpenAPI key to a web request");
            bool anonymous = step.Path is "auth/login" or "auth/config";
            Check(request.Headers.Authorization?.ToString() == (anonymous ? null : "Bearer sample-session"), "Authorization scope");
            Check(request.Method == (step.Path == "auth/login" ? HttpMethod.Post :
                step.Path.EndsWith("/progress") ? HttpMethod.Put : HttpMethod.Get), "HTTP verb");
            LastBody = request.Content == null ? "" : await request.Content.ReadAsStringAsync(ct);
            return new HttpResponseMessage(step.Status) { Content = new StringContent(step.Body, Encoding.UTF8, "application/json") };
        }
    }

    private static async Task Failure(Func<Task> work, string message)
    {
        try { await work(); }
        catch (ReaderError err)
        {
            Check(err.Message.Contains(message) && !err.Message.Contains("test-password"), "Safe login failure");
            return;
        }
        throw new Exception("Expected error: " + message);
    }

    public static async Task Run()
    {
        var server = new Server();
        using var client = new HttpClient(server);
        const string address = "https://server.invalid:8999/legado/openapi/v1/";
        var baseSite = AccountLibrary.Site(address);
        Check(baseSite.AbsoluteUri == "https://server.invalid:8999/legado/", "Web login path");
        Check(AccountLibrary.IsSitePage(baseSite, new Uri(baseSite, "login")), "Allow own login");
        foreach (string foreign in new[] { "https://server.invalid/legado/login",
            "https://server.invalid:8999/legado-other/", "http://server.invalid:8999/legado/",
            "https://server.invalid.test:8999/legado/", "https://someone@server.invalid:8999/legado/" })
            Check(!AccountLibrary.IsSitePage(baseSite, new Uri(foreign)), "Reject foreign navigation");
        Check(CapErrors.Explain("instr_timeout", true).Contains("浏览器检查超时"), "Cap timeout");
        Check(!CapErrors.Explain("untrusted-content", false).Contains("untrusted-content"), "No raw errors");
        var api = new AccountLibrary(address, client);
        var ct = CancellationToken.None;
        server.Next("auth/config", """{"hasUsers":true,"captcha":null}""");
        Check(!(await api.Configuration(ct)).Required, "Optional captcha");
        server.Next("auth/config", """{"hasUsers":true,"captcha":{"provider":"other","endpoint":"https://x.test/"}}""");
        await Failure(() => api.Configuration(ct), "仅支持");
        server.Next("auth/config", """{"hasUsers":true,"captcha":{"provider":"cap","endpoint":"javascript:bad"}}""");
        await Failure(() => api.Configuration(ct), "地址无效");
        server.Next("auth/config", """{"hasUsers":true,"captcha":{"provider":"cap","endpoint":"https://captcha.invalid/site/"}}""");
        var challenge = await api.Configuration(ct);
        Check(challenge.Required && challenge.Origin == "https://server.invalid:8999" &&
              challenge.Endpoint == "https://captcha.invalid/site/", "Cap origin and endpoint");
        server.Next("auth/login", """{"error":"人机验证已过期 test-password"}""", HttpStatusCode.BadRequest);
        await Failure(() => api.Login("reader", "test-password", "expired", ct), "过期");
        server.Next("auth/login", "{}", HttpStatusCode.Redirect);
        await Failure(() => api.Login("reader", "test-password", "", ct), "重定向");
        server.Next("auth/login", """{"token":"sample-session","user":{"id":11,"username":"reader"}}""");
        await api.Login("  reader ", "test-password ", "widget-result", ct);
        using (var post = JsonDocument.Parse(server.LastBody))
        {
            var body = post.RootElement;
            Check(body.GetProperty("username").GetString() == "reader" &&
                body.GetProperty("password").GetString() == "test-password " &&
                body.GetProperty("captchaToken").GetString() == "widget-result", "Login fields");
        }
        server.Next("shelf/7", """{"id":7,"name":"测试","hasReview":true}""");
        server.Next("shelf/7/chapters", """{"pending":"task-1"}""", HttpStatusCode.Accepted);
        server.Next("jobs/task-1", """[{"index":0,"title":"一"},{"index":1,"isVolume":true,"title":"卷"},{"index":2,"title":"二"}]""");
        var detail = await api.Details(7, ct);
        Check(detail.Book.HasReview, "Source support");
        server.Next("shelf/7/content/0", """{"index":0,"title":"一","content":"甲\n  \n<b></b>\n<img src='x'>\n乙","authorSay":{"text":"后记"}}""");
        var page = await api.Read(7, 0, ct);
        Check(page.Previous == -1 && page.Next == 2 && page.AuthorText == "后记", "Skip volumes, author note");
        Check(page.Blocks().Select(b => b.Number).SequenceEqual([1,3,4]), "Source paragraph numbering");
        server.Next("shelf/7/review/0/summary", """{"counts":{"-1":5,"-2":1,"-3":2,"4":3},"keys":{"4":"a+b/c &"}}""");
        var s = await api.Summary(7, 0, ct);
        Check(s.Has(-1) && s.Has(-2) && s.Has(-3) && s.Count(4) == 3, "Review targets");
        var query = new ReviewQuery(7, 0, 4, s.Key(4), 1, "", "");
        server.Next("shelf/7/review/0/detail?para=4&page=1&paraData=a%2Bb%2Fc%20%26",
            """{"items":[{"id":"1","content":"第一条","replyCount":2,"replies":[{"id":"x","content":"甲"}]}],"nextCursor":"next /&","hasMore":true}""");
        var comments = new ReviewFeed();
        comments.AppendPage(await api.Comments(query, ct));
        Check(comments.More && comments.NextPage == 2, "Pagination");
        server.Next("shelf/7/review/0/detail?para=4&page=2&paraData=a%2Bb%2Fc%20%26&cursor=next%20%2F%26",
            """{"items":[{"id":"2","content":"第二条","likeCount":null}],"hasMore":false}""");
        comments.AppendPage(await api.Comments(query with { Cursor = comments.Cursor, Page = comments.NextPage }, ct));
        Check(!comments.More && comments.Items.Length == 2, "Second page");
        var replies = new ReviewFeed(comments.Items[0]);
        server.Next("shelf/7/review/0/replies?para=4&page=1&paraData=a%2Bb%2Fc%20%26&reviewId=1",
            """{"items":[{"id":"x","content":"甲"},{"id":"y","content":"乙"}],"hasMore":true}""");
        replies.AppendPage(await api.Comments(query with { ReviewId = replies.ParentId }, ct));
        Check(!replies.More && replies.Items.Length == 2 && replies.Items.Last().Body == "乙", "Deduplicate preview replies");
        server.Next("shelf/7/progress", """{"ok":true}""");
        await api.Save(7, new Progress(0,3456,"一"), ct);
        server.Next("auth/me", """{"user":{"id":11,"username":"reader"}}""");
        var restored = new AccountLibrary(address, client);
        await restored.Resume("sample-session", ct);
        server.Next("shelf", "{}", HttpStatusCode.Unauthorized);
        await Failure(() => restored.Shelf(ct), "登录已过期");
        Check(server.Done, "All account requests consumed");
        Console.WriteLine("PASS account login, captcha, JWT resume/expiry, jobs, chapter/paragraph keys, cursor and replies");
    }
}
