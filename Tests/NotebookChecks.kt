package tests

import Legado.*
import System.IO.*
import System.IO.Compression.ZipArchive
import System.IO.Compression.ZipArchiveMode
import System.Text.Encoding
import System.Net.Http.HttpClient
import System.Net.Http.HttpMethod
import System.Net.HttpStatusCode
import System.Threading.CancellationToken

private class Replica : IMarkSource {
    override val Scope = "test"
    var rows = mutableListOf<RemoteMark>()
    var creates = 0
    var loseReply = false

    override suspend fun List(book: Long, highlight: Boolean, ct: CancellationToken) = rows.toTypedArray()
    override suspend fun Add(book: Long, highlight: Boolean, value: MarkText, ct: CancellationToken): RemoteMark {
        val row = RemoteMark((++creates).toLong(), value, 42L)
        rows.add(row)
        if (loseReply) throw ReaderError("断网")
        return row
    }
    override suspend fun Edit(id: Long, highlight: Boolean, value: MarkText, ct: CancellationToken) {
        rows[0] = RemoteMark(id, value, 42L)
    }
    override suspend fun Delete(id: Long, highlight: Boolean, ct: CancellationToken) { rows.removeAt(0) }
}

private fun epub(): MemoryStream {
    val stream = MemoryStream()
    val zip = ZipArchive(stream, ZipArchiveMode.Create, true)
    fun put(name: String, value: String) {
        val file = zip.CreateEntry(name).Open()
        val content = Encoding.UTF8.GetBytes(value)
        try { file.Write(content, 0, content.size) } finally { file.Dispose() }
    }
    put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""")
    put("OEBPS/book.opf", """<package xmlns:dc="urn:test"><metadata><dc:title>湖心</dc:title><dc:creator>甲</dc:creator></metadata>
        <manifest><item id="b" href="b.xhtml" media-type="application/xhtml+xml"/>
        <item id="a" href="text/a%20one.xhtml" media-type="application/xhtml+xml"/></manifest>
        <spine><itemref idref="a"/><itemref idref="b"/></spine></package>""")
    put("OEBPS/b.xhtml", "<html><body><h2>第二章</h2><p>晚风</p></body></html>")
    put("OEBPS/text/a one.xhtml", "<html><head><title>忽略</title></head><body><h1>第一章</h1><script>skip</script><p>湖 &amp; 山</p></body></html>")
    zip.Dispose()
    stream.Position = 0
    return stream
}

private suspend fun markTransport(db: ReaderStorage) {
    val wire = Server(true)
    val transport = HttpClient(wire)
    try {
        val reader = WebLibrary(endpoint, "lgd_test", transport)
        val source = reader.Marks
        val shelf = Notebooks(db, source.Scope)
        check("lgd_test" !in source.Scope && source.Scope != WebLibrary(endpoint, "lgd_else", transport).Marks.Scope)
        val book = Book().apply { Id = 17; Name = "山水" }
        val value = MarkText().apply {
            ChapterPos = 12000
            ChapterPosEnd = 12004
            ChapterName = "一"
            BookText = "窗前🌙"
            Note = "晚风"
            Style = """{"fill":123}"""
        }
        val row = """{"bookId":17,"id":12,"chapterIndex":0,"chapterName":"一","chapterPos":12000,"chapterPosEnd":12004,"bookText":"窗前🌙","note":"晚风","style":"{\"fill\":123}"}"""
        wire.reply = row
        val remote = source.Add(17, true, value, ct)
        check(remote.Value.same(value) && wire.method == HttpMethod.Post)
        check(wire.paths.last() == endpoint + "books/17/highlights")
        inspect(wire.body) { check(it.GetProperty("chapterPos").GetInt32() == 12000) }
        wire.reply = "[$row]"
        shelf.Sync(book, true, source, ct)
        check(shelf.Read(17).Items.single().RemoteId == 12L)
        wire.status = HttpStatusCode.NotFound
        wire.reply = "{}"
        rejected { shelf.Sync(book, true, source, ct) }
        wire.status = HttpStatusCode.OK
        wire.reply = "[$row,$row]"
        invalidJson { shelf.Sync(book, true, source, ct) }
        wire.reply = "[" + row.replace("\"bookId\":17", "\"bookId\":81") + "]"
        invalidJson { shelf.Sync(book, true, source, ct) }
        check(!shelf.Read(17).Items.single().Deleted)
        wire.reply = """{"ok":true}"""
        source.Edit(12L, true, value, ct)
        check(wire.method == HttpMethod.Put && wire.paths.last() == endpoint + "highlights/12")
        source.Delete(12L, true, ct)
        check(wire.method == HttpMethod.Post && wire.paths.last() == endpoint + "highlights/delete")
        inspect(wire.body) { check(it.GetProperty("ids")[0].GetInt64() == 12L) }
        println("PASS highlight UTF-16 offsets, key scope, no delete on missing API, duplicate or foreign rows")
    } finally { transport.Dispose() }
}

internal suspend fun notebooks() {
    val dir = Directory.CreateTempSubdirectory("awalegado-test-")
    try {
        val db = NativeStorage(dir.FullName)
        val local = LocalLibrary(db)
        val content = Encoding.UTF8.GetBytes("第一章 相遇\r\n春风🌱\r\n第二章 重逢\n海边")
        val b = local.Import("初见.txt", MemoryStream(content), ct)
        check(b.TotalChapterNum == 2 && b.Name == "初见")
        check(local.Read(b.Id, 1, ct).Content == "海边")
        local.Save(b.Id, Progress(1, 7234, "第二章 重逢"), ct)
        check(local.Import("副本.txt", MemoryStream(content), ct).DurChapterPos == 7234)
        val after = LocalLibrary(NativeStorage(dir.FullName))
        check(after.Shelf(ct).single().DurChapterIndex == 1)
        // ZIP entry timestamps can change between calls. Reimport the exact same bytes.
        val archive = epub().ToArray()
        val e = after.Import("example.epub", MemoryStream(archive), ct)
        check(e.Name == "湖心" && e.Author == "甲" && e.TotalChapterNum == 2)
        val first = after.Read(e.Id, 0, ct)
        check(first.Title == "第一章" && first.Content == "湖 & 山" && first.Next == 1)
        val privateNotes = Notebooks(db, "local")
        val pinned = privateNotes.Save(e, false, MarkText().apply { Note = "重读" })
        after.Remove(e.Id)
        check(after.Shelf(ct).size == 1)
        val reimport = after.Import("another.epub", MemoryStream(archive), ct)
        check(reimport.Id == e.Id && privateNotes.Read(e.Id).Id == pinned.Id)
        check(privateNotes.Read(e.Id).Items.single().Value.Note == "重读")
        rejected { after.Import("empty.txt", MemoryStream(), ct) }
        check(after.Shelf(ct).size == 2)
        Encoding.RegisterProvider(System.Text.CodePagesEncodingProvider.Instance)
        val gb = Encoding.GetEncoding("GB18030").GetBytes("楔子\n清风\n第二章 夜\n明月")
        val chinese = after.Import("简体.txt", MemoryStream(gb), ct)
        check(after.Read(chinese.Id, 1, ct).Content == "明月")
        val longBook = after.Import("长篇.md", MemoryStream(Encoding.UTF8.GetBytes("# 远方\n" + "字".repeat(15999) + "🌿山")), ct)
        check(after.Read(longBook.Id, 1, ct).Content == "🌿山")
        markTransport(db)
        println("PASS SQLite restart, TXT chapters, progress, duplicate and EPUB spine, metadata and text")

        val remote = Replica()
        val n = Notebooks(db, remote.Scope)
        val text = MarkText().apply { ChapterName = "第一章"; Note = "原始"; ChapterPos = 5000 }
        val made = n.Save(b, false, text).Items.single()
        check(made.pending() && Notebooks(db, "other").Read(b.Id).Items.isEmpty())
        remote.loseReply = true
        rejected { n.Sync(b, false, remote, ct) }
        remote.loseReply = false
        val resumed = Notebooks(NativeStorage(dir.FullName), remote.Scope)
        resumed.Sync(b, false, remote, ct)
        check(remote.creates == 1 && !resumed.Read(b.Id).Items.single().pending())
        resumed.Save(b, false, text.edited("本机"), made)
        resumed.Sync(b, false, remote, ct)
        check(remote.rows.single().Value.Note == "本机")
        remote.rows[0] = RemoteMark(1, text.edited("网页"), 42L)
        resumed.Sync(b, false, remote, ct)
        val pulled = resumed.Read(b.Id).Items.single()
        check(pulled.Value.Note == "网页")
        resumed.Save(b, false, text.edited("断网修改"), pulled)
        remote.rows[0] = RemoteMark(1, text.edited("并发修改"), 42L)
        resumed.Sync(b, false, remote, ct)
        val conflict = resumed.Read(b.Id).Items
        check(conflict.size == 2 && conflict[1].Conflict && conflict[1].Value.Note == "断网修改")
        check(remote.rows.single().Value.Note == "并发修改")
        resumed.Delete(b, conflict[0])
        resumed.Sync(b, false, remote, ct)
        check(remote.rows.isEmpty())
        remote.rows.add(RemoteMark(2, text, 20L))
        resumed.Sync(b, false, remote, ct)
        remote.rows.clear()
        resumed.Sync(b, false, remote, ct)
        check(resumed.Read(b.Id).Items.filter { !it.Deleted }.single().Conflict)
        println("PASS lost response, restart, edits, conflict copies, isolation and two-way deletion")
    } finally { dir.Delete(true) }
}
