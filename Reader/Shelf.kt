package awalegado

import AwAUI.Platform.KeyModifiers
import AwAUI.Platform.PhysicalKey
import AwAUI.UI.KeyEvent
import AwAUI.UI.Role
import Legado.Book
import Legado.Session
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

internal class ShelfModel(val viewport: Viewport) {
    val covers = ThumbnailList(true)
    val bookList = ref()
    var updates: UpdateDialog? = null
    var query by state("")
    var listing by state(false)
    var byName by state(false)
    var page by state(0)
    var category by state(0)
    var managing by state(false)
    var removing by state(0L)
    private var pinned by state(true)
    private var drawer by state(false)
    val compact get() = viewport.compact
    val overlay get() = !viewport.dockLibrary
    val available get() = viewport.width - if (sidebar && !overlay) viewport.libraryWidth else 0
    var sidebar: Boolean
        get() = if (overlay) drawer else pinned
        set(value) { if (overlay) drawer = value else pinned = value }
    val searchField = ref()
    val title get() = when (category) {
        1 -> "正在阅读"
        2 -> "未读图书"
        else -> "全部图书"
    }
    fun reset() {
        managing = false
        removing = 0
        query = ""
        page = 0
    }
    fun choose(group: Int) {
        drawer = false
        category = group
        reset()
    }
    fun focus() {
        if (overlay && drawer) {
            drawer = false
            searchField.Current?.Root?.RequestAfterLayout { searchField.Current?.Focus() }
        } else searchField.Current?.Focus()
    }
    fun navigateBack(): Boolean {
        when {
            removing != 0L -> removing = 0
            managing -> managing = false
            query.isNotEmpty() || searchField.Current?.IsFocused == true -> {
                if (query.isNotEmpty()) reset()
                searchField.Current?.Blur()
            }
            page > 0 -> page = 0
            category != 0 -> choose(0)
            else -> return false
        }
        return true
    }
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

private fun UiScope.libraryGroups(m: ShelfModel, sorted: Array<Book>, open: (Book) -> Unit) {
    val started = sorted.filter { it.Started && it.IsText }
    Text("资料库").classes("sidebarLabel").css("margin-top:19px;margin-bottom:7px").fixed()
    VStack(3) {
        navigation(m, 0, "library", "全部图书", sorted.size)
        navigation(m, 1, "book-open", "正在阅读", started.size)
        navigation(m, 2, "book", "未读图书", sorted.count { !it.Started })
    }.fixed()
    if (started.isNotEmpty()) {
        Text("最近阅读").classes("sidebarLabel").css("margin-top:25px;margin-bottom:7px").fixed()
        VStack(2) {
            for (book in started.take(5)) {
                Button(action = { if (m.overlay) m.sidebar = false; open(book) }) {
                    HStack(9) {
                        Icon("history").size(14)
                        Text(book.Name).expanded().single()
                    }.fillWidth()
                }.classes("nav").accessibilityLabel(book.Name)
            }
        }.css(if (m.compact) "flex-shrink:0" else "flex:1;overflow-y:auto;min-height:0")
    } else if (!m.compact) Spacer()
}

private fun UiScope.libraryAccount(m: ShelfModel, appearance: Appearance, connection: Session, logout: () -> Unit) {
    m.updates?.entry(this)
    HStack {
        Text("外观").classes("secondary")
        Spacer()
        appearancePicker(appearance)
    }.fixed().css("padding:13px 8px")
    VStack(8) {
        HStack(9) {
            Icon(if (connection.IsSample || connection.IsLocal) "book-open" else "server").size(15)
            Text(if (connection.IsSample) "试读模式" else connection.Label).single().expanded()
        }.classes("secondary").padding(horizontal=5)
        command(if (connection.IsSample) "plug" else "log-out",
            if (connection.IsLocal) "退出本地书架" else if (connection.IsSample) "连接服务器" else "断开连接", logout)
            .id("leave").classes("outline").height(if (m.compact) 48 else 32).fillWidth()
    }.fixed().css("padding:16px 5px 17px;border-top:1px solid var(--line)")
}

private fun UiScope.librarySidebar(
    m: ShelfModel, appearance: Appearance, connection: Session, sorted: Array<Book>,
    logout: () -> Unit, open: (Book) -> Unit
) {
    VStack {
        HStack {
            brand()
            if (m.overlay) {
                Spacer()
                symbol("x", "关闭资料库") { m.sidebar = false }.id("close-library")
            }
        }.height(55).padding(horizontal=9).fixed()
        if (m.compact) {
            ScrollView {
                libraryGroups(m, sorted, open)
                libraryAccount(m, appearance, connection, logout)
            }.expanded().css("min-height:0")
        } else {
            libraryGroups(m, sorted, open)
            libraryAccount(m, appearance, connection, logout)
        }
    }.css(if (m.overlay) "width:100%" else "width:${m.viewport.libraryWidth}px")
        .padding(horizontal=if (m.overlay) ((m.viewport.width - 510) / 2).coerceAtLeast(12) else 12)
        .classes(if (m.overlay) "sidebar panel" else "sidebar").id("library-sidebar")
        .key("library-sidebar")
        .configureElement { it.Role = Role.Navigation; it.AriaLabel = "资料库" }
}

private fun UiScope.search(m: ShelfModel, separate: Boolean) {
    HStack(7) {
        Icon("search").size(if (m.compact) 18 else 14)
        TextField("搜索书名或作者", m.query) { m.query = it; m.page = 0 }
            .ref(m.searchField).expanded().id("search").accessibilityLabel("搜索书名或作者")
        if (m.query.isNotEmpty()) symbol("x", "清除搜索") { m.reset(); m.focus() }
            .size(if (m.compact) 44 else 28).id("clear")
    }.classes("field search").css("padding-right:3px")
        .css(if (separate) "margin:4px 16px 0" else if (m.viewport.width < 950) "width:175px" else "width:215px")
}

private fun UiScope.libraryToolbar(m: ShelfModel, connection: Session, reload: () -> Unit,
                                   local: () -> Unit, importBook: () -> Unit) {
    val separate = m.available < 530
    HStack(if (m.compact) 4 else 9) {
        symbol(if (m.overlay) "menu" else "panel-left", if (m.sidebar) "隐藏侧栏" else "显示侧栏") { m.sidebar = !m.sidebar }
            .id("toggle-sidebar").pressed(m.sidebar)
        Text(if (connection.IsLocal && m.category == 0) "本地书架" else m.title).classes("titlebar").single()
        Spacer()
        if (connection.IsLocal) command("plus", "导入", importBook).id("import-book")
        else {
            symbol("library", "本地书架", local).id("local")
            if (!connection.IsSample) symbol("refresh-cw", "刷新书架", reload).id("refresh")
        }
        if (!separate) search(m, false)
        HStack(2) {
            Button(action = { m.listing = false }) { Icon("layout-grid").size(15) }
                .segment(!m.listing).id("grid").accessibilityLabel("网格视图")
            Button(action = { m.listing = true }) { Icon("list").size(16) }
                .segment(m.listing).id("list").accessibilityLabel("列表视图")
        }.classes("segments").accessibilityLabel("书架显示方式")
    }.toolbar("书架工具").css(if (separate) "border:none;padding-right:16px" else "")
    if (separate) search(m, true)
}

private fun UiScope.featured(book: Book, sample: Boolean, m: ShelfModel, open: (Book) -> Unit) {
    val compact = m.compact
    if (m.viewport.height < 460) {
        HStack(10) {
            VStack(4) {
                Text(book.Name).classes("serif").fontSize(18).bold().single()
                Text(book.DurChapterTitle.orEmpty().ifBlank { book.Author.orEmpty() }).single().classes("hint")
            }.expanded().css("min-width:0")
            Button(if (book.Started) "继续阅读" else "开始阅读") { open(book) }
                .classes("primary").id("continue").accessibilityLabel("阅读《${book.Name}》")
        }.classes("plate").padding(14).fixed().fillWidth()
        return
    }
    ZStack(Alignment.end) {
        landscape((m.available * 62 / 100).coerceIn(174, 430))
        VStack {
            HStack(6) {
                Icon(if (book.Started) "history" else "book-open").size(14)
                Text(if (book.Started) "最近阅读" else if (sample) "推荐试读" else "开始阅读")
            }.classes("hint")
            Text(book.Name).classes("serif").fontSize(if (compact) 22 else 24).bold().single().css("margin-top:6px")
            val subtitle = book.DurChapterTitle.orEmpty().ifBlank { "共 ${book.TotalChapterNum} 章" }
            Text(if (compact && book.Started) subtitle else listOf(book.Author.orEmpty(), subtitle).filter { it.isNotBlank() }.joinToString("  ·  "))
                .classes("secondary").single().css("margin-top:4px")
            HStack(13) {
                Button(action = { open(book) }) {
                    HStack(7) { Text(if (book.Started) "继续阅读" else "开始阅读"); Icon("arrow-right").size(14) }
                }.classes("primary").height(if (compact) 44 else 31).id("continue").accessibilityLabel("阅读《${book.Name}》")
                if (book.Started && !compact) Text("已读 ${book.Percent}%").classes("hint")
            }.css(if (compact) "margin-top:10px" else "margin-top:15px")
        }.fillWidth().css(if (compact) "padding-left:17px;padding-right:37%" else "padding-left:23px;padding-right:53%")
    }.height(if (compact) 160 else 166).fillWidth().css("background-color:var(--soft);overflow:hidden;border-radius:11px").fixed()
}

private fun UiScope.tile(book: Book, width: Int, compact: Boolean, covers: ThumbnailList, open: (Book) -> Unit) {
    Button(action = { open(book) }) {
        VStack {
            jacket(book, covers, width)
            Text(book.Name).fontSize(14).css("font-weight:600;width:100%;margin-top:11px").single()
            val meta = if (!book.IsText) "非文字书" else if (book.Started) "已读 ${book.Percent}%" else "共 ${book.TotalChapterNum} 章"
            Text(if (compact) (if (book.Started) meta else book.Author.orEmpty().ifBlank { meta })
                else listOf(book.Author.orEmpty(), meta).filter { it.isNotBlank() }.joinToString(" · "))
                .single().classes("hint").css("width:100%;margin-top:3px")
        }.width(width)
    }.id("book-${book.Id}").key(book.Id).accessibilityLabel(book.Name).fillWidth().classes("tile")
        .height(if (compact) width * 17 / 12 + 56 else 233)
}

private fun UiScope.row(book: Book, compact: Boolean, covers: ThumbnailList, open: (Book) -> Unit) {
    val chapter = book.DurChapterTitle.orEmpty().ifBlank { "共 ${book.TotalChapterNum} 章" }
    Button(action = { open(book) }) {
        HStack(if (compact) 10 else 14) {
            jacket(book, covers, if (compact) 42 else 26, true)
            VStack(3) {
                Text(book.Name).fontSize(if (compact) 16 else 14).bold().single()
                val author = book.Author.orEmpty().ifBlank { book.OriginName.orEmpty() }
                if (compact) Text(listOf(author, chapter).filter { it.isNotBlank() }.joinToString(" · ")).classes("hint").single()
                else if (author.isNotBlank()) Text(author).classes("hint").single()
            }.expanded().css("min-width:0")
            if (!compact) Text(chapter).classes("secondary").single().expanded()
            Text(if (!book.IsText) "非文字书" else if (book.Started) "${book.Percent}%" else "未读")
                .width(56).classes("secondary").css("text-align:right")
            Icon("chevron-right").size(14).classes("muted")
        }.fillWidth()
    }.classes("row").fillWidth().id("book-${book.Id}").key(book.Id).accessibilityLabel(book.Name)
}

internal fun UiScope.library(
    appearance: Appearance, m: ShelfModel, connection: Session, books: Array<Book>, busy: String, error: String,
    reload: () -> Unit, cancel: () -> Unit, logout: () -> Unit, open: (Book) -> Unit,
    local: () -> Unit, importBook: () -> Unit, remove: (Book) -> Unit
) {
    val query = m.query.trim()
    val recent = Book.Order(books, false)
    val list = (if (m.byName) Book.Order(books, true) else recent).filter {
        val group = when (m.category) { 1 -> it.Started && it.IsText; 2 -> !it.Started; else -> true }
        group && (query.isEmpty() || it.Name.contains(query, ignoreCase = true) || it.Author.orEmpty().contains(query, ignoreCase = true))
    }
    val count = list.size
    val compact = m.compact
    val drawer = m.overlay && m.sidebar
    val width = m.available.coerceAtMost(1500)
    val gutter = (width / 32).coerceIn(16, 32)
    val gap = if (compact) 14 else 4
    val columns = when {
        width < 348 -> 2
        width < 480 -> 3
        else -> ((width - 2 * gutter) / 136).coerceIn(4, 10)
    }
    val coverWidth = if (compact) ((width - gutter * 2 - 4 - (columns - 1) * gap) / columns).coerceIn(72, 136) else 112
    val limit = 36
    val last = ((count - 1) / limit).coerceAtLeast(0)
    val index = m.page.coerceIn(0, last)
    val visible = list.drop(index * limit).take(limit)
    HStack {
        if (!m.overlay && m.sidebar) librarySidebar(m, appearance, connection, recent, logout, open)
        VStack {
            VStack {
                libraryToolbar(m, connection, reload, local, importBook)
                if (busy.isNotEmpty() || error.isNotEmpty()) HStack(10) {
                    Icon(if (busy.isNotEmpty()) "clock" else "circle-alert").size(15)
                    Text(busy.ifEmpty { error }).single().expanded().id("notice")
                    Button(if (busy.isNotEmpty()) "取消" else "关闭", cancel).classes("command")
                }.fixed().padding(horizontal=if (compact) 12 else 22).height(if (compact) 48 else 40).classes("notice")
                ScrollView {
                    VStack {
                        if (query.isEmpty() && index == 0 && m.category == 0 && !m.managing) {
                            val pick = recent.firstOrNull { it.IsText && it.Started } ?: recent.firstOrNull { it.IsText }
                            if (pick != null) {
                                featured(pick, connection.IsSample, m, open)
                                VStack {}.height(if (compact) 10 else 22).fixed()
                            }
                        }
                        HStack(8) {
                            Text(if (query.isEmpty()) "我的书架" else "搜索结果").classes("heading").id("shelf")
                            Text("$count 本").classes("hint")
                            Spacer()
                            if (connection.IsLocal && books.isNotEmpty()) Button(if (m.managing) "完成" else "管理") {
                                m.managing = !m.managing
                                m.removing = 0
                            }.classes("link").id("manage-local")
                            if (!m.managing) command(if (m.byName) "arrow-down-a-z" else "arrow-down-wide-narrow",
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
                                    connection.IsLocal -> {
                                        Text("支持 TXT、EPUB 和 Markdown，保存在本机。").classes("note")
                                        command("plus", "导入图书", importBook).classes("primary").id("import-first")
                                    }
                                    else -> {
                                        Text("在 Legado Web 上添加书籍后，刷新这里的书架。").classes("note")
                                        command("refresh-cw", "刷新书架", reload)
                                    }
                                }
                            }.css("align-items:center;margin-top:95px")
                        } else if (m.managing && connection.IsLocal) {
                            Text("仅移除本机副本和阅读进度，保留笔记与书签。").classes("note").fixed()
                            for (book in visible) HStack(7) {
                                Text(book.Name).single().expanded()
                                if (m.removing == book.Id) {
                                    Button("取消") { m.removing = 0 }.classes("command")
                                    Button("确认移除") { remove(book) }.classes("outline").id("confirm-remove")
                                } else symbol("trash-2", "移除《${book.Name}》") { m.removing = book.Id }
                            }.key(book.Id).fillWidth().fixed().css("padding:8px 0;border-bottom:1px solid var(--line)")
                        } else if (m.listing) {
                            VStack(spacing=2) { for (book in visible) row(book, compact, m.covers, open) }.fixed()
                        } else {
                            Grid(columns=columns, spacing=gap) { for (book in visible) tile(book, coverWidth, compact, m.covers, open) }.fixed()
                        }
                        if (last > 0) {
                            HStack(16) {
                                symbol("chevron-left", "上一页") { m.page = index - 1 }.disabled { index == 0 }
                                Text("${index+1} / ${last+1}").classes("secondary")
                                symbol("chevron-right", "下一页") { m.page = index + 1 }.disabled { index == last }
                            }.fixed().css("justify-content:center;margin-top:16px")
                        }
                    }.fillWidth().fixed().css("padding:${gutter}px ${gutter}px 26px;max-width:1500px")
                }.expanded().ref(m.bookList).key("books-${m.category}-$index-${m.listing}-$query").css("min-height:0;align-items:center")
            }.expanded().fillWidth().css("min-height:0").covered(drawer)
            if (drawer) librarySidebar(m, appearance, connection, recent, logout, open)
        }.key("shelf-content").expanded().fillHeight().css("min-width:0;position:relative")
    }.screen(appearance, m.viewport)
}
