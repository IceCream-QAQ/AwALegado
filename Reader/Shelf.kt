package awalegado

import AwAUI.Platform.KeyModifiers
import AwAUI.Platform.PhysicalKey
import AwAUI.UI.KeyEvent
import AwAUI.UI.Role
import Legado.Book
import Legado.Session
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

internal class ShelfModel {
    var query by state("")
    var listing by state(false)
    var byName by state(false)
    var page by state(0)
    var category by state(0)
    var sidebar by state(true)
    var windowWidth by state(1120)
    val searchField = ref()
    val title get() = when (category) {
        1 -> "正在阅读"
        2 -> "未读图书"
        else -> "全部图书"
    }
    fun reset() {
        query = ""
        page = 0
    }
    fun choose(group: Int) {
        category = group
        reset()
    }
    fun focus() { searchField.Current?.Focus() }
    fun shortcut(e: KeyEvent, reload: () -> Unit) {
        if (e.IsComposing) return
        if (e.HasPrimaryModifier) {
            when (e.PhysicalKey) {
                PhysicalKey.KeyF -> focus()
                PhysicalKey.KeyR -> reload()
                PhysicalKey.Digit1 -> listing = false
                PhysicalKey.Digit2 -> listing = true
                PhysicalKey.KeyS -> if ((e.Modifiers and KeyModifiers.Control) != KeyModifiers.None) sidebar = !sidebar else return
                else -> return
            }
        } else if (e.Key == "Escape" && searchField.Current?.IsFocused == true) {
            if (query.isNotEmpty()) reset() else searchField.Current?.Blur()
        } else return
        e.PreventDefault()
    }
}

private fun UiScope.navigation(m: ShelfModel, index: Int, icon: String, name: String, count: Int) {
    val selected = m.category == index
    Button(action = { m.choose(index) }) {
        HStack(9) {
            Icon(icon).size(16)
            Text(name)
            Spacer()
            Text("$count").classes("hint")
        }.fillWidth()
    }.classes(if (selected) "nav current" else "nav").id("library-$index")
        .accessibilityLabel("$name，$count 本").pressed(selected)
}

private fun UiScope.librarySidebar(
    m: ShelfModel, appearance: Appearance, connection: Session, sorted: Array<Book>,
    logout: () -> Unit, open: (Book) -> Unit
) {
    val started = sorted.filter { it.Started && it.IsText }
    VStack {
        HStack { brand() }.height(55).padding(horizontal=9).fixed()
        Text("资料库").classes("sidebarLabel").css("margin-top:19px;margin-bottom:7px").fixed()
        VStack(3) {
            navigation(m, 0, "library", "全部图书", sorted.size)
            navigation(m, 1, "book-open", "正在阅读", started.size)
            navigation(m, 2, "book", "未读图书", sorted.count { !it.Started })
        }.fixed()
        if (started.isNotEmpty()) {
            Text("最近阅读").classes("sidebarLabel").css("margin-top:25px;margin-bottom:7px").fixed()
            ScrollView(spacing = 2) {
                for (book in started.take(5)) {
                    Button(action = { open(book) }) {
                        HStack(9) {
                            Icon("history").size(14)
                            Text(book.Name).expanded().single()
                        }.fillWidth()
                    }.classes("nav").accessibilityLabel(book.Name)
                }
            }.expanded().css("min-height:0")
        } else Spacer()
        HStack {
            Text("外观").classes("secondary")
            Spacer()
            appearancePicker(appearance)
        }.fixed().css("padding:13px 8px")
        VStack(8) {
            HStack(9) {
                Icon(if (connection.IsSample) "book-open" else "server").size(15)
                Text(if (connection.IsSample) "试读模式" else connection.Label).single().expanded()
            }.classes("secondary").padding(horizontal=5)
            command(if (connection.IsSample) "plug" else "log-out",
                if (connection.IsSample) "连接服务器" else "断开连接", logout)
                .id("leave").classes("outline").height(32).fillWidth()
        }.fixed().css("padding:16px 5px 17px;border-top:1px solid var(--line)")
    }.width(208).padding(horizontal=12).classes("sidebar").id("library-sidebar")
        .configureElement { it.Role = Role.Navigation; it.AriaLabel = "资料库" }
}

