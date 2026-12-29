package Legado

import System.Convert
import System.Guid
import System.IO.*
import System.Security.Cryptography.SHA256
import System.Text.*
import System.Text.Json.JsonSerializer
import System.Text.RegularExpressions.Regex
import System.Text.RegularExpressions.RegexOptions
import System.Threading.CancellationToken

private val chapterHeading = Regex(
    """^(第[零〇一二三四五六七八九十百千万两壹贰叁肆伍陆柒捌玖拾0-9０-９]+\s*[章回卷节部集篇话]|chapter\s+[0-9ivxlcdm]+|序章|序言|楔子|前言|后记|尾声|番外|#{1,4}\s+)""",
    RegexOptions.IgnoreCase or RegexOptions.CultureInvariant or RegexOptions.NonBacktracking)

internal fun decodeText(bytes: UByteArray): String {
    val encoding = when {
        bytes.size >= 2 && bytes[0].toInt() == 255 && bytes[1].toInt() == 254 -> Encoding.Unicode
        bytes.size >= 2 && bytes[0].toInt() == 254 && bytes[1].toInt() == 255 -> Encoding.BigEndianUnicode
        else -> UTF8Encoding(false, true)
    }
    val text = try { encoding.GetString(bytes) } catch (_: DecoderFallbackException) {
        Encoding.RegisterProvider(CodePagesEncodingProvider.Instance)
        Encoding.GetEncoding("GB18030", EncoderFallback.ExceptionFallback, DecoderFallback.ExceptionFallback).GetString(bytes)
    }
    if ('\u0000' in text) throw ReaderError("文件包含二进制数据，请选择纯文本或 EPUB。")
    return text.removePrefix("\uFEFF")
}

// Store the extracted paragraphs, never a picker path or a temporary file grant.
internal class BookWriter(private val folder: String, var name: String, val token: CancellationToken) {
    var author = ""
    val chapters = mutableListOf<Chapter>()
    private var total = 0
    fun append(title: String, content: String) {
        val source = content.trim()
        if (source.isEmpty()) return
        total += source.length
        if (total > 48 * 1024 * 1024) throw ReaderError("图书正文过大，请分册导入。")
        var at = 0
        var part = 1
        while (at < source.length) {
            token.ThrowIfCancellationRequested()
            if (chapters.size >= 30000) throw ReaderError("章节数量过多，请分册导入。")
            var end = minOf(at + 16000, source.length)
            if (end < source.length) {
                val line = source.lastIndexOf('\n', end)
                if (line > at + 8000) end = line
                if (source[end - 1].code in 0xd800..0xdbff) end--
            }
            val text = source.substring(at, end).trim()
            if (text.isNotEmpty()) {
                val index = chapters.size
                val heading = title.ifBlank { "第 ${index + 1} 节" }.take(200)
                chapters.add(Chapter(index, if (part == 1) heading else "$heading（$part）", false))
                File.WriteAllText(Path.Combine(folder, "$index.txt"), text)
                part++
            }
            at = end
        }
    }

    fun plain(text: String) {
        val buffer = StringBuilder()
        var title = "正文"
        var start = 0
        var heading = false
        // Parse lines without materialising a second copy of a large novel.
        while (start < text.length) {
            token.ThrowIfCancellationRequested()
            val lf = text.indexOf('\n', start)
            val end = if (lf < 0) text.length else lf
            val line = text.substring(start, end).trim()
            if (line.isNotEmpty()) {
                if (line.length <= 100 && chapterHeading.IsMatch(line)) {
                    if (heading && buffer.Length == 0) buffer.Append(title)
                    append(title, buffer.ToString())
                    buffer.Clear()
                    title = line.trimStart('#').trim()
                    heading = true
                } else buffer.Append(line).Append('\n')
            }
            start = end + 1
        }
        if (heading && buffer.Length == 0) buffer.Append(title)
        append(title, buffer.ToString())
    }
}

class LocalLibrary(private val store: ReaderStorage) : ILibrary {
    private val root = Path.Combine(store.Folder, "books")
    private val catalog = "local:v1"
    private var cachedId = 0L
    private var cachedChapters = emptyArray<Chapter>()
    private fun books(): Array<Book> {
        val raw = store.Read(catalog) ?: return emptyArray()
        return checkedShelf(checkNotNull(JsonSerializer.Deserialize<Array<Book>>(raw, Wire.Default.BookArray)))
    }
    private fun save(books: Array<Book>) = store.Write(catalog, JsonSerializer.Serialize<Array<Book>>(books, Wire.Default.BookArray))
    private fun book(id: Long) = books().firstOrNull { it.Id == id } ?: throw ReaderError("找不到本地图书。")

