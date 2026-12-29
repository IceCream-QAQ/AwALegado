package tests

import Legado.*
import System.IO.*
import System.IO.Compression.ZipArchive
import System.IO.Compression.ZipArchiveMode
import System.Text.Encoding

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
        val e = after.Import("example.epub", epub(), ct)
        check(e.Name == "湖心" && e.Author == "甲" && e.TotalChapterNum == 2)
        val first = after.Read(e.Id, 0, ct)
        check(first.Title == "第一章" && first.Content == "湖 & 山" && first.Next == 1)
        after.Remove(e.Id)
        check(after.Shelf(ct).size == 1)
        val reimport = after.Import("another.epub", epub(), ct)
        check(reimport.Id == e.Id)
        rejected { after.Import("empty.txt", MemoryStream(), ct) }
        check(after.Shelf(ct).size == 2)
        Encoding.RegisterProvider(System.Text.CodePagesEncodingProvider.Instance)
        val gb = Encoding.GetEncoding("GB18030").GetBytes("楔子\n清风\n第二章 夜\n明月")
        val chinese = after.Import("简体.txt", MemoryStream(gb), ct)
        check(after.Read(chinese.Id, 1, ct).Content == "明月")
        val longBook = after.Import("长篇.md", MemoryStream(Encoding.UTF8.GetBytes("# 远方\n" + "字".repeat(15999) + "🌿山")), ct)
        check(after.Read(longBook.Id, 1, ct).Content == "🌿山")
        println("PASS SQLite restart, TXT chapters, progress, duplicate and EPUB spine, metadata and text")
    } finally { dir.Delete(true) }
}