private fun UiScope.libraryToolbar(m: ShelfModel, connection: Session, reload: () -> Unit) {
    HStack(9) {
        symbol("panel-left", if (m.sidebar) "隐藏侧栏" else "显示侧栏") { m.sidebar = !m.sidebar }
            .id("toggle-sidebar").pressed(m.sidebar)
        Text(m.title).classes("titlebar")
        Spacer()
        if (!connection.IsSample) symbol("refresh-cw", "刷新书架", reload).id("refresh")
        HStack(7) {
            Icon("search").size(14)
            TextField("搜索书名或作者", m.query) { m.query = it; m.page = 0 }
                .ref(m.searchField).expanded().id("search").accessibilityLabel("搜索书名或作者")
            if (m.query.isNotEmpty()) symbol("x", "清除搜索") { m.reset(); m.focus() }.size(28).id("clear")
        }.classes("field search").css("padding-right:3px").width(if (m.windowWidth < 950) 175 else 215)
        HStack(2) {
            Button(action = { m.listing = false }) { Icon("layout-grid").size(15) }
                .segment(!m.listing).id("grid").accessibilityLabel("网格视图")
            Button(action = { m.listing = true }) { Icon("list").size(16) }
                .segment(m.listing).id("list").accessibilityLabel("列表视图")
        }.classes("segments").accessibilityLabel("书架显示方式")
    }.toolbar("书架工具")
}

private fun UiScope.featured(book: Book, sample: Boolean, open: (Book) -> Unit) {
    ZStack(Alignment.end) {
        landscape()
        VStack {
            HStack(6) {
                Icon(if (book.Started) "history" else "book-open").size(14)
                Text(if (book.Started) "最近阅读" else if (sample) "推荐试读" else "开始阅读")
            }.classes("hint")
            Text(book.Name).classes("serif").fontSize(24).bold().single().css("margin-top:6px")
            val subtitle = book.DurChapterTitle.orEmpty().ifBlank { "共 ${book.TotalChapterNum} 章" }
            Text(listOf(book.Author, subtitle).filter { it.isNotBlank() }.joinToString("  ·  "))
                .classes("secondary").single().css("margin-top:4px")
            HStack(13) {
                Button(action = { open(book) }) {
                    HStack(7) { Text(if (book.Started) "继续阅读" else "开始阅读"); Icon("arrow-right").size(14) }
                }.classes("primary").height(31).id("continue").accessibilityLabel("阅读《${book.Name}》")
                if (book.Started) Text("已读 ${book.Percent}%").classes("hint")
            }.css("margin-top:15px")
        }.fillWidth().css("padding-left:23px;padding-right:53%")
    }.height(166).fillWidth().css("background-color:var(--soft);overflow:hidden;border-radius:11px").fixed()
}

private fun UiScope.tile(book: Book, open: (Book) -> Unit) {
    Button(action = { open(book) }) {
        VStack {
            jacket(book.Id, book.Name)
            Text(book.Name).fontSize(14).css("font-weight:600;width:100%;margin-top:11px").single()
            val meta = if (!book.IsText) "非文字书" else if (book.Started) "已读 ${book.Percent}%" else "共 ${book.TotalChapterNum} 章"
            Text(listOf(book.Author, meta).filter { it.isNotBlank() }.joinToString(" · "))
                .single().classes("hint").css("width:100%;margin-top:3px")
        }.width(112)
    }.id("book-${book.Id}").key(book.Id).accessibilityLabel(book.Name).fillWidth().classes("tile")
}

private fun UiScope.row(book: Book, open: (Book) -> Unit) {
    Button(action = { open(book) }) {
        HStack(14) {
            jacket(book.Id, book.Name, true)
            VStack(3) {
                Text(book.Name).fontSize(14).bold().single()
                val author = book.Author.ifBlank { book.OriginName }
                if (author.isNotBlank()) Text(author).classes("hint").single()
            }.expanded().css("min-width:0")
            Text(book.DurChapterTitle.orEmpty().ifBlank { "共 ${book.TotalChapterNum} 章" })
                .classes("secondary").single().expanded()
            Text(if (!book.IsText) "非文字书" else if (book.Started) "${book.Percent}%" else "未读")
                .width(56).classes("secondary").css("text-align:right")
            Icon("chevron-right").size(14).classes("muted")
        }.fillWidth()
    }.classes("row").fillWidth().id("book-${book.Id}").key(book.Id).accessibilityLabel(book.Name)
}