    fun Import(filename: String, input: Stream, ct: CancellationToken): Book {
        val ext = filename.substringAfterLast('.', "").lowercase()
        if (ext !in listOf("txt", "text", "md", "epub")) throw ReaderError("请选择 TXT、EPUB 或 Markdown 文件。")
        Directory.CreateDirectory(root)
        val staging = Path.Combine(root, ".import-" + Guid.NewGuid().ToString("N"))
        Directory.CreateDirectory(staging)
        try {
            val temp = Path.Combine(staging, "source")
            val output = File.Create(temp)
            var size = 0L
            try {
                val chunk = UByteArray(65536)
                while (true) {
                    ct.ThrowIfCancellationRequested()
                    val count = input.Read(chunk, 0, chunk.size)
                    if (count <= 0) break
                    size += count
                    if (size > (if (ext == "epub") 256L else 48L) * 1024 * 1024) throw ReaderError("文件过大，请分册导入。")
                    output.Write(chunk, 0, count)
                }
            } finally { output.Dispose() }
            val file = File.OpenRead(temp)
            val hash = try { Convert.ToHexString(SHA256.HashData(file)) } finally { file.Dispose() }
            val id = Convert.ToInt64(hash.take(15), 16) + 1L
            val existing = store.locked { books().firstOrNull { it.Id == id } }
            if (existing != null) {
                if (existing.BookUrl != "local:$hash") throw ReaderError("图书标识冲突，未覆盖现有图书。")
                return existing
            }
            val writer = BookWriter(staging, filename.substringBeforeLast('.').trim().ifBlank { "未命名图书" }, ct)
            if (ext == "epub") readEpub(temp, writer)
            else writer.plain(decodeText(File.ReadAllBytes(temp)).replace("\r\n", "\n").replace('\r', '\n'))
            if (writer.chapters.isEmpty()) throw ReaderError("未找到可阅读的文字章节。")
            val added = Book().apply {
                Id = id
                Name = writer.name
                Author = writer.author
                OriginName = ext.uppercase()
                BookUrl = "local:$hash"
                IsLocal = true
                TotalChapterNum = writer.chapters.size
            }
            File.WriteAllText(Path.Combine(staging, "contents.json"),
                JsonSerializer.Serialize<Array<Chapter>>(writer.chapters.toTypedArray(), Wire.Default.ChapterArray))
            ct.ThrowIfCancellationRequested()
            return store.locked {
                val current = books()
                val previous = current.firstOrNull { it.Id == id }
                if (previous != null) {
                    if (previous.BookUrl != added.BookUrl) throw ReaderError("图书标识冲突。")
                    previous
                } else {
                    val target = Path.Combine(root, "$id")
                    if (!Directory.Exists(target)) Directory.Move(staging, target)
                    save((current.toList() + added).toTypedArray())
                    added
                }
            }
        } finally { if (Directory.Exists(staging)) Directory.Delete(staging, true) }
    }

    override suspend fun Shelf(ct: CancellationToken) = store.locked { books() }

    fun Remove(id: Long) {
        store.locked {
            val current = books()
            if (current.none { it.Id == id }) throw ReaderError("图书已移除。")
            // Only the numeric, app-owned directory is eligible for cleanup.
            // The picker grant and the original document are never used here.
            val path = Path.Combine(root, "$id")
            save(current.filter { it.Id != id }.toTypedArray())
            if (cachedId == id) { cachedId = 0; cachedChapters = emptyArray() }
            if (Directory.Exists(path)) Directory.Delete(path, true)
        }
    }

    private fun chapters(id: Long): Array<Chapter> = store.locked {
        if (id != cachedId) {
            val raw = File.ReadAllText(Path.Combine(root, "$id", "contents.json"))
            cachedChapters = checkNotNull(JsonSerializer.Deserialize<Array<Chapter>>(raw, Wire.Default.ChapterArray))
            cachedId = id
        }
        cachedChapters
    }

    override suspend fun Details(bookId: Long, ct: CancellationToken): Detail {
        val b = store.locked { book(bookId) }
        return checkedDetail(bookId, Detail(b, chapters(bookId)))
    }

    override suspend fun Read(bookId: Long, index: Int, ct: CancellationToken): Page {
        val chapters = chapters(bookId)
        if (index !in chapters.indices) throw ReaderError("找不到本地章节。")
        return Page(bookId, index, chapters[index].Title, File.ReadAllText(Path.Combine(root, "$bookId", "$index.txt")),
            if (index == 0) null else index - 1, if (index == chapters.lastIndex) null else index + 1)
    }

    override suspend fun Save(bookId: Long, progress: Progress, ct: CancellationToken) {
        store.locked {
            val all = books()
            val item = all.firstOrNull { it.Id == bookId } ?: throw ReaderError("找不到本地图书。")
            item.MoveTo(progress.bounded())
            save(all)
        }
    }
}
