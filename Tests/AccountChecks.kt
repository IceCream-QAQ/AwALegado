package tests

import Legado.*
import System.Net.Http.HttpClient
import System.Net.HttpStatusCode
import System.Uri

internal suspend fun accounts() {
    val server = Server()
    val http = HttpClient(server)
    val address = accountSite + "openapi/v1/"
    val site = AccountLibrary.Site(address)
    check(site.AbsoluteUri == accountSite)
    check(AccountLibrary.IsSitePage(site, Uri(site, "login")))
    for (foreign in listOf("https://server.invalid/legado/login", "https://server.invalid:8999/legado-other/",
        "http://server.invalid:8999/legado/", "https://server.invalid.test:8999/legado/",
        "https://someone@server.invalid:8999/legado/")) {
        check(!AccountLibrary.IsSitePage(site, Uri(foreign)))
    }
    check("浏览器检查超时" in CapErrors.Explain("instr_timeout", true))
    check("untrusted-content" !in CapErrors.Explain("untrusted-content", false))
    val api = AccountLibrary(address, http)
    server.next("auth/config", """{"hasUsers":true,"captcha":null}""")
    check(!api.Configuration(ct).Required)
    server.next("auth/config", """{"hasUsers":true,"captcha":{"provider":"other","endpoint":"https://x.test/"}}""")
    rejected("仅支持") { api.Configuration(ct) }
    server.next("auth/config", """{"hasUsers":true,"captcha":{"provider":"cap","endpoint":"javascript:bad"}}""")
    rejected("地址无效") { api.Configuration(ct) }
    server.next("auth/config", """{"hasUsers":true,"captcha":{"provider":"cap","endpoint":"https://captcha.invalid/site/"}}""")
    val challenge = api.Configuration(ct)
    check(challenge.Required && challenge.Origin == "https://server.invalid:8999" &&
        challenge.Endpoint == "https://captcha.invalid/site/")
    server.next("auth/login", """{"error":"人机验证已过期 test-password"}""", HttpStatusCode.BadRequest)
    rejected("过期") { api.Login("reader", "test-password", "expired", ct) }
    server.next("auth/login", "{}", HttpStatusCode.Redirect)
    rejected("重定向") { api.Login("reader", "test-password", "", ct) }
    server.next("auth/login", """{"token":"sample-session","user":{"id":11,"username":"reader"}}""")
    api.Login("  reader ", "test-password ", "widget-result", ct)
    inspect(server.body) {
        check(it.GetProperty("username").GetString() == "reader")
        check(it.GetProperty("password").GetString() == "test-password ")
        check(it.GetProperty("captchaToken").GetString() == "widget-result")
    }

    server.next("shelf/7", """{"id":7,"name":"测试","hasReview":true}""")
    server.next("shelf/7/chapters", """{"pending":"task-1"}""", HttpStatusCode.Accepted)
    server.next("jobs/task-1", """[{"index":0,"title":"一"},{"index":1,"isVolume":true,"title":"卷"},{"index":2,"title":"二"}]""")
    check(api.Details(7, ct).Book.HasReview)
    server.next("shelf/7/content/0", """{"index":0,"title":"一","content":"甲\n  \n<b></b>\n<img src='x'>\n乙","authorSay":{"text":"后记"}}""")
    val page = api.Read(7, 0, ct)
    check(page.Previous == -1 && page.Next == 2 && page.AuthorText == "后记")
    check(page.Blocks().map { it.Number } == listOf(1,3,4))
    server.next("shelf/7/review/0/summary", """{"counts":{"-1":5,"-2":1,"-3":2,"4":3},"keys":{"4":"a+b/c &"}}""")
    val s = api.Summary(7, 0, ct)
    check(s.Has(-1) && s.Has(-2) && s.Has(-3) && s.Count(4) == 3)
    val query = ReviewQuery(7, 0, 4, s.Key(4), 1, "", "")
    server.next("shelf/7/review/0/detail?para=4&page=1&paraData=a%2Bb%2Fc%20%26",
        """{"items":[{"id":"1","content":"第一条","replyCount":2,"replies":[{"id":"x","content":"甲"}]}],"nextCursor":"next /&","hasMore":true}""")
    val comments = ReviewFeed()
    comments.AppendPage(api.Comments(query, ct))
    check(comments.More && comments.NextPage == 2)
    server.next("shelf/7/review/0/detail?para=4&page=2&paraData=a%2Bb%2Fc%20%26&cursor=next%20%2F%26",
        """{"items":[{"id":"2","content":"第二条","likeCount":null,"replies":null}],"hasMore":false}""")
    comments.AppendPage(api.Comments(query.copy(Cursor = comments.Cursor, Page = comments.NextPage), ct))
    check(!comments.More && comments.Items.size == 2 && comments.Items.last().TotalReplies == 0)
    val replies = ReviewFeed(comments.Items[0])
    server.next("shelf/7/review/0/replies?para=4&page=1&paraData=a%2Bb%2Fc%20%26&reviewId=1",
        """{"items":[{"id":"x","content":"甲"},{"id":"y","content":"乙"}],"hasMore":true}""")
    replies.AppendPage(api.Comments(query.copy(ReviewId = replies.ParentId), ct))
    check(!replies.More && replies.Items.size == 2 && replies.Items.last().Body == "乙")
    val overlap = ReviewFeed(comments.Items[0])
    overlap.AppendPage(ReviewPage(arrayOf(ReviewItem().apply { Id = "x" }), null, true))
    check(overlap.More && overlap.NextPage == 2 && overlap.Items.size == 1)
    overlap.AppendPage(ReviewPage(arrayOf(ReviewItem().apply { Id = "y" }), null, true))
    check(!overlap.More && overlap.Items.size == 2)
    val embedded = ReviewFeed(ReviewItem().apply { Replies = replies.Items })
    check(!embedded.More && embedded.Items.size == 2)
    reviewImages(api, server)
    server.next("shelf/7/progress", """{"ok":true}""")
    api.Save(7, Progress(0,3456,"一"), ct)
    check(server.done)
    http.Dispose()

    val resume = Server()
    val connection = HttpClient(resume)
    val restored = AccountLibrary(address, connection)
    resume.next("auth/me", """{"user":{"id":11,"username":"reader"}}""")
    restored.Resume("sample-session", ct)
    resume.next("shelf", "{}", HttpStatusCode.Unauthorized)
    rejected("登录已过期") { restored.Shelf(ct) }
    check(resume.done)
    connection.Dispose()
    println("PASS account login, captcha, JWT resume/expiry, jobs, chapter/paragraph keys, cursor and replies")
}