internal fun UiScope.library(
    appearance: Appearance, m: ShelfModel, connection: Session, books: Array<Book>, busy: String, error: String,
    reload: () -> Unit, cancel: () -> Unit, logout: () -> Unit, open: (Book) -> Unit
) {
    val query = m.query.trim()
    val recent = Book.Order(books, false)
    val list = (if (m.byName) Book.Order(books, true) else recent).filter {
        val group = when (m.category) { 1 -> it.Started && it.IsText; 2 -> !it.Started; else -> true }
        group && (query.isEmpty() || it.Name.contains(query, ignoreCase = true) || it.Author.contains(query, ignoreCase = true))
    }
    val count = list.size
    val columns = ((m.windowWidth - (if (m.sidebar) 208 else 0) - 48) / 138).coerceIn(4, 8)
    val limit = 36
    val last = ((count - 1) / limit).coerceAtLeast(0)
    val index = m.page.coerceIn(0, last)
    val visible = list.drop(index * limit).take(limit)
    HStack {
        if (m.sidebar) librarySidebar(m, appearance, connection, recent, logout, open)
        VStack {
            libraryToolbar(m, connection, reload)
            if (busy.isNotEmpty() || error.isNotEmpty()) HStack(10) {
                Icon(if (busy.isNotEmpty()) "clock" else "circle-alert").size(15)
                Text(busy.ifEmpty { error }).single().expanded().id("notice")
                Button(if (busy.isNotEmpty()) "取消" else "关闭", cancel).classes("command")
            }.fixed().padding(horizontal=22).height(40).classes("notice")
            ScrollView {
                VStack {
                    if (query.isEmpty() && index == 0 && m.category == 0) {
                        val pick = recent.firstOrNull { it.IsText && it.Started } ?: recent.firstOrNull { it.IsText }
                        if (pick != null) {
                            featured(pick, connection.IsSample, open)
                            VStack {}.height(22).fixed()
                        }
                    }
                    HStack(8) {
                        Text(if (query.isEmpty()) "我的书架" else "搜索结果").classes("heading").id("shelf")
                        Text("$count 本").classes("hint")
                        Spacer()
                        command(if (m.byName) "arrow-down-a-z" else "arrow-down-wide-narrow",
                            if (m.byName) "按书名" else "最近阅读") { m.byName = !m.byName; m.page = 0 }
                            .id("sort").accessibilityLabel(if (m.byName) "改按最近阅读排序" else "改按书名排序")
                    }.fixed().css("margin-bottom:9px")
                    if (visible.isEmpty()) {
                        VStack(10) {
                            Icon(if (query.isEmpty()) "library" else "search").size(30).classes("muted")
                            Text(when {
                                query.isNotEmpty() -> "没有找到匹配的书"
                                m.category == 1 -> "还没有开始阅读"
                                m.category == 2 -> "没有未读的书"
                                else -> "书架还是空的"
                            }).classes("heading")
                            when {
                                query.isNotEmpty() -> Button("清除搜索") { m.reset() }.classes("outline").id("reset")
                                m.category != 0 -> Button("查看全部图书") { m.choose(0) }.classes("outline")
                                else -> {
                                    Text("在 Legado Web 上添加书籍后，刷新这里的书架。").classes("note")
                                    command("refresh-cw", "刷新书架", reload)
                                }
                            }
                        }.css("align-items:center;margin-top:95px")
                    } else if (m.listing) {
                        VStack(spacing=2) { for (book in visible) row(book, open) }.fixed()
                    } else {
                        Grid(columns=columns, spacing=4) { for (book in visible) tile(book, open) }.fixed()
                    }
                    if (last > 0) {
                        HStack(16) {
                            symbol("chevron-left", "上一页") { m.page = index - 1 }.disabled { index == 0 }
                            Text("${index+1} / ${last+1}").classes("secondary")
                            symbol("chevron-right", "下一页") { m.page = index + 1 }.disabled { index == last }
                        }.fixed().css("justify-content:center;margin-top:16px")
                    }
                }.fillWidth().fixed().css("padding:24px;max-width:1240px")
            }.expanded().key("books-${m.category}-$index-${m.listing}-$query").css("min-height:0;align-items:center")
        }.expanded().fillHeight().css("min-width:0")
    }.classes(appearance.classes)
}
