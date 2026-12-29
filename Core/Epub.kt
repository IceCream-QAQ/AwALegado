package Legado

import System.IO.*
import System.IO.Compression.ZipArchive
import System.IO.Compression.ZipArchiveMode
import System.Net.WebUtility
import System.Text.Encoding
import System.Text.RegularExpressions.Regex
import System.Text.RegularExpressions.RegexOptions
import System.Uri
import System.Xml.*

// Parse only the package manifest and spine. Never extract a ZIP path onto disk,
// execute book scripts, resolve external entities or download linked resources.
private fun xml(text: String, visit: (XmlReader) -> Unit) {
    val settings = XmlReaderSettings().apply {
        DtdProcessing = System.Xml.DtdProcessing.Ignore
        XmlResolver = System.Xml.XmlResolver.ThrowingResolver
        MaxCharactersInDocument = 8L * 1024 * 1024
    }
    val reader = XmlReader.Create(StringReader(text), settings)
    try { while (reader.Read()) visit(reader) } finally { reader.Dispose() }
}

private val blocks = Regex("""</?(?:p|br|div|section|li|hr|tr|h[1-6]|blockquote)\b[^>]*>""",
    RegexOptions.IgnoreCase or RegexOptions.NonBacktracking)
private val hidden = Regex("""<!--.*?-->|<(?:head|script|style|svg)\b[^>]*>.*?</(?:head|script|style|svg)\s*>""",
    RegexOptions.IgnoreCase or RegexOptions.Singleline or RegexOptions.NonBacktracking)
private val heading = Regex("""<h[1-6]\b[^>]*>(.*?)</h[1-6]\s*>""",
    RegexOptions.IgnoreCase or RegexOptions.Singleline or RegexOptions.NonBacktracking)
private val spaces = Regex("""[ \t\r\n]+""", RegexOptions.NonBacktracking)

private fun plainHtml(text: String): String =
    WebUtility.HtmlDecode(InlineMarkup.Tags().Replace(text, "")).orEmpty().trim()

private fun entryPath(parent: String, href: String): String {
    val relative = Uri.UnescapeDataString(href.substringBefore('#').substringBefore('?'))
    if (relative.contains(':') || relative.startsWith('/') || '\\' in relative) throw ReaderError("EPUB 路径无效。")
    val names = mutableListOf<String>()
    for (piece in (parent.substringBeforeLast('/', "") + "/" + relative).split('/')) {
        when (piece) {
            "", "." -> continue
            ".." -> if (names.isEmpty()) throw ReaderError("EPUB 路径无效。") else names.removeAt(names.lastIndex)
            else -> names.add(piece)
        }
    }
    return names.joinToString("/")
}

internal fun readEpub(path: String, writer: BookWriter) {
    val stream = File.OpenRead(path)
    try {
        val archive = ZipArchive(stream, ZipArchiveMode.Read)
        try {
            if (archive.Entries.Count > 60000) throw ReaderError("EPUB 文件条目过多。")
            var remaining = 96L * 1024 * 1024
            fun read(name: String): String {
                writer.token.ThrowIfCancellationRequested()
                val entry = archive.GetEntry(name) ?: throw ReaderError("EPUB 缺少目录或章节文件。")
                if (entry.Length > minOf(remaining, 8L * 1024 * 1024)) throw ReaderError("EPUB 展开后过大。")
                remaining -= entry.Length
                val bytes = UByteArray(entry.Length.toInt())
                val input = entry.Open()
                try {
                    input.ReadExactly(bytes, 0, bytes.size)
                    if (input.ReadByte() != -1) throw ReaderError("EPUB 文件长度无效。")
                } finally { input.Dispose() }
                return decodeText(bytes)
            }
            var opf = ""
            xml(read("META-INF/container.xml")) { r ->
                if (r.NodeType == XmlNodeType.Element && r.LocalName == "rootfile" && opf.isEmpty())
                    opf = entryPath("", r.GetAttribute("full-path").orEmpty())
            }
            val files = mutableMapOf<String, String>()
            val spine = mutableListOf<String>()
            var field = ""
            xml(read(opf)) { r ->
                if (r.NodeType == XmlNodeType.Element) {
                    field = r.LocalName
                    when (field) {
                        "item" -> {
                            val kind = r.GetAttribute("media-type").orEmpty()
                            if (kind == "application/xhtml+xml" || kind == "text/html")
                                files[r.GetAttribute("id").orEmpty()] = r.GetAttribute("href").orEmpty()
                        }
                        "itemref" -> if (r.GetAttribute("linear") != "no") spine.add(r.GetAttribute("idref").orEmpty())
                    }
                } else if (r.NodeType == XmlNodeType.Text || r.NodeType == XmlNodeType.CDATA) {
                    if (field == "title" && r.Value.isNotBlank()) writer.name = r.Value.trim().take(200)
                    if (field == "creator" && writer.author.isEmpty()) writer.author = r.Value.trim().take(100)
                } else if (r.NodeType == XmlNodeType.EndElement) field = ""
            }
            for (id in spine) {
                val href = files[id] ?: continue
                val html = hidden.Replace(read(entryPath(opf, href)), "")
                val title = plainHtml(heading.Match(html).Groups[1].Value)
                val text = plainHtml(blocks.Replace(spaces.Replace(html, " "), "\n"))
                val body = if (title.isNotBlank() && text.startsWith(title + "\n")) text.substring(title.length) else text
                writer.append(title, body)
            }
        } finally { archive.Dispose() }
    } finally { stream.Dispose() }
}