private suspend fun reviewImages(api: AccountLibrary, server: Server) {
    server.next("proxy/image?url=https%3A%2F%2Fimg.invalid%2Fc&bookId=7&cover=true", "abc")
    check(api.Cover(7, "https://img.invalid/c", ct).size == 3)
    server.next("shelf/7/local/cover", "abc")
    check(api.Cover(7, "/api/shelf/7/local/cover?v=42", ct).size == 3)
    for (url in listOf("/api/auth/me", "/api/shelf/9/local/cover", "file:///x.png"))
        rejected("地址无效") { api.Cover(7, url, ct) }
    val item = ReviewItem().apply {
        ReplyToName = "乙"
        Content = """甲<IMG data-src="ignored" alt="[>_<]" class='e emoji' SRC="https://img.invalid/1?a=2&amp;b=3+4">再<br>见<img src=//img.invalid/2>"""
        ImageUrl = "https://img.invalid/2"
    }
    val parts = item.Parts()
    check(parts.size == 4 && parts[0].Text == "回复 乙  甲" && parts[2].Text == "再\n见")
    check(parts[1].Inline && parts[1].Emoji && parts[1].Text == "[>_<]" && parts[3].Url == item.ImageUrl)
    server.next("proxy/image?url=https%3A%2F%2Fimg.invalid%2F1%3Fa%3D2%26b%3D3%2B4&bookId=7&avatar=true", "abc")
    check(System.Convert.ToBase64String(api.ReviewImage(7, parts[1], ct)) == "YWJj")
    val picture = ReviewItem().apply { ImageUrl = "https://img.invalid/photo.jpg" }.Parts().single()
    check(!picture.Inline && picture.Url.isNotEmpty())
    server.next("proxy/image?url=https%3A%2F%2Fimg.invalid%2Fphoto.jpg&bookId=7", "", HttpStatusCode.Redirect)
    rejected("加载失败") { api.ReviewImage(7, picture, ct) }
    val local = ReviewItem().apply { Content = """<img src="data:image/png;base64,YWJj">""" }.Parts().single()
    check(System.Convert.ToBase64String(api.ReviewImage(7, local, ct)) == "YWJj")
    for (bad in listOf("file:///tmp/image.png", "javascript:void(0)", "/api/auth/me", "https://a@img.invalid/",
        "https://img.invalid/img,{}", "https://img.invalid/@JS:x", "data:text/html;base64,YWJj")) {
        val text = ReviewItem().apply { Content = """甲<img src="$bad" alt="略">乙"""; ImageUrl = bad }
        check(text.Parts().single().Text == "甲略乙")
        rejected("地址无效") { api.ReviewImage(7, ReviewPart("", bad), ct) }
    }
    println("PASS review text, emoji, picture-only comments, inline data, authenticated proxy and invalid sources")
}
