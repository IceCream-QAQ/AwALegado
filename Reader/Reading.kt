package awalegado

import AwAUI.UI.KeyEvent
import AwAUI.UI.Role
import AwAUI.Platform.PhysicalKey
import AwAUI.Platform.KeyModifiers
import AwAUI.UI.ScrollAlignment
import Legado.Book
import Legado.Detail
import Legado.Mark
import Legado.MarkText
import Legado.Page
import Legado.Session
import Legado.Paging.PageTurns
import Legado.Paging.ReadingSettings
import Legado.Paging.ReviewSheet
import System.Exception
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

private const val tocSize = 50

private class Neighbour(val forward: Boolean) {
    var pending by state(-1)
    var failure by state("")

    fun reset() {
        pending = -1
        failure = ""
    }
}

internal class Reading(
    private val appearance: Appearance,
    private val viewport: Viewport,
    private val session: Session,
    private val detail: Detail,
    initial: Page,
    private val settings: ReadingSettings,
    initialMark: Mark?,
    private val back: (Book) -> Unit
) : View() {
    val atEnd get() = page.Next < 0 && current.height > 0 &&
        scroll.OffsetY + scroll.ViewportSize.Height >= start(current) + current.height - 1.0
    private val book = detail.Book
    private fun section(value: Page): ChapterSection = ChapterSection(value, session, book) { changed -> onSectionChanged(changed) }
    private var current by state(section(initial))
    private var sections by state(listOf(current))
    private var panel by state<ChapterSection?>(null)
    private val page get() = current.page
    private val discussion get() = (panel ?: current).discussion
    private val reviewSheet = ReviewSheet { panel?.discussion?.close() }
    private val sheetVisible get() = discussion.visible && !viewport.dockReviews
    private var pos = if (book.DurChapterIndex == initial.Index) book.DurChapterPos.coerceIn(0, 10000) else 0
    private var positionLabel by state("")
    private var saveLabel by state("")
    private var saveError by state("")
    private var problem by state("")
    private var loading by state(false)
    private var leaving by state(false)
    private val compact get() = viewport.compact
    private var pinnedToc by state(settings.PinnedToc)
    private var compactToc by state(false)
    private var showType by state(false)
    private val papers = PaperChoice(settings.Store)
    private val palette get() = papers.current(appearance.dark)
    private var turnMode by state(settings.Mode)
    private var tapTurn by state(settings.Tap)
    private var volumeTurn by state(settings.Volume)
    private var phonePortrait by state(settings.Portrait)
    private val paged get() = turnMode != "vertical"
    private val showToc get() = if (viewport.dockToc) pinnedToc else compactToc
    private val tocVisible get() = showToc && (!discussion.visible || viewport.bothPanels || sheetVisible)
    private val floatingPanel get() = sheetVisible || notes.visible || showType
    private val covered get() = (tocVisible && !viewport.dockToc) || floatingPanel
    private val pageWidth get() = viewport.width -
        (if (tocVisible && viewport.dockToc) viewport.tocWidth else 0) -
        (if (discussion.visible && viewport.dockReviews) viewport.reviewsWidth else 0)
    private var needle by state("")
    private var tocPage by state((initial.Index / tocSize).coerceAtLeast(0))
    private var fontPx by state(20)
    private var song by state(true)
    private val scroll = scrollController().apply { ScrollAnchoring = false }
    private val turns = PageTurns(scroll, settings) { forward ->
        if (!loading && !leaving && !covered)
            go(if (forward) page.Next else page.Previous, !forward)
    }
    private val settingsScroll = scrollController()
    private val tocScroll = scrollController()
    private val currentRow = ref()
    private val paper = ref()
    private val notes = NotebookPanel(book, checkNotNull(session.Notes), { repaintMarks() },
        { currentBookmark() }, { visit(it) })
    private var selection by state(false)
    private var destination: Mark? = initialMark
    private var paintedWidth = -1
    private val filter = ref()
    private var aligning = true
    private var lastY = -1.0
    private var chapterTop = 0.0
    private var sequence = 0
    private val previous = Neighbour(false)
    private val next = Neighbour(true)
    private var jumpIndex = -1
    private var jumpFromEnd = false
    private var tailSpace by state(0)
    private var restoring = false
    private var releaseLayout: () -> Unit = {}

    fun stopVoice() { panel?.discussion?.stopVoice() }

    override fun onDisappear() {
        releaseLayout()
        settings.Orientation?.Request(false)
        notes.close()
        reviewSheet.Dispose()
        turns.Dispose()
        session.Cancel()
        for (part in sections) part.discussion.dispose()
    }

    override fun onAppear() {
        val pref = settings.Store
        if (pref != null && pref.IsSupported) {
            try {
                fontPx = pref.GetInt("AwALegado.size", 20).coerceIn(15, 30)
                song = pref.GetBool("AwALegado.song", true)
            } catch (_: Exception) { }
        }
        book.TotalChapterNum = detail.Chapters.size
        current.discussion.attach(page)
        val root = checkNotNull(Root)
        val selectionChange = root.Selection.SelectionChanged.subscribe {
            selection = root.Selection.HasSelection && !notes.visible && !discussion.visible && !showType &&
                isProse(root.Selection.AnchorElement) && isProse(root.Selection.FocusElement)
        }
        notes.attach()
        // The typeset width can change twice during one resize (the viewport,
        // then a side panel docking). Anchor on the actual reading surface.
        var width = scroll.ViewportSize.Width
        var height = scroll.ViewportSize.Height
        var measured = current
        var chapterHeight = current.height
        val listener = root.LayoutCompleted.subscribe {
            if (paintedWidth != pageWidth) {
                paintedWidth = pageWidth
                paint()
            }
            reviewSheet.Layout()
            panel?.discussion?.layoutPictures()
            val size = scroll.ViewportSize
            // After a rotation the text insets can reflow one layout later
            // than the scroll viewport. Snap again using the final line boxes.
            val top = start(current)
            val reflow = measured === current && (turns.LineWidthChanged ||
                kotlin.math.abs(current.height - chapterHeight) > 1.0)
            measured = current
            chapterHeight = current.height
            val moreRoom = updateTailSpace()
            if (size.Width > 0 && size.Height > 0 && (size.Width != width || size.Height != height || reflow)) {
                width = size.Width
                height = size.Height
                locatePage(false)
            } else if (!aligning && !leaving && lastY >= 0 && current.height > 0) {
                // Inserting/removing a section above the viewport changes the
                // scroll origin. Restore the exact local offset, even if layout
                // already clamped the old offset or the title is partly visible.
                val delta = top - chapterTop
                if (kotlin.math.abs(delta) > 0.5 && (!moreRoom || lastY + delta <= scroll.MaxOffset.Y)) {
                    chapterTop = top
                    turns.ShiftOrigin(delta)
                    scroll.JumpTo(0.0, lastY + delta)
                    lastY = scroll.OffsetY
                }
                if (moreRoom && restoring) locatePage(false)
            }
        }
        releaseLayout = { listener.close(); selectionChange.close() }
        settings.Orientation?.Request(phonePortrait)
        preloadNeighbours()
        locatePage(true)
        val firstOpen = (session.IsLocal || session.IsSample) && !book.Started
        if (destination == null && (book.DurChapterIndex != page.Index || firstOpen)) record(0, true)
        else showPosition()
    }

    private fun onSectionChanged(part: ChapterSection) {
        if (!IsMounted || leaving || part !in sections) return
        repaintMarks()
        if (part.discussion.visible) {
            compactToc = false
            showType = false
            val old = panel
            panel = part
            if (old !== part) old?.discussion?.close()
            if (sheetVisible) {
                scroll.Stop()
                return
            }
        } else if (panel === part) {
            panel = null
            if (!viewport.dockReviews) {
                Root?.RequestAfterLayout { if (IsMounted && !covered) paper.Current?.Focus() }
                return
            }
        } else if (part !== current) {
            // Layout handles changes above us. A late summary below us
            // must not interrupt a gesture.
            return
        }
        locatePage(false)
    }

    private fun paint() {
        val select = Root?.Selection ?: return
        for (section in sections) {
            val bounds = section.bounds.Current ?: continue
            section.marked.paint(bounds, select, notes.marks)
        }
    }

    private fun isProse(node: AwAUI.UI.Element?): Boolean {
        var parent = node
        while (parent != null) {
            if (parent.HasClass("paragraph-row")) return true
            parent = parent.Parent
        }
        return false
    }

    private fun repaintMarks() { Root?.RequestAfterLayout { if (IsMounted) paint() } }

    private fun currentBookmark(): MarkText {
        val item = MarkText()
        item.ChapterIndex = page.Index
        item.ChapterName = page.Title.take(500)
        item.ChapterPos = pos
        val bounds = current.bounds.Current ?: return item
        val top = scroll.Element?.BoundingRect?.Top ?: return item
        for (i in 0 until bounds.ChildCount) {
            val row = bounds.Children[i]
            if (row.HasClass("paragraph-row") && row.BoundingRect.Bottom > top) {
                item.BookText = row.FirstChild?.TextContent.orEmpty().trim().take(100)
                break
            }
        }
        return item
    }

    private fun selectionAction(action: String) {
        val active = Root?.Selection ?: return
        if (action.isNotEmpty()) {
            var excerpt: MarkText? = null
            for (part in sections) {
                val bounds = part.bounds.Current ?: continue
                val chosen = part.marked.selected(bounds, active) ?: continue
                if (excerpt != null) {
                    problem = "请在同一章内选取文字。"
                    excerpt = null
                    break
                }
                if (action == "bookmark") {
                    val target = part.marked.target(bounds, chosen)
                    val top = if (target == null) null else turns.LinePosition(target.row, target.offset)
                    chosen.ChapterPos = if (top != null && part.height > 0)
                        ((top - start(part)) * 10000 / part.height).toInt().coerceIn(0, 10000)
                        else if (current === part) pos else 0
                    chosen.ChapterPosEnd = 0
                    chosen.Style = ""
                }
                excerpt = chosen
            }
            if (excerpt != null) notes.selected(excerpt, action)
        }
        active.Clear()
        selection = false
    }

    private fun openNotes() {
        if (leaving || loading) return
        showType = false
        compactToc = false
        turns.Cancel()
        scroll.Stop()
        discussion.close()
        Root?.Selection?.Clear()
        notes.open()
    }

    private fun visit(mark: Mark) {
        val index = mark.Value.ChapterIndex
        if (detail.Chapters.none { it.Index == index && !it.IsVolume }) {
            problem = "原章节已不在目录中，笔记仍保存在本机。"
            return
        }
        destination = mark
        go(index)
    }

    private fun adjust(size: Int = fontPx, serif: Boolean = song) {
        fontPx = size.coerceIn(15, 30)
        song = serif
        locatePage(false)
        val pref = settings.Store ?: return
        if (!pref.IsSupported) return
        try {
            pref.SetInt("AwALegado.size", fontPx)
            pref.SetBool("AwALegado.song", song)
            pref.Flush()
        } catch (_: Exception) { problem = "本次排版设置只在当前窗口有效。" }
    }

    // All sections are direct, contiguous children of the same scroll view.
    // Their window coordinates move together, so their difference is stable.
    private fun start(part: ChapterSection) =
        part.top - (scroll.Element?.FirstChild?.BoundingRect?.Top?.toDouble() ?: part.top)

    // Allow even a one-line chapter to cross the reading line. This spare
    // room is outside the section so it never contributes to saved progress.
    private fun updateTailSpace(): Boolean {
        val last = sections.last()
        val space = if (!paged && last.page.Next >= 0)
            kotlin.math.ceil(scroll.ViewportSize.Height - last.height / 2).toInt().coerceAtLeast(0) else 0
        val grew = space > tailSpace
        tailSpace = space
        return grew
    }

    private fun followToc() {
        val row = currentRow.Current
        if (tocVisible && row != null) tocScroll.scrollIntoView(row, ScrollAlignment.Nearest)
    }

    private fun syncTurns() {
        val active = !leaving && !loading && !covered && !discussion.visible && problem.isEmpty()
        turns.Sync(active, palette.dark, palette.fill, fontPx * 18 / 10)
    }

    private fun changePaper(value: ReadingPaper?) {
        if (!papers.select(value)) problem = "本次背景设置只在当前阅读窗口有效。"
    }

    private fun switchNight() {
        if (papers.automatic) appearance.select(if (appearance.dark) "light" else "dark")
        else changePaper(papers.opposite())
    }

    private fun configureTurns(mode: String = turnMode, tap: Boolean = tapTurn, volume: Boolean = volumeTurn,
                               portrait: Boolean = phonePortrait) {
        val changed = mode != turnMode
        if (!settings.Save(mode, tap, volume, portrait)) problem = "本次阅读设置只在当前会话有效。"
        turnMode = settings.Mode
        tapTurn = settings.Tap
        volumeTurn = settings.Volume
        phonePortrait = settings.Portrait
        settings.Orientation?.Request(phonePortrait)
        if (changed) {
            scroll.Stop()
            locatePage(false)
        }
    }

    private fun toggleSettings() {
        if (!showType) {
            discussion.close()
            compactToc = false
            turns.Cancel()
            scroll.Stop()
        }
        showType = !showType
        if (!showType) Root?.RequestAfterLayout { if (IsMounted && !covered) paper.Current?.Focus() }
    }

    private fun locatePage(focus: Boolean, fromEnd: Boolean = false) {
        aligning = true
        Root?.RequestAfterLayout {
            if (IsMounted && !leaving) {
                syncTurns()
                val limit = scroll.MaxOffset.Y.toDouble()
                chapterTop = start(current)
                val mark = destination
                if (mark != null && mark.Value.ChapterIndex == page.Index && !loading && current.height > 0) {
                    destination = null
                    var ratio = mark.Value.ChapterPos
                    if (mark.Highlight) {
                        val row = current.bounds.Current?.let { current.marked.target(it, mark.Value) }
                        val line = if (row == null) null else turns.Target(row.row, row.offset)
                        if (line == null) problem = "正文已变化，未找到原划线。"
                        ratio = if (line == null) 0 else ((line - chapterTop) * 10000 / current.height).toInt()
                    }
                    record(ratio.coerceIn(0, 10000), true)
                }
                val fallback = if (fromEnd) chapterTop + (current.height - scroll.ViewportSize.Height).coerceAtLeast(0.0)
                    else chapterTop + pos / 10000.0 * current.height
                val wanted = turns.Align(fallback, if (fromEnd) current.bounds.Current else null)
                // Saved near the foot of a chapter? The following chapter may
                // still be loading. Finish restoring once it adds enough space.
                restoring = wanted > limit + 0.5 && sections.last().page.Next >= 0
                val target = wanted.coerceIn(0.0, limit)
                if (kotlin.math.abs(target - scroll.OffsetY) > 0.1) scroll.JumpTo(0.0, target)
                lastY = scroll.OffsetY
                aligning = false
                // On reopen, the server position is relative to the complete
                // chapter, including the review rows that arrive separately.
                val reviews = current.discussion
                if (!restoring && (!reviews.supported || reviews.ready || reviews.failure.isNotEmpty()))
                    turns.Remember(initial = true)
                if (fromEnd && current.height > 0)
                    record(((lastY - start(current)) * 10000 / current.height).toInt().coerceIn(0, 10000), true)
                if (focus && !covered) paper.Current?.Focus()
                followToc()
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
        val line = y + if (paged) 0.5 else 60.0
        val here = sections.lastOrNull { it.height > 0 && start(it) <= line } ?: return
        chapterTop = start(here)
        turns.Remember()
        val location = ((y - chapterTop) * 10000.0 / here.height + 0.5).toInt().coerceIn(0, 10000)
        if (current !== here) {
            centerOn(here)
            tocPage = page.Index / tocSize
            record(location, true)
            if (panel !== here) panel?.discussion?.close()
            Root?.RequestAfterLayout { if (IsMounted) followToc() }
        } else if (pos != location) record(location, false)
    }

    private fun record(position: Int, now: Boolean) {
        pos = position
        showPosition()
        val stamp = ++sequence
        saveError = ""
        saveLabel = if (session.IsLocal) "保存中" else "同步中"
        session.Save(book, page, position, now) { failure ->
            if (stamp == sequence && IsMounted) {
                saveError = failure
                saveLabel = if (session.IsLocal) (if (failure.isEmpty()) "已保存" else "保存失败")
                    else if (failure.isEmpty()) "已同步" else "同步失败"
            }
        }
    }

    private fun preloadNeighbours() {
        preload(previous)
        preload(next)
    }

    private fun preload(edge: Neighbour) {
        if (leaving || edge.pending >= 0) return
        val owner = current
        val index = if (edge.forward) page.Next else page.Previous
        if (index < 0 || (if (edge.forward) index <= page.Index else index >= page.Index) ||
            sections.any { it.page.Index == index }) return
        edge.failure = ""
        edge.pending = index
        session.Preload(book.Id, index, edge.forward, { received ->
            if (IsMounted && !leaving && current === owner && edge.pending == index) {
                edge.pending = -1
                val part = section(received)
                sections = if (edge.forward) sections + part else listOf(part) + sections
                if (edge.forward) updateTailSpace()
                part.discussion.attach(received)
                repaintMarks()
                if (jumpIndex == index) jump(part, jumpFromEnd)
                else if (restoring && edge.forward) locatePage(false)
            }
        }, { reason ->
            if (IsMounted && !leaving && current === owner && edge.pending == index) {
                edge.pending = -1
                edge.failure = reason
                if (jumpIndex == index) failedJump(reason)
            }
        })
    }

    // All paths (scrolling, pagination, TOC, bookmark and direct navigation)
    // keep the same three-section window. Server indices can skip volumes.
    private fun centerOn(target: ChapterSection) {
        if (current === target) return
        session.CancelPreloads()
        previous.reset()
        next.reset()
        current = target
        val before = sections.firstOrNull { it.page.Index == page.Previous }
        val after = sections.firstOrNull { it.page.Index == page.Next }
        for (part in sections) {
            if (part === target || part === before || part === after) continue
            if (panel === part) panel = null
            part.discussion.dispose()
        }
        sections = listOfNotNull(before, target, after)
        // The old tail may have been the full-height end of the book. Reserve
        // room before layout can clamp the offset to the new, shorter extent.
        updateTailSpace()
        preloadNeighbours()
    }

    private fun jump(target: ChapterSection, fromEnd: Boolean = false) {
        turns.ResetPosition()
        problem = ""
        compactToc = false
        loading = false
        jumpIndex = -1
        val changed = target !== current
        centerOn(target)
        repaintMarks()
        tocPage = page.Index / tocSize
        needle = ""
        if (!fromEnd && destination == null && (changed || pos != 0)) record(0, true)
        panel?.discussion?.close()
        locatePage(true, fromEnd)
    }

    private fun go(index: Int, fromEnd: Boolean = false) {
        if (index < 0 || loading || leaving) return
        stopVoice()
        turns.Cancel()
        scroll.Stop()
        showType = false
        val cached = sections.firstOrNull { it.page.Index == index }
        if (cached != null) { jump(cached, fromEnd); return }
        problem = ""
        loading = true
        jumpIndex = index
        jumpFromEnd = fromEnd
        // Explicit navigation can take over either in-flight prefetch.
        if (previous.pending == index || next.pending == index) return
        session.Chapter(book.Id, index, { received ->
            if (IsMounted && !leaving && jumpIndex == index) {
                val target = section(received)
                target.discussion.attach(received)
                jump(target, fromEnd)
            }
        }, { reason -> failedJump(reason) })
    }

    private fun failedJump(reason: String) {
        destination = null
        jumpIndex = -1
        problem = reason
        loading = false
    }

    private fun cancelLoad() {
        destination = null
        jumpIndex = -1
        session.Cancel()
        for (edge in listOf(previous, next)) {
            if (edge.pending >= 0) {
                edge.pending = -1
                edge.failure = "已取消加载"
            }
        }
        loading = false
    }

    private fun toggleToc(remember: Boolean = true) {
        val opening = !tocVisible
        showType = false
        if (!viewport.bothPanels) discussion.close()
        if (viewport.dockToc) {
            pinnedToc = opening
            if (remember && !settings.SavePinnedToc(opening)) problem = "目录栏设置只在当前会话有效。"
        } else compactToc = opening
        if (opening) { needle = ""; tocPage = page.Index / tocSize }
        locatePage(true)
    }

    private fun returnToShelf() {
        if (leaving) return
        stopVoice()
        leaving = true
        cancelLoad()
        session.Flush { failure ->
            if (failure.isEmpty()) back(book)
            else { leaving = false; saveError = failure }
        }
    }

    private fun showSearch() {
        if (sheetVisible || notes.visible || discussion.pictures.viewing) return
        // A docked directory stays mounted but is inert while settings is open.
        showType = false
        if (!tocVisible) toggleToc(remember = false)
        Root?.RequestAfterLayout { if (IsMounted && !floatingPanel) filter.Current?.Focus() }
    }

    fun dismissReviewSheet(): Boolean {
        if (discussion.pictures.dismiss()) return true
        if (!sheetVisible) return false
        reviewSheet.Dismiss()
        return true
    }

    fun navigateBack() {
        when {
            leaving -> return
            notes.visible -> notes.back()
            selection -> selectionAction("")
            discussion.pictures.dismiss() -> return
            sheetVisible && !discussion.hasExpandedReplies -> reviewSheet.Dismiss()
            loading -> cancelLoad()
            problem.isNotEmpty() -> problem = ""
            discussion.visible -> discussion.back()
            showType -> toggleSettings()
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
        if (event.IsComposing || event.DefaultPrevented || sheetVisible || discussion.pictures.viewing || notes.visible) return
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
            "ArrowRight" -> if (paged) turns.Turn(true) else go(page.Next)
            "ArrowLeft" -> if (paged) turns.Turn(false) else go(page.Previous)
            "PageDown" -> turns.Turn(true)
            "PageUp" -> turns.Turn(false)
            else -> return
        }
        event.PreventDefault()
    }

    private fun toggleDiscussion() {
        showType = false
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
        symbol(if (palette.dark) "sun" else "moon", if (palette.dark) "切换为浅色" else "切换为深色") {
            switchNight()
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
            symbol("bookmark", "书签与笔记") { openNotes() }.id("bookmarks")
                .pressed(notes.visible).disabled { loading || leaving }
            if (compact) Button("Aa") { toggleSettings() }.size(48).fontSize(18).classes("quiet")
                .pressed(showType).id("typeset").accessibilityLabel("阅读设置")
            else {
                typeControls()
                symbol("settings", "阅读设置") { toggleSettings() }.id("reading-settings").pressed(showType)
            }
        }.toolbar("阅读工具").key("reader-bar").covered(sheetVisible || discussion.pictures.viewing || notes.visible, keepVisible = true)
    }

    private fun UiScope.settingsWindow() {
        val landscape = compact && viewport.width >= 680 && viewport.height < 500
        val portraitSwitch = settings.Orientation != null
        val tight = portraitSwitch && (landscape || viewport.height < 650)
        val panelWidth = if (landscape) 740 else 384
        val inset = if (viewport.width < 350) 10 else 16
        val panelHeight = when {
            landscape -> 288
            !compact -> 414
            System.OperatingSystem.IsIOS() -> 540
            else -> 516
        } + when {
            !portraitSwitch -> 0
            tight -> 18
            else -> 64
        }
        VStack {
            Button("") { toggleSettings() }.id("dismiss-settings").accessibilityLabel("关闭阅读设置")
                .css("position:absolute;left:0;top:0;width:100%;height:100%;background-color:#00000030;border-radius:0")
            ScrollView(settingsScroll) {
                HStack {
                    Text("阅读设置").classes("heading")
                    Spacer()
                    if (landscape) typeControls()
                    symbol("x", "关闭阅读设置") { toggleSettings() }.id("close-settings")
                }.fillWidth().fixed()
                if (compact && !landscape) HStack(2) {
                    typeControls()
                }.fillWidth().fixed().css("justify-content:space-between;margin:3px 0 5px")
                paperPicker(palette, papers.automatic, landscape) { changePaper(it) }
                if (landscape) HStack(24) {
                    VStack { turnChoices() }.expanded()
                    VStack { turnSwitches() }.expanded()
                }.fillWidth().fixed().css("margin-top:8px")
                else {
                    turnChoices()
                    VStack {}.height(1).fillWidth().classes("rule").fixed().css("margin-top:8px")
                    turnSwitches()
                }
            }.id("settings-panel").classes(if (tight) "settingsPanel tightSwitches" else "settingsPanel").fixed().fillWidth()
                .height(panelHeight)
                .css("max-height:100%;max-width:${panelWidth}px;padding:8px ${inset}px 12px")
                .configureElement { it.Role = Role.Dialog; it.AriaLabel = "阅读设置" }
        }.key("settings-window").fillWidth().fillHeight().css("position:absolute;top:0;left:0;z-index:5")
            .css(if (compact) "align-items:center;padding:6px" else "align-items:flex-end;padding:10px 18px")
    }

    private fun UiScope.turnChoices() {
        Text("翻页方式").classes("label").css("margin:7px 0 10px")
        HStack(6) {
            turnChoice("curl", "仿真", "book-open")
            turnChoice("cover", "左右", "layers")
            turnChoice("vertical", "上下", "arrow-down-up")
            turnChoice("slide", "平移", "move-horizontal")
        }.fixed().fillWidth()
        Text(when (turnMode) {
            "curl" -> "横向滑动，像翻纸书一样卷起书页"
            "cover" -> "横向滑动，当前页覆盖在下一页上"
            "slide" -> "横向滑动，两页同步平移"
            else -> "上下连续滚动，自动衔接下一章"
        }).classes("hint").fixed().css("margin-top:10px")
    }

    private fun UiScope.turnSwitches() {
        if (settings.Orientation != null) {
            turnSwitch("phone-portrait", "手机阅读时锁定竖屏", "仅窄长屏生效，返回书架后解除", phonePortrait, true) {
                configureTurns(portrait = !phonePortrait)
            }
        }
        turnSwitch("tap-turn", "点击屏幕翻页", "点左侧上一页，点右侧下一页", tapTurn, true) {
            configureTurns(tap = !tapTurn)
        }
        val volumeHint = when {
            !settings.HasButtons -> "此设备可用 Page Up / Page Down"
            System.OperatingSystem.IsIOS() -> "增大上一页，减小下一页。随系统音量变化，达到上下限时无效。"
            else -> "音量＋上一页，音量－下一页"
        }
        turnSwitch("volume-turn", "音量键翻页", volumeHint, settings.HasButtons && volumeTurn, settings.HasButtons) {
            configureTurns(volume = !volumeTurn)
        }
    }

    private fun UiScope.turnChoice(value: String, label: String, icon: String) {
        val selected = turnMode == value
        Button(action = { configureTurns(mode = value) }) {
            VStack(6) {
                Icon(icon).size(19)
                Text(label).fontSize(14)
            }.css("align-items:center")
        }.expanded().classes(if (selected) "turnChoice selected" else "turnChoice")
            .id("turn-$value").pressed(selected).accessibilityLabel(label)
    }

    private fun UiScope.turnSwitch(id: String, title: String, hint: String, enabled: Boolean,
                                   available: Boolean, toggle: () -> Unit) {
        Button(action = toggle) {
            HStack(10) {
                VStack(3) {
                    Text(title).fontSize(15)
                    Text(hint).classes("hint").fillWidth()
                }.expanded().css("min-width:0")
                HStack {
                    VStack {}.size(18).cornerRadius(9).classes("switchKnob")
                }.fixed().classes(if (enabled) "switchTrack checked" else "switchTrack")
            }.fillWidth().css("align-items:center")
        }.id(id).classes("turnOption").fillWidth().disabled { !available }
            .accessibilityLabel(title).configureElement {
                it.Role = Role.Switch
                it.Attributes["aria-checked"] = if (enabled) "true" else "false"
            }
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
            .covered(floatingPanel, keepVisible = true)
            .css(if (overlay) "width:100%" else "width:${viewport.tocWidth}px")
            .padding(horizontal=if (overlay) ((viewport.width - 520) / 2).coerceAtLeast(16) else 13, vertical=if (overlay) 6 else 18)
            .configureElement { it.Role = Role.Navigation; it.AriaLabel = "章节目录" }
    }

    private fun UiScope.neighbourStatus(edge: Neighbour) {
        val key = if (edge.forward) "next" else "previous"
        val title = if (edge.forward) "下一章" else "上一章"
        if (edge.failure.isNotEmpty()) {
            HStack(10) {
                Icon("circle-alert").size(15)
                Text("${title}加载失败　${edge.failure}").classes("note").expanded().single()
                Button("重试") { preload(edge) }.classes("outline").id("retry-$key")
            }.key("$key-error").fillWidth().fixed().id("$key-error").height(72)
                .css("max-width:764px;padding:0 ${if (pageWidth < 600) 16 else 48}px;align-items:center")
        } else if (edge.pending >= 0) {
            // Keep the retry and loading rows equal in height, including
            // when they are mounted above the current chapter.
            Text("正在加载$title…").classes("hint").height(72).css("padding:23px 0 31px;text-align:center")
                .id("loading-$key").key("loading-$key").fixed()
        }
    }

    private fun UiScope.article() {
        ScrollView(scroll) {
            val width = pageWidth
            if (!paged) neighbourStatus(previous)
            for (part in sections) part.article(this, part === current, song, fontPx, width)
            if (paged) {
                // Let the final partial page reach the top without clipping or
                // repeating the end of the previous page.
                VStack {}.fillHeight().fixed().key("page-tail")
            } else {
                neighbourStatus(next)
                if (tailSpace > 0) VStack {}.height(tailSpace).fixed().key("short-tail")
            }
        }.id("article").ref(paper).expanded().fillWidth().key("article")
            .css("align-items:center;min-height:0;min-width:0;outline:none")
            .css(if (floatingPanel) "overflow:hidden" else "")
            .css(if (paged) "touch-action:pan-x" else "")
            .configureElement { it.TabIndex = 0; it.AriaLabel = "章节正文"; turns.Configure(it) }.onScroll { moved() }
    }

    // Keep both saving and failure states out of the scroll viewport's layout.
    // Even a brief change in its height triggers a new page alignment.
    private fun UiScope.syncNotice() {
        val width = minOf(if (leaving) 184 else 520, pageWidth - 16)
        val narrow = width < 440
        HStack(if (narrow) 4 else 8) {
            Icon(if (leaving) "clock" else "circle-alert").size(16).fixed()
            if (leaving) Text("正在保存阅读进度").id("reader-status")
            else {
                VStack(1) {
                    Text(if (session.IsLocal) "进度未保存" else "进度未同步").bold().single()
                    Text(saveError).classes("hint").single()
                }.expanded().css("min-width:0").id("reader-status").configureElement { it.Role = Role.Alert }
                Button(if (narrow || session.IsLocal) "重试" else "重试同步") { record(pos, true) }
                    .classes("command").id("retry-sync").accessibilityLabel("重试同步")
                Button("直接返回") { back(book) }.classes("quiet command").id("leave-unsynced")
                symbol("x", "关闭同步提示") { saveError = "" }.id("dismiss-sync")
            }
        }.key("sync-notice").id("sync-notice").classes("syncNotice")
            .width(width).height(if (leaving) 40 else 54).css("left:${(pageWidth - width) / 2}px")
    }

    private fun UiScope.footer() {
        val caption = if (session.IsSample) "试读模式" else if (session.IsLocal)
            saveLabel.ifBlank { "本地阅读" } else saveLabel.ifBlank { "已连接" }
        if (compact) {
            HStack(4) {
                symbol("chevron-left", "上一章") { go(page.Previous) }.id("prev").disabled { page.Previous < 0 || loading }
                VStack {
                    Text { positionLabel }.fillWidth().single().classes("secondary").id("position")
                        .css("text-align:center;font-size:14px")
                    Text(caption)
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
                Icon(if (session.IsSample || session.IsLocal) "book" else "cloud").size(14)
                Text(caption).id("sync")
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
            item("阅读设置…") { toggleSettings() }
        }) {
            group("阅读") {
                item("书签与笔记", enabled = !loading && !leaving) { openNotes() }
                item("返回书架") { returnToShelf() }
                item("查找章节", "Meta+F") { showSearch() }
                item("上一章", enabled = previous >= 0 && !loading) { go(previous) }
                item("下一章", enabled = next >= 0 && !loading) { go(next) }
            }
        }
    }

    override fun body() = ui {
        effect(palette.dark, appearance.mode) { appearance.systemBars(palette.dark) }
        effect(appearance.mode, page.Index, fontPx, tocVisible, loading, discussion.visible) { menus() }
        effect(turnMode, volumeTurn, covered, discussion.visible, loading, leaving, problem, palette.key, fontPx) { syncTurns() }
        // Keep offscreen sheet travel and overlay padding out of the window's
        // scroll range. Only the article and the individual lists can scroll.
        VStack {
            readerToolbar()
            if (problem.isNotEmpty() || loading) {
                HStack(8) {
                    Icon(if (loading) "clock" else "circle-alert").size(15)
                    Text(if (loading) "正在加载正文" else problem).single().expanded().id("reader-status")
                    if (loading) Button("取消") { cancelLoad() }.classes("command")
                    else Button("关闭") { problem = "" }.classes("command")
                }.padding(horizontal=if (compact) 8 else 24).height(if (compact) 48 else 40).fixed().classes("notice")
            }
            HStack {
                if (tocVisible && viewport.dockToc) contents()
                VStack {
                    VStack {
                        article()
                        if (paged) node(turns.Layer())
                        if ((leaving || saveError.isNotEmpty()) && !loading && problem.isEmpty() && !covered)
                            syncNotice()
                    }.expanded().fillWidth().classes("paperBody").css("min-height:0;overflow:hidden;position:relative")
                    footer()
                }.key("reading-pane").expanded().fillHeight().css("min-width:0").covered(covered, keepVisible = floatingPanel)
                if (tocVisible && !viewport.dockToc) contents()
                if (discussion.visible) discussion.panel(this, viewport, reviewSheet)
                if (showType) settingsWindow()
                if (selection && !covered && !discussion.visible) {
                    VStack {
                        notes.actions(this) { selectionAction(it) }
                    }.key("selection-layer").fillWidth().css("position:absolute;bottom:62px;left:0;align-items:center;z-index:4")
                }
                if (notes.visible) notes.panel(this, viewport)
            }.key("reading-body").expanded().css("min-height:0;align-items:stretch;position:relative")
                .covered(discussion.pictures.viewing, keepVisible = true)
            if (discussion.pictures.viewing) discussion.pictures.overlay(this, viewport)
        }.screen(appearance, viewport, palette).css("overflow:clip").onKeyDown { keyPress(it) }
    }
}
