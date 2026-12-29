package Legado

import System.Net.WebUtility
import System.Text.RegularExpressions.Regex
import System.Text.RegularExpressions.RegexOptions
import System.Uri
import System.UriKind
import kotlin.clr.byref

// Text is also the accessible alternative for a picture. Never pass comment
// markup to a browser, or an untrusted src to the UI's file/resource loader.
class ReviewPart(val Text: String, val Url: String = "", val Inline: Boolean = false, val Emoji: Boolean = false)

private val tag = Regex("""</?[a-zA-Z][\w:-]*(?:"[^"]*"|'[^']*'|[^'">])*>""", RegexOptions.NonBacktracking)
private val attribute = Regex("""([^\s"'<>/=]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'<>]+))""", RegexOptions.NonBacktracking)
private val dataHeader = Regex("""^data:image/(?:png|jpe?g|gif|webp|bmp);base64,""", RegexOptions.IgnoreCase)

internal const val maxImageBytes = 8 * 1024 * 1024

internal fun inlineImage(raw: String): UByteArray {
    val url = imageAddress(raw)
    if (!url.startsWith("data:", true)) throw ReaderError("评论图片地址无效。")
    val bytes = System.Convert.FromBase64String(url.substringAfter(','))
    if (bytes.size > maxImageBytes) throw ReaderError("评论图片过大。")
    return bytes
}

internal fun imageAddress(raw: String): String {
    val url = raw.trim()
    if (dataHeader.IsMatch(url)) return if (url.length <= maxImageBytes * 4 / 3 + 64) url else ""
    return mediaAddress(url)
}

internal fun mediaAddress(url: String): String {
    if (url.length > 16384 || url.contains("@js:", ignoreCase = true) ||
        url.any { it.isWhitespace() || it.code < 32 || it in "{}<>\\" }) return ""
    val value = if (url.startsWith("//")) "https:$url" else url
    if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) return ""
    var parsed: Uri? = null
    if (!Uri.TryCreate(value, UriKind.Absolute, byref(parsed))) return ""
    val uri = parsed ?: return ""
    return if (uri.Host.isNotEmpty() && uri.UserInfo.isEmpty()) value else ""
}

private fun imageTag(markup: String): ReviewPart {
    var src = ""
    var alt = ""
    var emoji = false
    var attr = attribute.Match(markup, 4)
    while (attr.Success) {
        val fields = attr.Groups
        val value = WebUtility.HtmlDecode(fields[2].Value + fields[3].Value + fields[4].Value).orEmpty()
        when (fields[1].Value.lowercase()) {
            "src" -> src = imageAddress(value)
            "alt" -> alt = value.trim().take(120)
            "class" -> emoji = "emoji" in value.split(' ', '\t', '\n', '\r')
        }
        attr = attr.NextMatch()
    }
    return ReviewPart(alt.ifEmpty { if (emoji) "表情" else "图片" }, src, true, emoji)
}

fun ReviewItem.Parts(): List<ReviewPart> {
    val result = mutableListOf<ReviewPart>()
    val content = Content.orEmpty().trim()
    val text = StringBuilder()
    if (!ReplyToName.isNullOrEmpty()) text.append("回复 $ReplyToName  ")
    fun flush() {
        if (text.isNotBlank()) result.add(ReviewPart(text.toString()))
        text.clear()
    }
    var start = 0
    var match = tag.Match(content)
    while (match.Success) {
        text.append(content.substring(start, match.Index))
        val markup = match.Value
        when {
            markup.startsWith("<img", true) && markup[4].isWhitespace() -> {
                val part = imageTag(markup)
                if (part.Url.isEmpty()) text.append(part.Text)
                else {
                    flush()
                    result.add(part)
                }
            }
            markup.startsWith("<br", true) -> text.append('\n')
        }
        start = match.Index + match.Length
        match = match.NextMatch()
    }
    text.append(content.substring(start))
    flush()
    val picture = imageAddress(ImageUrl.orEmpty())
    if (picture.isNotEmpty() && result.none { it.Url == picture }) result.add(ReviewPart("评论图片", picture))
    if (result.isEmpty() && AudioUrl.isNullOrBlank())
        result.add(ReviewPart(if (ImageUrl.isNullOrBlank()) "暂无文字内容" else "图片不可用"))
    return result
}

val ReviewItem.Body: String
    get() = Parts().joinToString("") { if (it.Url.isEmpty()) it.Text else "〔${it.Text}〕" } +
        if (AudioUrl.isNullOrBlank()) "" else "〔语音〕"
