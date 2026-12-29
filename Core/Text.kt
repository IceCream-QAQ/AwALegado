package Legado

class ParagraphBlock(val Number: Int, val Text: String)

private fun clean(value: String): String {
    if ('<' !in value) return value
    return InlineMarkup.Tags().Replace(value) {
        if (it.Value.startsWith("<img", ignoreCase = true)) "〔插图〕" else ""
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
        val text = clean(line)
        if (text.isNotBlank()) result.add(ParagraphBlock(number, text))
    }
    return result.toTypedArray()
}
