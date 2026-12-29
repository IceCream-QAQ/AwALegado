package awalegado

import AwAUI.UI.Role
import Legado.*
import System.Exception
import System.Linq.Enumerable
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

internal class NotebookPanel(
    private val book: Book, private val sync: NotebookSync, private val redraw: () -> Unit,
    private val location: () -> MarkText, private val jump: (Mark) -> Unit
) {
    private var all by state(emptyList<Mark>())
    private var opened by state(false)
    private var tab by state(0)
    private var page by state(0)
    private var editing by state<MarkText?>(null)
    private var original: Mark? = null
    private var highlight = false
    private var note by state("")
    private var style by state("")
    private var deleting by state("")
    private var message by state("")
    private var syncLabel by state(if (sync.Enabled) "等待同步" else "保存在本机")
    val visible get() = opened
    val marks get() = all

    fun attach() {
        reload()
        sync.Observe(book) {
            syncLabel = it
            if (it != "正在同步") reload()
        }
    }
    fun close() { sync.Observe(null, null) }

    private fun reload() {
        try { show(sync.Local.Read(book.Id)) }
        catch (_: Exception) { message = "无法读取本地笔记，请检查存储空间。" }
    }

    private fun show(data: Notebook) {
        // As for Book.Order, use closed generic methods under NativeAOT.
        val visible = System.Collections.Generic.List<Mark>()
        for (item in data.Items) if (!item.Deleted) visible.Add(item)
        val sorted = Enumerable.OrderBy<Mark, Long>(visible, {
            it.Value.ChapterIndex.toLong() * 4294967296L + it.Value.ChapterPos
        })
        all = Enumerable.ToArray<Mark>(sorted).toList()
        redraw()
    }

    fun open() {
        opened = true
        deleting = ""
        message = ""
        reload()
        sync.Refresh(book)
    }

    fun back() {
        when {
            deleting.isNotEmpty() -> deleting = ""
            editing != null -> editing = null
            else -> opened = false
        }
        message = ""
    }

    private fun write(operation: () -> Notebook) {
        try {
            show(operation())
            message = ""
            editing = null
            deleting = ""
            if (sync.Enabled) syncLabel = "待同步"
            sync.Refresh(book)
        } catch (ex: Exception) {
            message = if (ex is ReaderError) ex.Message else "未能保存到本机，请检查存储空间后重试。"
            opened = true
        }
    }

    private fun edit(value: MarkText, line: Boolean, item: Mark? = null) {
        opened = true
        deleting = ""
        message = ""
        original = item
        highlight = line
        note = value.Note
        style = value.Style
        editing = value
    }

    fun selected(value: MarkText, action: String) {
        if (value.BookText.length > 2000) {
            opened = true
            message = "一次最多摘录 2000 字，请缩短选区。"
            return
        }
        if (action == "note") edit(value, true)
        else write { sync.Local.Save(book, action == "highlight", value) }
    }

    fun actions(scope: UiScope, chosen: (String) -> Unit) = with(scope) {
        HStack(2) {
            command("highlighter", "划线") { chosen("highlight") }.id("mark-text")
            command("notebook-pen", "笔记") { chosen("note") }.id("note-text")
            command("bookmark", "书签") { chosen("bookmark") }.id("bookmark-text")
            symbol("x", "取消选择") { chosen("") }.id("clear-selection")
        }.classes("settingsPanel markActions").key("selection-tools").id("selection-tools")
            .configureElement { it.OnPointerDownCapture = { e -> e.PreventDefault() } }
    }

    private fun UiScope.editor(value: MarkText) {
        HStack {
            Text(if (highlight) "划线笔记" else "书签备注").classes("heading").expanded()
            symbol("x", "取消编辑") { back() }.id("cancel-note")
        }.fillWidth().fixed()
        Text(value.ChapterName).classes("hint").single().fixed()
        if (value.BookText.isNotEmpty()) Text(value.BookText.take(160)).classes("excerpt").fixed()
        if (highlight) HStack(8) {
            Text("颜色").classes("label")
            for ((index, ink) in inks.withIndex()) {
                Button(action = { style = ink.style }) {
                    if (style == ink.style) Icon("check").size(16)
                }.size(36).pressed(style == ink.style).accessibilityLabel(ink.name).id("ink-$index")
                    .css("border-radius:18px;color:#171717;background-color:#" + ink.rgb.toString(16))
            }
        }.fillWidth().fixed().css("margin-top:8px")
        TextEditor("写下想法…", ::note).id("note-input").accessibilityLabel("笔记内容")
            .classes("noteEditor").fixed().fillWidth()
        HStack(8) {
            Text("${note.length} / 2000").classes("hint").expanded()
            Button("取消") { back() }.classes("quiet command")
            Button("保存") {
                val draft = value.edited(note, style)
                write { sync.Local.Save(book, highlight, draft, original) }
            }.classes("primary").id("save-note").disabled { note.length > 2000 }
        }.fixed().fillWidth()
    }

    private fun UiScope.record(item: Mark, i: Int) {
        val v = item.Value
        VStack(5) {
            HStack {
                Icon(if (item.Highlight) "highlighter" else "bookmark").size(14)
                Text(v.ChapterName.ifEmpty { "第 ${v.ChapterIndex + 1} 章" }).classes("label").single().expanded()
                if (item.Conflict) Text("冲突副本").classes("hint")
                else if (sync.Enabled && item.pending()) Text("待同步").classes("hint")
            }.fillWidth().fixed().css("gap:7px")
            if (v.BookText.isNotEmpty()) Text(v.BookText.take(160)).classes("excerpt").fixed()
            if (v.Note.isNotEmpty()) Text(v.Note).classes("noteText").fixed()
            if (item.Conflict) Text("已保留改动。编辑并保存可重新同步。").classes("hint").fixed()
            HStack(6) {
                if (deleting == item.Id) {
                    Text("确定删除？").classes("secondary").expanded()
                    Button("取消") { deleting = "" }.classes("command")
                    Button("删除") { write { sync.Local.Delete(book, item) } }
                        .classes("outline").id("confirm-delete")
                } else {
                    Button("定位") { opened = false; jump(item) }.classes("link").id("locate-mark-$i")
                    Spacer()
                    symbol("pencil", "编辑笔记") { edit(v, item.Highlight, item) }.id("edit-mark-$i")
                    symbol("trash-2", "删除记录") { deleting = item.Id }.id("delete-mark-$i")
                }
            }.fillWidth().fixed()
        }.key(item.Id).classes("markRow").id("mark-$i").fillWidth().fixed()
    }

    private fun UiScope.library() {
        HStack {
            Text("书签与笔记").classes("heading").expanded()
            if (sync.Enabled) symbol("refresh-cw", "立即同步") { sync.Retry(book) }.id("sync-marks")
            symbol("x", "关闭书签与笔记") { back() }.id("close-marks")
        }.fixed().fillWidth()
        Text(syncLabel).classes("hint").id("marks-status").fixed()
        HStack(8) {
            Button(action = {
                val pos = location()
                write { sync.Local.Save(book, false, pos) }
                tab = 1
                page = 0
            }) { HStack(5) { Icon("bookmark-plus").size(15); Text("添加书签") } }
                .classes("primary").expanded().id("add-bookmark")
            Button("写笔记") { edit(location(), false) }.classes("outline").expanded().id("add-note")
        }.fillWidth().fixed().css("margin:14px 0 10px")
        HStack(2) {
            for ((i, title) in listOf("全部", "书签", "划线", "笔记").withIndex()) {
                Button(title) { tab = i; page = 0; deleting = "" }.segment(tab == i).expanded().id("marks-tab-$i")
            }
        }.classes("segments").fillWidth().fixed()
        val filtered = all.filter { when (tab) {
            1 -> !it.Highlight
            2 -> it.Highlight
            3 -> it.Value.Note.isNotBlank()
            else -> true
        } }
        val last = ((filtered.size - 1) / 20).coerceAtLeast(0)
        val index = page.coerceAtMost(last)
        if (filtered.isEmpty()) VStack(8) {
            Icon("notebook-pen").size(25).classes("muted")
            Text("选中正文即可划线或写笔记").classes("note")
        }.fillWidth().fixed().css("align-items:center;padding:36px 0")
        for ((i, item) in filtered.drop(index * 20).take(20).withIndex()) record(item, i)
        if (last > 0) HStack {
            symbol("chevron-left", "上一页") { page = index - 1 }.disabled { index == 0 }
            Spacer()
            Text("${index + 1} / ${last + 1}").classes("hint")
            Spacer()
            symbol("chevron-right", "下一页") { page = index + 1 }.disabled { index == last }
        }.fillWidth().fixed()
    }

    fun panel(scope: UiScope, viewport: Viewport) = with(scope) {
        val narrow = viewport.compact
        VStack {
            Button("") { back() }.id("dismiss-marks").classes("reviewScrim")
                .css("left:0;top:0;width:100%;height:100%;z-index:0").accessibilityLabel("返回阅读")
            ScrollView {
                if (message.isNotBlank()) Text(message).classes("notice").fixed().css("padding:8px")
                val draft = editing
                if (draft == null) library() else editor(draft)
            }.key(if (editing == null) "marks-$tab-$page" else "edit").id("marks-panel").classes("settingsPanel")
                .fillWidth().fixed().css("max-width:426px;padding:12px 16px 16px;max-height:100%;height:${if (narrow) 76 else 92}%")
                .css(if (editing != null) "max-height:420px;flex-shrink:1" else "")
                .configureElement { it.Role = Role.Dialog; it.AriaLabel = "书签与笔记" }
        }.key("notebook").css("position:absolute;top:0;left:0;z-index:6;padding:8px").fillWidth().fillHeight()
            .css(if (narrow) "align-items:center;justify-content:flex-end" else "align-items:flex-end")
    }
}
