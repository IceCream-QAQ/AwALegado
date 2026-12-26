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
    private val viewport: Viewport,
    private val session: Session,
    private val detail: Detail,
    initial: Page,
    private val back: (Book) -> Unit
) : View() {
    private val book = detail.Book
    private fun section(value: Page): ChapterSection = ChapterSection(value, session, book) { changed -> onSectionChanged(changed) }
    private var current by state(section(initial))
    private var sections by state(listOf(current))
    private var panel by state<ChapterSection?>(null)
    private val page get() = current.page
    private val discussion get() = (panel ?: current).discussion
    private var pos = if (book.DurChapterIndex == initial.Index) book.DurChapterPos.coerceIn(0, 10000) else 0
    private var positionLabel by state("")
    private var saveLabel by state("")
    private var saveError by state("")
    private var problem by state("")
    private var loading by state(false)
    private var leaving by state(false)
    private val compact get() = viewport.compact
    private var pinnedToc by state(true)
    private var compactToc by state(false)
    private var showType by state(false)
    private var showToc: Boolean
        get() = if (viewport.dockToc) pinnedToc else compactToc
        set(value) { if (viewport.dockToc) pinnedToc = value else compactToc = value }
    private val tocVisible get() = showToc && (!discussion.visible || viewport.bothPanels)
    private val covered get() = (tocVisible && !viewport.dockToc) || (discussion.visible && !viewport.dockReviews)
    private val pageWidth get() = viewport.width -
        (if (tocVisible && viewport.dockToc) viewport.tocWidth else 0) -
        (if (discussion.visible && viewport.dockReviews) viewport.reviewsWidth else 0)
    private var needle by state("")
    private var tocPage by state((initial.Index / tocSize).coerceAtLeast(0))
    private var fontPx by state(20)
    private var song by state(true)
    private val scroll = scrollController().apply { ScrollAnchoring = false }
    private val tocScroll = scrollController()
    private val currentRow = ref()
    private val paper = ref()
    private val filter = ref()
    private var aligning = true
    private var lastY = -1.0
    private var sequence = 0
    private var pending by state(-1)
    private var tailError by state("")
    private var restoring = false
    private var releaseLayout: () -> Unit = {}

    override fun onDisappear() {
        releaseLayout()
        session.Cancel()
        for (part in sections) part.discussion.dispose()
    }

    override fun onAppear() {
        val pref = Root?.Platform?.Preferences
        if (pref != null && pref.IsSupported) {
            try {
                fontPx = pref.GetInt("AwALegado.size", 20).coerceIn(15, 30)
                song = pref.GetBool("AwALegado.song", true)
            } catch (_: Exception) { }
        }
        book.TotalChapterNum = detail.Chapters.size
        current.discussion.attach(page)
        val root = checkNotNull(Root)
        // The typeset width can change twice during one resize (the viewport,
        // then a side panel docking). Anchor on the actual reading surface.
        var width = scroll.ViewportSize.Width
        var height = scroll.ViewportSize.Height
        val listener = root.LayoutCompleted.subscribe {
            val size = scroll.ViewportSize
            if (size.Width > 0 && size.Height > 0 && (size.Width != width || size.Height != height)) {
                width = size.Width
                height = size.Height
                locatePage(false)
            }
        }
        releaseLayout = { listener.close() }
        locatePage(true)
        if (book.DurChapterIndex != page.Index || (session.IsSample && !book.Started)) record(0, true)
        else showPosition()
    }

    private fun onSectionChanged(part: ChapterSection) {
        if (!IsMounted || leaving || part !in sections) return
        if (part.discussion.visible) {
            compactToc = false
            showType = false
            val old = panel
            panel = part
            if (old !== part) old?.discussion?.close()
        } else if (panel === part) {
            panel = null
        } else if (part.page.Index > page.Index) {
            // A late summary below the viewport must not interrupt scrolling.
            afterAppend()
            return
        }
        locatePage(false)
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

    // All sections are direct, contiguous children of the same scroll view.
    // Their window coordinates move together, so their difference is stable.
    private fun start(part: ChapterSection) = part.top - sections.first().top

    private fun followToc() {
        val row = currentRow.Current
        if (tocVisible && row != null) tocScroll.scrollIntoView(row, ScrollAlignment.Nearest)
    }

    private fun locatePage(focus: Boolean) {
        aligning = true
        Root?.RequestAfterLayout {
            if (IsMounted && !leaving) {
                val wanted = start(current) + pos / 10000.0 * current.height
                val limit = scroll.MaxOffset.Y.toDouble()
                // Saved near the foot of a chapter? The following chapter may
                // still be loading. Finish restoring once it adds enough space.
                restoring = wanted > limit + 0.5 && sections.last().page.Next >= 0
                val target = wanted.coerceIn(0.0, limit)
                if (kotlin.math.abs(target - scroll.OffsetY) > 0.1) scroll.JumpTo(0.0, target)
                lastY = scroll.OffsetY
                aligning = false
                if (focus && !covered) paper.Current?.Focus()
                followToc()
                checkAhead()
            }
        }
    }

    private fun showPosition() {
        val percent = ((page.Index * 10000.0 + pos) / (detail.Chapters.size * 100.0)).toInt().coerceIn(0, 100)
        positionLabel = "第 ${page.Index + 1} / ${detail.Chapters.size} 章    ·    $percent%"
    }

    private fun moved() {
        if (aligning || loading || leaving || scroll.ContentSize.Height <= 0f) return
        val y = scroll.OffsetY
        if (kotlin.math.abs(y - lastY) < 0.1) return
        lastY = y
        restoring = false
        // Match Legado's scrolling reader: switch at the top reading line,
        // but express position as the viewport top within just that chapter.
        val here = sections.lastOrNull { it.height > 0 && start(it) <= y + 60.0 } ?: return
        val location = ((y - start(here)) * 10000.0 / here.height + 0.5).toInt().coerceIn(0, 10000)
        if (current !== here) {
            current = here
            tocPage = page.Index / tocSize
            record(location, true)
            if (panel !== here) panel?.discussion?.close()
            Root?.RequestAfterLayout { if (IsMounted) followToc() }
        } else if (pos != location) record(location, false)
        checkAhead()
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

    private fun checkAhead() {
        if (!IsMounted || aligning || pending >= 0 || leaving || loading || tailError.isNotEmpty()) return
        val last = sections.last()
        val viewport = scroll.ViewportSize.Height.toDouble()
        if (last.height <= 0 || viewport <= 0 || last.page.Next <= last.page.Index) return
        val remaining = start(last) + last.height - scroll.OffsetY - viewport
        if (remaining <= viewport * 1.25) loadNext()
    }

    private fun afterAppend() {
        if (restoring) locatePage(false)
        else Root?.RequestAfterLayout { checkAhead() }
    }

    private fun loadNext() {
        if (pending >= 0 || leaving || loading) return
        val last = sections.last()
        val index = last.page.Next
        if (index <= last.page.Index) return
        tailError = ""
        pending = index
        session.Chapter(book.Id, index, true, { received ->
            if (IsMounted && !leaving && sections.last() === last && pending == index) {
                pending = -1
                val next = section(received)
                // Keep a few chapters for scrolling back, not the whole novel.
                val at = sections.indexOf(current)
                val trim = if (at >= 4) at - 2 else 0
                for (old in sections.take(trim)) {
                    if (panel === old) panel = null
                    old.discussion.dispose()
                }
                sections = sections.drop(trim) + next
                next.discussion.attach(received)
                if (loading) jump(next)
                else if (trim > 0) locatePage(false)
                else afterAppend()
            }
        }, { reason ->
            if (IsMounted && pending == index) {
                pending = -1
                tailError = reason
                if (loading) problem = reason
                loading = false
            }
        })
    }

    private fun jump(target: ChapterSection) {
        problem = ""
        compactToc = false
        loading = false
        val changed = target !== current
        current = target
        tocPage = page.Index / tocSize
        needle = ""
        if (changed || pos != 0) record(0, true)
        panel?.discussion?.close()
        locatePage(true)
    }

    private fun go(index: Int) {
        if (index < 0 || loading || leaving) return
        val cached = sections.firstOrNull { it.page.Index == index }
        if (cached != null) { jump(cached); return }
        problem = ""
        loading = true
        // A click on Next while read-ahead is running reuses its response.
        if (pending == index) return
        pending = -1
        session.Chapter(book.Id, index, false, { received ->
            if (IsMounted && !leaving) {
                for (part in sections) part.discussion.dispose()
                panel = null
                val target = section(received)
                sections = listOf(target)
                tailError = ""
                target.discussion.attach(received)
                jump(target)
            }
        }, { reason -> problem = reason; loading = false })
    }

    private fun cancelLoad() {
        session.Cancel()
        if (pending >= 0) tailError = "已取消加载"
        pending = -1
        loading = false
    }

    private fun toggleToc() {
        val visible = tocVisible
        showType = false
        if (!viewport.bothPanels) discussion.close()
        showToc = !visible
        if (showToc) { needle = ""; tocPage = page.Index / tocSize }
        locatePage(true)
    }

    private fun returnToShelf() {
        if (leaving) return
        leaving = true
        cancelLoad()
        session.Flush { failure ->
            if (failure.isEmpty()) back(book)
            else { leaving = false; saveError = failure }
        }
    }

    private fun showSearch() {
        if (!tocVisible) toggleToc()
        Root?.RequestAfterLayout { filter.Current?.Focus() }
    }

    fun navigateBack() {
        when {
            leaving -> return
            loading -> cancelLoad()
            problem.isNotEmpty() -> problem = ""
            discussion.visible -> discussion.back()
            compact && showType -> showType = false
            tocVisible && needle.isNotEmpty() -> {
                needle = ""
                tocPage = page.Index / tocSize
                filter.Current?.Blur()
                Root?.RequestAfterLayout { if (IsMounted) followToc() }
            }
            tocVisible && !viewport.dockToc -> toggleToc()
            tocVisible && filter.Current?.IsFocused == true -> paper.Current?.Focus()
            // A docked directory is part of the layout, not a navigation step.
            else -> returnToShelf()
        }
    }

    private fun keyPress(event: KeyEvent) {
        if (event.IsComposing || event.DefaultPrevented) return
        if (event.HasPrimaryModifier) {
            when (event.PhysicalKey) {
                PhysicalKey.KeyF -> showSearch()
                PhysicalKey.Equal, PhysicalKey.NumpadAdd -> adjust(size = fontPx + 1)
                PhysicalKey.Minus, PhysicalKey.NumpadSubtract -> adjust(size = fontPx - 1)
                PhysicalKey.Digit0 -> adjust(size = 20)
                PhysicalKey.KeyS -> if ((event.Modifiers and KeyModifiers.Control) != KeyModifiers.None) toggleToc() else return
                else -> return
            }
        } else if (filter.Current?.IsFocused == true || covered || event.Modifiers != KeyModifiers.None) return
        else when (event.Key) {
            "ArrowRight" -> go(page.Next)
            "ArrowLeft" -> go(page.Previous)
            "PageDown" -> scroll.scrollTo(scroll.OffsetY + scroll.ViewportSize.Height * 0.85)
            "PageUp" -> scroll.scrollTo(scroll.OffsetY - scroll.ViewportSize.Height * 0.85)
            else -> return
        }
        event.PreventDefault()
    }

    private fun toggleDiscussion() {
        if (discussion.visible) discussion.close()
        else if (discussion.failure.isNotBlank()) discussion.retrySummary()
        else discussion.open(if (!discussion.has(-1) && discussion.has(-2)) -2 else -1, page.Title)
    }

    private fun UiScope.typeControls() {
        HStack(2) {
            symbol("minus", "减小字号") { adjust(size = fontPx - 1) }.disabled { fontPx <= 15 }.id("smaller")
            Button("$fontPx") { adjust(size = 20) }.size(if (compact) 44 else 28).css("text-align:center;font-weight:500")
                .id("size").accessibilityLabel("字号 $fontPx，点按恢复默认字号")
            symbol("plus", "增大字号") { adjust(size = fontPx + 1) }.disabled { fontPx >= 30 }.id("larger")
        }.classes("plate").padding(1).fixed()
        HStack(2) {
            Button("宋体") { adjust(serif = true) }.segment(song).width(46).id("song")
            Button("黑体") { adjust(serif = false) }.segment(!song).width(46).id("sans")
        }.classes("segments")
        if (!compact) divider()
        symbol(if (appearance.dark) "sun" else "moon", if (appearance.dark) "切换为浅色" else "切换为深色") {
            appearance.select(if (appearance.dark) "light" else "dark")
        }.id("night")
    }

    private fun UiScope.readerToolbar() {
        val tocLabel = if (tocVisible) "隐藏目录" else "显示目录"
        HStack(if (compact) 0 else 7) {
            if (compact) symbol("chevron-left", "返回书架") { returnToShelf() }.id("back")
            else {
                command("chevron-left", "书架") { returnToShelf() }.id("back")
                symbol("panel-left", tocLabel) { toggleToc() }.id("toc").pressed(tocVisible)
                divider()
            }
            Text(book.Name).classes("titlebar").single().expanded().css(if (compact) "" else "margin-left:6px")
            if (compact) symbol("list", tocLabel) { toggleToc() }.id("toc").pressed(tocVisible)
            if (discussion.supported) {
                val label = if (discussion.visible) "收起评论" else "评论"
                val action = if (compact) symbol("message-square", label) { toggleDiscussion() }
                    else command("message-square", label) { toggleDiscussion() }
                action.id("comments").pressed(discussion.visible)
                    .disabled { !discussion.ready && discussion.failure.isEmpty() || loading }
                if (!compact) divider()
            }
            if (compact) Button("Aa") {
                discussion.close()
                compactToc = false
                showType = !showType
            }.size(48).fontSize(18).classes("quiet").pressed(showType).id("typeset").accessibilityLabel("阅读排版")
            else typeControls()
        }.toolbar("阅读工具").key("reader-bar")
        if (compact && showType) HStack(4) {
            typeControls()
        }.toolbar("阅读排版").key("typography").css("justify-content:space-evenly;height:60px")
    }

    private fun UiScope.contents() {
        val term = needle.trim()
        val chapters = detail.Chapters.filter { term.isEmpty() || it.Title.contains(term, ignoreCase = true) }
        val end = ((chapters.size - 1) / tocSize).coerceAtLeast(0)
        val part = tocPage.coerceIn(0, end)
        val overlay = !viewport.dockToc
        VStack(if (overlay) 6 else 12) {
            HStack {
                Text("目录").classes("heading")
                Spacer()
                Text("${chapters.size} 章").classes("hint")
                if (overlay) symbol("x", "关闭目录") { toggleToc() }.id("close-toc")
            }.fixed().css("padding:0 5px")
            HStack(6) {
                Icon("search").size(14)
                TextField("查找章节", needle) { needle = it; tocPage = 0 }.id("chapter-search")
                    .ref(filter).expanded().accessibilityLabel("查找章节")
                if (needle.isNotEmpty()) symbol("x", "清除搜索") {
                    needle = ""; tocPage = page.Index / tocSize
                    filter.Current?.Focus()
                }.size(if (compact) 44 else 28).id("clear-toc")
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
                        }.classes("nav").height(if (compact) 48 else 35).key(chapter.Index).id("toc-${chapter.Index}")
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
        }.classes(if (overlay) "sidebar panel" else "sidebar").key("chapters").id("chapters")
            .css(if (overlay) "width:100%" else "width:${viewport.tocWidth}px")
            .padding(horizontal=if (overlay) ((viewport.width - 520) / 2).coerceAtLeast(16) else 13, vertical=if (overlay) 6 else 18)
            .configureElement { it.Role = Role.Navigation; it.AriaLabel = "章节目录" }
    }

    private fun UiScope.article() {
        ScrollView(scroll) {
            val width = pageWidth
            for (part in sections) part.article(this, part === current, song, fontPx, width)
            if (tailError.isNotEmpty()) {
                HStack(10) {
                    Icon("circle-alert").size(15)
                    Text("下一章加载失败　$tailError").classes("note").expanded().single()
                    Button("重试") { loadNext() }.classes("outline").id("retry-next")
                }.key("next-error").fillWidth().fixed().id("next-error")
                    .css("max-width:764px;padding:20px ${if (width < 600) 16 else 48}px 36px")
            } else if (pending >= 0) {
                Text("正在加载下一章…").classes("hint").css("padding:22px 0 30px;text-align:center")
                    .id("loading-next").key("loading-next").fixed()
            }
        }.id("article").ref(paper).expanded().fillWidth().key("article")
            .css("align-items:center;min-height:0;min-width:0;outline:none")
            .configureElement { it.TabIndex = 0; it.AriaLabel = "章节正文" }.onScroll { moved() }
    }

    private fun UiScope.footer() {
        if (compact) {
            HStack(4) {
                symbol("chevron-left", "上一章") { go(page.Previous) }.id("prev").disabled { page.Previous < 0 || loading }
                VStack {
                    Text { positionLabel }.fillWidth().single().classes("secondary").id("position")
                        .css("text-align:center;font-size:14px")
                    Text { if (session.IsSample) "试读模式" else saveLabel.ifBlank { "已连接" } }
                        .classes("hint").id("sync")
                }.expanded().css("align-items:center;min-width:0")
                symbol("chevron-right", "下一章") { go(page.Next) }.id("next").disabled { page.Next < 0 || loading }
            }.classes("bottom")
            return
        }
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
            item(if (tocVisible) "隐藏目录" else "显示目录", "Meta+Control+S") { toggleToc() }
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
        effect(appearance.mode, page.Index, fontPx, tocVisible, loading, discussion.visible) { menus() }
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
                    if (loading) Button("取消") { cancelLoad() }.classes("command")
                    else if (problem.isNotEmpty()) Button("关闭") { problem = "" }.classes("command")
                    else if (saveError.isNotEmpty()) {
                        Button("重试同步") { record(pos, true) }.classes("command")
                        Button("直接返回") { back(book) }.classes("quiet command")
                    }
                }.padding(horizontal=if (compact) 8 else 24).height(if (compact) 48 else 40).fixed().classes("notice")
            }
            HStack {
                if (tocVisible && viewport.dockToc) contents()
                VStack {
                    article()
                    footer()
                }.key("reading-pane").expanded().fillHeight().css("min-width:0").covered(covered)
                if (tocVisible && !viewport.dockToc) contents()
                if (discussion.visible) discussion.panel(this, viewport)
            }.key("reading-body").expanded().css("min-height:0;align-items:stretch;position:relative")
        }.screen(appearance, viewport).onKeyDown { keyPress(it) }
    }
}
