package awalegado

import AwAUI.UI.KeyEvent
import AwAUI.UI.Role
import AwAUI.Platform.PhysicalKey
import AwAUI.Platform.KeyModifiers
import AwAUI.UI.ScrollAlignment
import Legado.Book
import Legado.Detail
import Legado.Page
import Legado.Session
import System.Exception
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

private const val tocSize = 50

internal class Reading(
    private val appearance: Appearance,
    private val session: Session,
    private val detail: Detail,
    initial: Page,
    private val back: (Book) -> Unit
) : View() {
    private val book = detail.Book
    private var page by state(initial)
    private var paragraphs = initial.Paragraphs()
    private var pos = if (book.DurChapterIndex == initial.Index) book.DurChapterPos.coerceIn(0, 10000) else 0
    private var positionLabel by state("")
    private var saveLabel by state("")
    private var saveError by state("")
    private var problem by state("")
    private var loading by state(false)
    private var leaving by state(false)
    private var showToc by state(true)
    private var needle by state("")
    private var tocPage by state((initial.Index / tocSize).coerceAtLeast(0))
    private var fontPx by state(20)
    private var song by state(true)
    private val scroll = scrollController()
    private val tocScroll = scrollController()
    private val currentRow = ref()
    private val paper = ref()
    private val filter = ref()
    private var aligning = true
    private var ignoreY = -1.0
    private var sequence = 0
    override fun onAppear() {
        val pref = Root?.Platform?.Preferences
        if (pref != null && pref.IsSupported) {
            try {
                fontPx = pref.GetInt("AwALegado.size", 20).coerceIn(15, 30)
                song = pref.GetBool("AwALegado.song", true)
            } catch (_: Exception) { }
        }
        book.TotalChapterNum = detail.Chapters.size
        locatePage(true)
        if (book.DurChapterIndex != page.Index || (session.IsSample && !book.Started)) record(0, true)
        else showPosition()
    }

    private fun adjust(size: Int = fontPx, serif: Boolean = song) {
        fontPx = size.coerceIn(15, 30)
        song = serif
        locatePage(false)
        val pref = Root?.Platform?.Preferences ?: return
        if (!pref.IsSupported) return
        try {
            pref.SetInt("AwALegado.size", fontPx)
            pref.SetBool("AwALegado.song", song)
            pref.Flush()
        } catch (_: Exception) { problem = "本次排版设置只在当前窗口有效。" }
    }

    // Legado's position is the viewport's top divided by the entire chapter
    // height. It is not the scroll thumb's percentage of the maximum offset.
    private fun locatePage(focus: Boolean) {
        aligning = true
        Root?.RequestAfterLayout {
            val wanted = pos / 10000.0 * scroll.ContentSize.Height.toDouble()
            scroll.JumpTo(0.0, wanted.coerceAtMost(scroll.MaxOffset.Y.toDouble()))
            ignoreY = scroll.OffsetY
            aligning = false
            if (focus) paper.Current?.Focus()
            val row = currentRow.Current
            if (showToc && row != null) tocScroll.scrollIntoView(row, ScrollAlignment.Nearest)
        }
    }

    private fun showPosition() {
        val percent = ((page.Index * 10000.0 + pos) / (detail.Chapters.size * 100.0)).toInt().coerceIn(0, 100)
        positionLabel = "第 ${page.Index + 1} / ${detail.Chapters.size} 章    ·    $percent%"
    }

    private fun moved() {
        if (aligning || loading || leaving || scroll.ContentSize.Height <= 0f) return
        val offset = scroll.OffsetY
        if (kotlin.math.abs(offset - ignoreY) < 0.6) return
        ignoreY = -1.0
        val p = (offset * 10000.0 / scroll.ContentSize.Height.toDouble() + 0.5).toInt().coerceIn(0,10000)
        if (pos != p) record(p, false)
    }

    private fun record(position: Int, now: Boolean) {
        pos = position
        showPosition()
        val stamp = ++sequence
        saveError = ""
        saveLabel = "同步中"
        session.Save(book, page, position, now) { failure ->
            if (stamp == sequence && IsMounted) {
                saveError = failure
                saveLabel = if (failure.isEmpty()) "已同步" else "同步失败"
            }
        }
    }

    private fun go(index: Int) {
        if (index < 0 || loading || leaving) return
        if (index == page.Index) {
            scroll.JumpTo(0.0, 0.0)
            if (pos != 0) record(0, true)
            return
        }
        problem = ""
        loading = true
        session.Chapter(book.Id, index, { received ->
            page = received
            paragraphs = received.Paragraphs()
            loading = false
            tocPage = index / tocSize
            needle = ""
            record(0, true)
            locatePage(true)
        }, { reason -> problem = reason; loading = false })
    }

    private fun toggleToc() {
        showToc = !showToc
        if (showToc) { needle = ""; tocPage = page.Index / tocSize }
        locatePage(true)
    }

    private fun returnToShelf() {
        if (leaving) return
        session.Cancel()
        loading = false
        leaving = true
        session.Flush { failure ->
            if (failure.isEmpty()) back(book)
            else { leaving = false; saveError = failure }
        }
    }

    private fun showSearch() {
        if (!showToc) toggleToc()
        Root?.RequestAfterLayout { filter.Current?.Focus() }
    }

    private fun keyPress(event: KeyEvent) {
        if (event.IsComposing) return
        if (event.HasPrimaryModifier) {
            when (event.PhysicalKey) {
                PhysicalKey.KeyF -> showSearch()
                PhysicalKey.Equal, PhysicalKey.NumpadAdd -> adjust(size = fontPx + 1)
                PhysicalKey.Minus, PhysicalKey.NumpadSubtract -> adjust(size = fontPx - 1)
                PhysicalKey.Digit0 -> adjust(size = 20)
                PhysicalKey.KeyS -> if ((event.Modifiers and KeyModifiers.Control) != KeyModifiers.None) toggleToc() else return
                else -> return
            }
        } else if (filter.Current?.IsFocused == true) {
            if (event.Key != "Escape") return
            needle = ""
            tocPage = page.Index / tocSize
            paper.Current?.Focus()
        } else when (event.Key) {
            "ArrowRight" -> go(page.Next)
            "ArrowLeft" -> go(page.Previous)
            "PageDown" -> scroll.scrollTo(scroll.OffsetY + scroll.ViewportSize.Height * 0.85)
            "PageUp" -> scroll.scrollTo(scroll.OffsetY - scroll.ViewportSize.Height * 0.85)
            "Escape" -> returnToShelf()
            else -> return
        }
        event.PreventDefault()
    }

    private fun UiScope.readerToolbar() {
        HStack(7) {
            command("chevron-left", "书架") { returnToShelf() }.id("back")
            symbol("panel-left", if (showToc) "隐藏目录" else "显示目录") { toggleToc() }
                .id("toc").pressed(showToc)
            divider()
            Text(book.Name).classes("titlebar").single().expanded().css("margin-left:6px")
            HStack(2) {
                symbol("minus", "减小字号") { adjust(size = fontPx - 1) }.disabled { fontPx <= 15 }.id("smaller")
                Button("$fontPx") { adjust(size = 20) }.width(28).css("text-align:center;font-weight:500")
                    .id("size").accessibilityLabel("字号 $fontPx，点按恢复默认字号")
                symbol("plus", "增大字号") { adjust(size = fontPx + 1) }.disabled { fontPx >= 30 }.id("larger")
            }.classes("plate").padding(1).fixed()
            HStack(2) {
                Button("宋体") { adjust(serif = true) }.segment(song).width(46).id("song")
                Button("黑体") { adjust(serif = false) }.segment(!song).width(46).id("sans")
            }.classes("segments")
            divider()
            symbol(if (appearance.dark) "sun" else "moon", if (appearance.dark) "切换为浅色" else "切换为深色") {
                appearance.select(if (appearance.dark) "light" else "dark")
            }.id("night")
        }.toolbar("阅读工具")
    }

    private fun UiScope.contents() {
        val term = needle.trim()
        val chapters = detail.Chapters.filter { term.isEmpty() || it.Title.contains(term, ignoreCase = true) }
        val end = ((chapters.size - 1) / tocSize).coerceAtLeast(0)
        val part = tocPage.coerceIn(0, end)
        VStack(12) {
            HStack {
                Text("目录").classes("heading")
                Spacer()
                Text("${chapters.size} 章").classes("hint")
            }.fixed().css("padding:0 5px")
            HStack(6) {
                Icon("search").size(14)
                TextField("查找章节", needle) { needle = it; tocPage = 0 }.id("chapter-search")
                    .ref(filter).expanded().accessibilityLabel("查找章节")
                if (needle.isNotEmpty()) symbol("x", "清除搜索") {
                    needle = ""; tocPage = page.Index / tocSize
                    filter.Current?.Focus()
                }.size(28).id("clear-toc")
            }.classes("field search").css("padding-right:3px")
            ScrollView(tocScroll, spacing = 3) {
                if (chapters.isEmpty()) Text("没有匹配的章节").classes("note").padding(8)
                for (chapter in chapters.drop(part * tocSize).take(tocSize)) {
                    if (chapter.IsVolume) Text(chapter.Title).single().classes("sidebarLabel").height(32).fixed()
                    else {
                        val selected = chapter.Index == page.Index
                        val row = Button(action = { go(chapter.Index) }) {
                            HStack(8) {
                                Text(chapter.Title).expanded().single()
                                if (selected) Icon("book-open").size(14)
                            }.fillWidth()
                        }.classes("nav").height(35).key(chapter.Index).id("toc-${chapter.Index}")
                            .accessibilityLabel(chapter.Title).pressed(selected)
                        if (selected) row.classes("current").ref(currentRow)
                    }
                }
            }.key("toc-$term-$part").expanded().css("min-height:0")
            if (end > 0) HStack {
                symbol("chevron-left", "上页目录") { tocPage = part - 1 }.disabled { part == 0 }
                Spacer()
                Text("${part+1} / ${end+1}").classes("hint")
                Spacer()
                symbol("chevron-right", "下页目录") { tocPage = part + 1 }.disabled { part == end }
            }.fixed()
        }.width(234).classes("sidebar").padding(horizontal=13, vertical=18).id("chapters")
            .configureElement { it.Role = Role.Navigation; it.AriaLabel = "章节目录" }
    }

    private fun UiScope.article() {
        ScrollView(scroll) {
            VStack {
                Text(page.Title).classes(if (song) "serif" else "sans").fontSize(28).bold()
                    .id("chapter-heading").fixed().css("line-height:42px;margin-bottom:27px")
                    .configureElement { it.Role = Role.Heading }
                for (para in paragraphs) {
                    SelectableText("　　$para").fillWidth().fixed()
                        .classes(if (song) "prose serif" else "prose")
                        .fontSize(fontPx).css("line-height:${fontPx * 18 / 10}px;margin-bottom:${fontPx / 2}px;overflow-wrap:anywhere")
                }
                HStack(9) {
                    Icon("book-open-check").size(15)
                    Text(if (page.Next < 0) "已是最后一章" else "本章完").fontSize(13)
                }.css("justify-content:center;margin-top:28px").classes("muted").fixed()
            }.fillWidth().fixed().css("max-width:764px;padding:44px 48px 58px")
        }.id("article").ref(paper).expanded().fillWidth().key("page-${page.Index}")
            .css("align-items:center;min-height:0;min-width:0;outline:none")
            .configureElement { it.TabIndex = 0; it.AriaLabel = "章节正文" }.onScroll { moved() }
    }

    private fun UiScope.footer() {
        HStack(10) {
            command("chevron-left", "上一章") { go(page.Previous) }.id("prev")
                .disabled { page.Previous < 0 || loading }
            Spacer()
            Text { positionLabel }.classes("secondary").id("position")
            divider()
            HStack(5) {
                Icon(if (session.IsSample) "book" else "cloud").size(14)
                Text { if (session.IsSample) "试读模式" else saveLabel.ifBlank { "已连接" } }.id("sync")
            }.classes("hint")
            Spacer()
            Button(action = { go(page.Next) }) {
                HStack(5) { Text("下一章"); Icon("chevron-right").size(15) }
            }.id("next").classes("quiet command").disabled { page.Next < 0 || loading }
        }.classes("bottom")
    }

    private fun menus() {
        val previous = page.Previous
        val next = page.Next
        Root?.installMenus(appearance, book.Name, {
            item(if (showToc) "隐藏目录" else "显示目录", "Meta+Control+S") { toggleToc() }
            item("放大文字", "Meta+=", fontPx < 30) { adjust(size = fontPx + 1) }
            item("缩小文字", "Meta+-", fontPx > 15) { adjust(size = fontPx - 1) }
            item("默认字号", "Meta+0") { adjust(size = 20) }
        }) {
            group("阅读") {
                item("返回书架") { returnToShelf() }
                item("查找章节", "Meta+F") { showSearch() }
                item("上一章", enabled = previous >= 0 && !loading) { go(previous) }
                item("下一章", enabled = next >= 0 && !loading) { go(next) }
            }
        }
    }

    override fun body() = ui {
        effect(appearance.mode, page.Index, fontPx, showToc, loading) { menus() }
        VStack {
            readerToolbar()
            if (problem.isNotEmpty() || saveError.isNotEmpty() || loading || leaving) {
                HStack(8) {
                    val note = when {
                        leaving -> "正在保存阅读进度"
                        loading -> "正在加载正文"
                        problem.isNotEmpty() -> problem
                        else -> "进度未同步　$saveError"
                    }
                    Icon(if (loading || leaving) "clock" else "circle-alert").size(15)
                    Text(note).single().expanded().id("reader-status")
                    if (loading) Button("取消") { session.Cancel(); loading = false }.classes("command")
                    else if (problem.isNotEmpty()) Button("关闭") { problem = "" }.classes("command")
                    else if (saveError.isNotEmpty()) {
                        Button("重试同步") { record(pos, true) }.classes("command")
                        Button("直接返回") { back(book) }.classes("quiet command")
                    }
                }.padding(horizontal=24).height(40).fixed().classes("notice")
            }
            HStack {
                if (showToc) contents()
                VStack {
                    article()
                    footer()
                }.expanded().fillHeight().css("min-width:0")
            }.expanded().css("min-height:0;align-items:stretch")
        }.classes(appearance.classes).onKeyDown { keyPress(it) }
    }
}
