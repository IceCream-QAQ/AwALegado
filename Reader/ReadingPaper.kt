package awalegado

import AwAUI.Color
import AwAUI.Platform.PreferencesStore
import System.Exception
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

// Keep the page fill, ink and turn animation on the same palette. The panel
// and navigation controls still use the app's light or dark neutral surfaces.
internal class ReadingPaper(
    val key: String, val name: String, val background: String, val ink: String,
    val secondary: String, val rule: String, val detail: String, val dark: Boolean = false
) {
    val fill = Color.Parse(background)
    val style = """
        .base.paper-$key { background-color:$background; --reading:$ink; --line:$rule; }
        .base.paper-$key .paperBody { color:$ink; --secondary:$secondary; --muted:$secondary;
            --soft:$detail; --hover:$detail; --selected:$detail; }
    """
}

private val white = ReadingPaper("white", "纯白", "#ffffff", "#222222", "#616161", "#e5e5e5", "#eeeeee")
private val night = ReadingPaper("night", "夜间", "#141414", "#8f8a80", "#a09b92", "#343230", "#292826", true)
internal val readingPapers = listOf(
    white,
    ReadingPaper("paper", "暖纸", "#f3ead7", "#3b3226", "#6b5a45", "#d9cdb7", "#e7dbc3"),
    ReadingPaper("green", "豆绿", "#cfe6cf", "#233423", "#485e48", "#b4cdb4", "#bed9be"),
    ReadingPaper("blue", "浅蓝", "#dce9f5", "#1f2d3a", "#485d72", "#c2d2e0", "#cbddec"),
    ReadingPaper("gray", "雾灰", "#3a3a3c", "#d8d8d8", "#c0c0c3", "#555559", "#4b4b50", true),
    night,
)

internal class PaperChoice(private val store: PreferencesStore?) {
    private fun load(key: String): ReadingPaper? {
        if (store == null || !store.IsSupported) return null
        return try {
            val saved = store.GetString(key, "")
            readingPapers.firstOrNull { it.key == saved }
        } catch (_: Exception) { null }
    }

    private var manual by state<ReadingPaper?>(load("AwALegado.paper"))
    private var lightPaper = load("AwALegado.paper.light")?.takeUnless { it.dark } ?: white
    private var darkPaper = load("AwALegado.paper.dark")?.takeIf { it.dark } ?: night
    val automatic get() = manual == null
    fun current(dark: Boolean) = manual ?: if (dark) night else white
    fun opposite() = if (manual?.dark == true) lightPaper else darkPaper

    fun select(value: ReadingPaper?): Boolean {
        manual = value
        if (value != null) {
            if (value.dark) darkPaper = value else lightPaper = value
        }
        if (store == null || !store.IsSupported) return false
        return try {
            store.SetString("AwALegado.paper", value?.key ?: "auto")
            if (value != null) store.SetString(if (value.dark) "AwALegado.paper.dark" else "AwALegado.paper.light", value.key)
            store.Flush()
            true
        } catch (_: Exception) { false }
    }
}

internal fun UiScope.paperPicker(active: ReadingPaper, automatic: Boolean, landscape: Boolean,
                                 select: (ReadingPaper?) -> Unit) {
    fun UiScope.follow() {
        Button(action = { select(if (automatic) active else null) }) {
            HStack(4) {
                Icon(if (automatic) "check" else "monitor").size(14)
                Text("跟随外观").fontSize(13)
            }
        }.classes("paperAuto").pressed(automatic).id("paper-auto").accessibilityLabel("正文背景跟随外观")
    }
    fun UiScope.swatches() {
        HStack(4) {
            for (item in readingPapers) {
                val selected = active === item
                Button(action = { select(item) }) {
                    VStack(3) {
                        if (selected) Icon("check").size(18)
                        else Text("文").classes("serif").fontSize(16).height(18)
                        Text(item.name).fontSize(12)
                    }.css("align-items:center")
                }.expanded().classes(if (selected) "paperChip chosen" else "paperChip")
                    .css("background-color:${item.background};color:${item.ink}")
                    .pressed(selected).id("paper-${item.key}").accessibilityLabel("${item.name}背景")
            }
        }.fixed().fillWidth()
    }
    if (landscape) HStack(16) {
        VStack {
            Text("正文背景").classes("label")
            follow()
        }.fixed()
        VStack { swatches() }.expanded()
    }.fillWidth().fixed().css("align-items:center;margin-top:8px")
    else VStack {
        HStack {
            Text("正文背景").classes("label")
            Spacer()
            follow()
        }.fixed().fillWidth()
        swatches()
    }.fixed().fillWidth().css("margin-bottom:9px")
}
