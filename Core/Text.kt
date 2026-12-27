package Legado

class ParagraphBlock(val Number: Int, val Text: String)

private fun clean(value: String, comment: Boolean): String {
    if ('<' !in value) return value
    return InlineMarkup.Tags().Replace(value) {
        when {
            it.Value.startsWith("<img", ignoreCase = true) -> if (comment) "〔图片〕" else "〔插图〕"
            comment && it.Value.startsWith("<br", ignoreCase = true) -> "\n"
            else -> ""
        }
    }
}

fun Page.Blocks(): Array<ParagraphBlock> {
    val result = mutableListOf<ParagraphBlock>()
    var number = 0
    // Number source paragraphs before stripping markup so the review keys stay aligned.
    for (raw in Content.replace("\r\n", "\n").replace('\r', '\n').replace('\u0085', '\n')
        .replace('\u2028', '\n').replace('\u2029', '\n').replace('\u000c', '\n').split('\n')) {
        val line = raw.trim()
        if (line.isEmpty()) continue
        number++
        val text = clean(line, false)
        if (text.isNotBlank()) result.add(ParagraphBlock(number, text))
    }
    return result.toTypedArray()
}

val ReviewItem.Body: String
    get() {
        var text = clean(Content.orEmpty(), true).trim()
        if (!ImageUrl.isNullOrEmpty()) text += " 〔图片〕"
        if (!AudioUrl.isNullOrEmpty()) text += " 〔语音〕"
        val prefix = if (ReplyToName.isNullOrEmpty()) "" else "回复 $ReplyToName  "
        return prefix + text.ifEmpty { "暂无文字内容" }
    }
