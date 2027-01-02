package awalegado

import AwAUI.Platform.KeyModifiers
import AwAUI.Platform.PhysicalKey
import AwAUI.UI.KeyEvent
import AwAUI.UI.Role
import Legado.Book
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

internal class ShelfModel(val viewport: Viewport) {
    val local = LibraryProvider("local")
    var providers by state(listOf(local))
    var selected by state<LibraryProvider?>(null)
    var notes by state(emptyList<ShelfEntry>())
    var readingNotes by state(false)
    fun sources(): List<LibraryProvider> {
        val source = selected
        return if (source == null) providers.filter { !it.sample } else listOf(source)
    }
    fun label(source: LibraryProvider): String {
        if (!source.remote) return source.title
        val peers = providers.filter { it.remote && it.title == source.title }
        if (peers.size <= 1) return source.title
        return "${peers.indexOf(source) + 1} · ${source.title}"
    }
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
        1 -> "最近阅读"
        2 -> "未读图书"
        3 -> "已读完"
        4 -> "书签与笔记"
        else -> selected?.let { label(it) } ?: "全部图书"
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
    // A drawer opened on the cover screen can be dormant while docked.
    // Forget it when editing starts so the IME cannot bring it back over the field.
    fun onSearchFocus() { drawer = false }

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

private fun UiScope.navigation(home: Home, m: ShelfModel, index: Int, icon: String, name: String, count: Int) {
    val demo = m.selected?.takeIf { it.sample }
    val selected = (m.selected == null || demo != null) && m.category == index
    Button(action = { home.select(demo, index) }) {
        HStack(10) {
            Icon(icon).size(16)
            Text(name).expanded().single()
            if (count > 0) Text("$count").classes("hint")
        }.fillWidth()
    }.classes(if (selected) "nav current" else "nav").id("library-$index")
        .accessibilityLabel(name).pressed(selected)
}

private fun UiScope.librarySidebar(home: Home, m: ShelfModel, books: List<ShelfEntry>) {
    val demo = m.selected?.sample == true
    VStack {
        HStack {
            brand()
            if (m.overlay) {
                Spacer()
                symbol("x", "关闭资料库") { m.sidebar = false }.id("close-library")
            }
        }.height(57).padding(horizontal=9).fixed()
        ScrollView {
            VStack(3) {
                Text(if (demo) "试读书架" else "资料库").classes("sidebarLabel").css("margin:17px 9px 7px")
                navigation(home, m, 0, "library", "全部图书", books.size)
                navigation(home, m, 1, "history", "最近阅读", books.count { it.book.Started || it.finished })
                navigation(home, m, 2, "book", "未读图书", books.count { !it.book.Started && !it.finished })
                navigation(home, m, 3, "circle-check", "已读完", books.count { it.finished })
                navigation(home, m, 4, "bookmark", "书签与笔记", 0)
                if (demo) command("arrow-left", "返回我的书架") { home.select(null) }.id("exit-sample")
                    .classes("outline").fillWidth().css("margin-top:16px")
                else {
                    Text("书架").classes("sidebarLabel").css("margin:23px 9px 7px")
                    for (source in m.providers) {
                        if (source.sample) continue
                        val title = m.label(source)
                        val selected = source === m.selected
                        HStack {
                            Button(action = { home.select(source) }) {
                                HStack(9) {
                                    Icon(if (source.local) "hard-drive" else if (source.error.isNotBlank()) "circle-alert" else "server").size(16)
                                    Text(title).expanded().single()
                                    if (source.loading) Icon("clock").size(13)
                                    else if (source.books.isNotEmpty()) Text(source.books.size.toString()).classes("hint")
                                }.fillWidth()
                            }.classes(if (selected) "nav current" else "nav").expanded().css("min-width:0")
                                .id("source-${source.key}").pressed(selected).accessibilityLabel(title)
                            if (source.remote) symbol("ellipsis", "管理$title") { home.showPanel("manage", source) }
                                .id("manage-${source.key}")
                        }.fixed().key(source.key).fillWidth()
                    }
                    command("plus", "添加书架") { home.showPanel("add") }.classes("nav sideAction").id("add-library")
                }
            }.fillWidth().fixed().css("padding-bottom:16px")
        }.expanded().css("min-height:0")
        VStack {
            command("settings", "设置") { home.showPanel("settings") }.id("settings").classes("nav sideAction").fillWidth()
        }.fillWidth().fixed().classes("sidebarFooter")
    }.css(if (m.overlay) "width:100%" else "width:${m.viewport.libraryWidth}px")
        .padding(horizontal=if (m.overlay) ((m.viewport.width - 510) / 2).coerceAtLeast(12) else 12)
        .classes(if (m.overlay) "sidebar panel" else "sidebar").id("library-sidebar")
        .key("library-sidebar")
        .configureElement { it.Role = Role.Navigation; it.AriaLabel = "资料库" }
}

private fun UiScope.search(m: ShelfModel, separate: Boolean) {
    HStack(7) {
        Icon("search").size(if (m.compact) 18 else 14)
        val placeholder = if (m.category == 4) "搜索摘录、笔记或书名" else "搜索书名或作者"
        TextField(placeholder, m.query) { m.query = it; m.page = 0 }
            .ref(m.searchField).expanded().id("search").accessibilityLabel(placeholder)
            .configureElement { it.OnFocusIn = { m.onSearchFocus() } }
        if (m.query.isNotEmpty()) symbol("x", "清除搜索") { m.reset(); m.focus() }
            .size(if (m.compact) 44 else 28).id("clear")
    }.classes("field search").css("padding-right:3px")
        .css(if (separate) "order:1;flex:1 1 100%;min-width:0;margin:0 4px 0 8px"
             else if (m.viewport.width < 950) "width:175px" else "width:215px")
}

private fun UiScope.libraryToolbar(home: Home, m: ShelfModel, empty: Boolean) {
    val separate = !empty && m.available < 590
    val demo = m.selected?.sample == true
    HStack(if (m.compact) 1 else 8) {
        symbol(if (m.overlay) "menu" else "panel-left", if (m.sidebar) "隐藏侧栏" else "显示侧栏") { m.sidebar = !m.sidebar }
            .id("toggle-sidebar").pressed(m.sidebar)
        Text(if (demo && m.category == 0) "试读书架" else m.title).classes("titlebar").single().expanded().id("library-title")
        // Keyboard insets can undock the sidebar. Wrap the field in place so
        // reflow never detaches the active text input client or its composition.
        if (!empty) search(m, separate)
        if (demo) symbol("arrow-left", "退出试读") { home.select(null) }.id("leave-sample")
        else {
            if (!empty && m.category != 4) symbol("file-plus", "导入图书") { home.importBook() }.id("import-book")
                .disabled { m.local.loading || m.local.session == null }
            if (!empty || m.sources().any { it.remote }) symbol("refresh-cw", "刷新书架") { home.refresh() }.id("refresh")
            if (empty) symbol("plus", "添加书架") { home.showPanel("add") }.id("add-shelf")
        }
        if (!empty && m.category != 4 && !m.managing) HStack(2) {
            Button(action = { m.listing = false }) { Icon("layout-grid").size(15) }
                .segment(!m.listing).id("grid").accessibilityLabel("网格视图")
            Button(action = { m.listing = true }) { Icon("list").size(16) }
                .segment(m.listing).id("list").accessibilityLabel("列表视图")
        }.classes("segments").accessibilityLabel("书架显示方式")
    }.toolbar("书架工具").css(if (separate)
        "flex-wrap:wrap;row-gap:7px;height:auto;padding:3px 12px 0 8px;border:none" else "")
}

private fun UiScope.featured(entry: ShelfEntry, mixed: Boolean, m: ShelfModel, home: Home) {
    val book = entry.book
    val sample = entry.provider.sample
    val source = if (mixed) m.label(entry.provider) else ""
    val compact = m.compact
    if (m.viewport.height < 460) {
        HStack(10) {
            VStack(4) {
                Text(book.Name).classes("serif").fontSize(18).bold().single()
                Text(source.ifBlank { book.DurChapterTitle.orEmpty().ifBlank { book.Author.orEmpty() } }).single().classes("hint")
            }.expanded().css("min-width:0")
            Button(if (book.Started) "继续阅读" else "开始阅读") { home.open(entry) }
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
            Text(listOf(source, if (compact && (book.Started || mixed)) "" else book.Author.orEmpty(), subtitle)
                .filter { it.isNotBlank() }.joinToString("  ·  "))
                .classes("secondary").single().css("margin-top:4px")
            HStack(13) {
                Button(action = { home.open(entry) }) {
                    HStack(7) { Text(if (book.Started) "继续阅读" else "开始阅读"); Icon("arrow-right").size(14) }
                }.classes("primary").height(if (compact) 44 else 31).id("continue").accessibilityLabel("阅读《${book.Name}》")
                if (book.Started && !compact) Text("已读 ${book.Percent}%").classes("hint")
            }.css(if (compact) "margin-top:10px" else "margin-top:15px")
        }.fillWidth().css(if (compact) "padding-left:17px;padding-right:37%" else "padding-left:23px;padding-right:53%")
    }.height(if (compact) 160 else 166).fillWidth().css("background-color:var(--soft);overflow:hidden;border-radius:11px").fixed()
}

private fun UiScope.tile(home: Home, m: ShelfModel, entry: ShelfEntry, width: Int, mixed: Boolean) {
    val book = entry.book
    val suffix = if (mixed) entry.key else book.Id.toString()
    Button(action = { home.open(entry) }) {
        VStack {
            jacket(book, entry.provider.covers, width, suffix = suffix)
            Text(book.Name).fontSize(14).css("font-weight:600;width:100%;margin-top:11px").single()
            val meta = if (!book.IsText) "非文字书" else entry.progress
            Text(if (m.compact) (if (book.Started || entry.finished) meta else book.Author.orEmpty().ifBlank { meta })
                else listOf(book.Author.orEmpty(), meta).filter { it.isNotBlank() }.joinToString(" · "))
                .single().classes("hint").css("width:100%;margin-top:3px")
            if (mixed) Text(m.label(entry.provider)).classes("sourceBadge").single().fillWidth()
        }.width(width)
    }.id("book-$suffix").key(entry.key).accessibilityLabel(book.Name + "，" + m.label(entry.provider))
        .fillWidth().classes("tile").height((if (m.compact) width * 17 / 12 + 56 else 233) + if (mixed) 21 else 0)
}

private fun UiScope.row(home: Home, m: ShelfModel, entry: ShelfEntry, mixed: Boolean) {
    val book = entry.book
    val suffix = if (mixed) entry.key else book.Id.toString()
    val chapter = book.DurChapterTitle.orEmpty().ifBlank { "共 ${book.TotalChapterNum} 章" }
    Button(action = { home.open(entry) }) {
        HStack(if (m.compact) 10 else 14) {
            jacket(book, entry.provider.covers, if (m.compact) 42 else 26, true, suffix)
            VStack(3) {
                Text(book.Name).fontSize(if (m.compact) 16 else 14).bold().single()
                val author = book.Author.orEmpty().ifBlank { book.OriginName.orEmpty() }
                val source = if (mixed) m.label(entry.provider) else ""
                Text(listOf(source, author, if (m.compact && !mixed) chapter else "")
                    .filter { it.isNotBlank() }.joinToString(" · ")).classes("hint").single()
            }.expanded().css("min-width:0")
            if (!m.compact) Text(chapter).classes("secondary").single().expanded()
            Text(when {
                !book.IsText -> "非文字书"
                entry.finished -> "已读完"
                book.Started -> "${book.Percent}%"
                else -> "未读"
            }).width(56).classes("secondary").single().css("text-align:right")
            Icon("chevron-right").size(14).classes("muted")
        }.fillWidth()
    }.classes("row").fillWidth().id("book-$suffix").key(entry.key).accessibilityLabel(book.Name + "，" + m.label(entry.provider))
}

private fun UiScope.markRow(home: Home, m: ShelfModel, entry: ShelfEntry, index: Int) {
    val mark = checkNotNull(entry.mark)
    val value = mark.Value
    Button(action = { home.open(entry) }) {
        VStack(6) {
            HStack(8) {
                Icon(if (mark.Highlight) "highlighter" else "bookmark").size(15)
                Text(entry.book.Name).single().bold().expanded()
                Text(m.label(entry.provider)).classes("hint").single().css("max-width:40%")
            }.fixed().fillWidth()
            Text(value.ChapterName).classes("hint").single().fixed()
            if (value.BookText.isNotBlank()) Text(value.BookText.take(160)).classes("excerpt").fillWidth().fixed()
            if (value.Note.isNotBlank()) Text(value.Note.take(140)).classes("noteText").fillWidth().fixed()
        }.fillWidth().fixed()
    }.fillWidth().fixed().classes("markEntry").key(entry.key).id("library-note-$index")
}

private fun UiScope.welcome(home: Home, m: ShelfModel) {
    val short = m.viewport.height < 540
    VStack {
        if (m.viewport.height >= 420) emptyArtwork(if (short) 134 else if (m.compact) 204 else 234)
        Text("开始你的阅读").classes("emptyTitle").fixed().css(if (short) "margin-top:4px" else "margin-top:18px")
        Text("导入本地图书，或连接在线书架").classes("note").fixed().css("margin-top:7px;text-align:center")
        VStack(10) {
            Button(action = { home.importBook() }) {
                HStack(8) { Icon("plus").size(17); Text("导入图书") }
            }.classes("primary emptyAction").id("import-first").fillWidth()
                .disabled { m.local.loading || m.local.session == null }
            Button(action = { home.showPanel("connect") }) {
                HStack(8) { Icon("server").size(16); Text("连接 Legado Web") }
            }.classes("outline emptyAction").id("connect-legado").fillWidth()
        }.fixed().fillWidth().css("max-width:250px;margin-top:${if (short) 16 else 26}px")
        Text("支持 TXT、EPUB 和 Markdown").classes("hint").fixed().css("margin-top:14px")
    }.fixed().fillWidth().id("welcome").css("align-items:center;justify-content:center;min-height:100%;padding:16px 16px ${if (short) 16 else 52}px")
}

private fun UiScope.sourceNotice(home: Home, source: LibraryProvider) {
    val auth = source.error == Legado.AccountLibrary.Expired || source.error == Legado.WebLibrary.KeyRejected
    HStack(7) {
        Icon("circle-alert").size(15)
        Text(source.error).single().expanded().id("source-error")
        if (auth) Button("重新登录") { home.showPanel("connect", source) }.classes("command")
        else Button("重试") { home.retry(source) }.classes("command").id("retry-source")
    }.fillWidth().fixed().padding(9).classes("notice").cornerRadius(9).css("margin-bottom:12px")
}

internal fun UiScope.library(appearance: Appearance, m: ShelfModel, home: Home, busy: String, error: String) {
    val query = m.query.trim()
    val selected = m.selected
    val demo = selected?.sample == true
    val all = mutableListOf<ShelfEntry>()
    for (source in m.providers) if (source.sample == demo)
        for (book in source.books) all.add(ShelfEntry(source, book))
    val scope = if (selected == null) all else all.filter { it.provider === selected }
    val mixed = selected == null && m.providers.count { !it.sample } > 1
    val notes = m.category == 4
    val filtered = if (notes) m.notes else scope.filter {
        when (m.category) {
            1 -> it.book.Started || it.finished
            2 -> !it.book.Started && !it.finished
            3 -> it.finished
            else -> true
        }
    }
    val list = ordered(filtered.filter { it.matches(query) }, m.byName)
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
    val empty = !demo && m.category == 0 && scope.isEmpty() && query.isEmpty()
    val failed = if (selected == null) m.providers.filter { it.remote && it.error.isNotEmpty() } else emptyList()
    val welcome = empty && selected?.remote != true && m.local.error.isEmpty() && !m.local.loading
    HStack {
        if (!m.overlay && m.sidebar) librarySidebar(home, m, all)
        VStack {
            VStack {
                libraryToolbar(home, m, empty)
                if (failed.isNotEmpty()) HStack(7) {
                    Icon("circle-alert").size(15)
                    Text(if (failed.size > 1) "${failed.size} 个书架未能同步" else m.label(failed.first()) + " 未能同步")
                        .single().expanded().id("library-warning")
                    Button("查看") { home.select(failed.first()) }.classes("command").id("show-failed")
                }.fixed().padding(horizontal=if (compact) 12 else 22).height(if (compact) 48 else 40).classes("notice")
                if (busy.isNotEmpty() || error.isNotEmpty()) HStack(10) {
                    Icon(if (busy.isNotEmpty()) "clock" else "circle-alert").size(15)
                    Text(busy.ifEmpty { error }).single().expanded().id("notice")
                    Button(if (busy.isNotEmpty()) "取消" else "关闭") { home.cancel() }.classes("command")
                }.fixed().padding(horizontal=if (compact) 12 else 22).height(if (compact) 48 else 40).classes("notice")
                ScrollView {
                    if (welcome) welcome(home, m)
                    else VStack {
                        val problem = selected ?: m.local
                        if (problem.error.isNotEmpty()) sourceNotice(home, problem)
                        if (query.isEmpty() && index == 0 && m.category == 0 && !m.managing) {
                            val recent = if (m.byName) ordered(scope, false) else list
                            val pick = recent.firstOrNull { it.book.IsText && it.book.Started && !it.finished }
                                ?: recent.firstOrNull { it.book.IsText && !it.finished }
                                ?: recent.firstOrNull { it.book.IsText }
                            if (pick != null) {
                                featured(pick, mixed, m, home)
                                VStack {}.height(if (compact) 10 else 22).fixed()
                            }
                        }
                        HStack(8) {
                            Text(if (query.isNotEmpty()) "搜索结果" else if (notes) "书签与笔记" else "我的书架").classes("heading").single()
                            Text(if (notes) "$count 条" else "$count 本").classes("hint").id("shelf-count")
                                .fixed().css("white-space:nowrap;min-width:34px")
                            Spacer()
                            if (selected?.local == true && selected.books.isNotEmpty())
                                Button(if (m.managing) "完成" else "管理") {
                                    m.managing = !m.managing
                                    m.removing = 0
                                }.classes("link").id("manage-local")
                            if (count > 0 && !m.managing) command(if (m.byName) "arrow-down-a-z" else "history",
                                if (m.byName) "按书名" else "最近优先") { m.byName = !m.byName; m.page = 0 }
                                .id("sort")
                        }.fillWidth().fixed().css("margin-bottom:9px")
                        if (visible.isEmpty()) {
                            VStack(10) {
                                Icon(if (query.isEmpty()) "book-open" else "search").size(30).classes("muted")
                                Text(when {
                                    notes && m.readingNotes -> "正在读取笔记…"
                                    query.isNotEmpty() -> "未找到匹配内容"
                                    notes -> "还没有书签和笔记"
                                    selected?.loading == true || m.local.loading -> "正在读取书架…"
                                    m.category != 0 -> "这个分类还没有图书"
                                    selected?.error?.isNotBlank() == true -> "暂时无法连接书架"
                                    else -> "书架还是空的"
                                }).classes("heading")
                                if (query.isNotEmpty()) Button("清除搜索") { m.reset() }.classes("outline").id("reset")
                                else if (notes) Text("在正文中添加书签、划线或笔记后，可在这里查看。")
                                    .classes("note").css("text-align:center")
                                else if (selected?.remote == true) Button("管理书架") {
                                    home.showPanel("manage", selected)
                                }.classes("outline").id("manage-selected")
                            }.css("align-items:center;margin-top:52px").fixed()
                        } else if (notes) {
                            for ((n, item) in visible.withIndex()) markRow(home, m, item, n)
                        } else if (m.managing && selected?.local == true) {
                            Text("仅移除本机副本和阅读进度，保留笔记与书签。").classes("note").fixed()
                            for (item in visible) HStack(7) {
                                val book = item.book
                                Text(book.Name).single().expanded()
                                if (m.removing == book.Id) {
                                    Button("取消") { m.removing = 0 }.classes("command")
                                    Button("确认移除") { home.removeLocal(book) }.classes("outline").id("confirm-remove")
                                } else symbol("trash-2", "移除《${book.Name}》") { m.removing = book.Id }
                            }.key(item.key).fillWidth().fixed().css("padding:8px 0;border-bottom:1px solid var(--line)")
                        } else if (m.listing) {
                            VStack(spacing=2) { for (item in visible) row(home, m, item, mixed) }.fixed()
                        } else {
                            Grid(columns=columns, spacing=gap) { for (item in visible) tile(home, m, item, coverWidth, mixed) }.fixed()
                        }
                        if (last > 0) HStack(16) {
                            symbol("chevron-left", "上一页") { m.page = index - 1 }.disabled { index == 0 }
                            Text("${index+1} / ${last+1}").classes("hint")
                            symbol("chevron-right", "下一页") { m.page = index + 1 }.disabled { index == last }
                        }.fixed().css("justify-content:center;margin-top:16px")
                    }.fillWidth().fixed().css("padding:${gutter}px ${gutter}px 26px;max-width:1500px")
                }.expanded().ref(m.bookList).key("books-${selected?.key}-${m.category}-$index-${m.listing}-$query")
                    .css("min-height:0;align-items:center")
            }.expanded().fillWidth().css("min-height:0").covered(drawer)
            if (drawer) librarySidebar(home, m, all)
        }.key("shelf-content").expanded().fillHeight().css("min-width:0;position:relative")
    }.screen(appearance, m.viewport).id("shelf").css("overflow:clip")
}
