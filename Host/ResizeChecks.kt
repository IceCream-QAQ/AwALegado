package awalegado

import AwAUI.Point
import AwAUI.Color
import AwAUI.Size
import AwAUI.Headless.HeadlessPlatformSettings
import AwAUI.Headless.HeadlessWindow
import AwAUI.Platform.*
import AwAUI.UI.UIHost
import AwAUI.UI.Element
import AwAUI.UI.InputElement
import Legado.Paging.ReadingOrientation
import Legado.Paging.ReadingSettings
import System.TimeSpan
import awaui.kotlin.hosting.saveFrame
import kotlin.clr.byref
import kotlin.math.abs

// The sheet stays mounted during the exit animation. Wait for its actual
// visual state so that hit tests and saved frames never race the transition.
internal fun waitForReviews(host: UIHost, closed: Boolean, pump: () -> Unit) {
    for (i in 0..60) {
        val panel = locate(host.Root.RootElement, "reviews")
        if (closed && panel == null) return
        val scrim = locate(host.Root.RootElement, "dismiss-reviews")
        if (!closed && panel != null && (scrim == null || scrim.VisualOverride.IsIdentity)) {
            // FrameCompleted schedules the final layout for the next frame.
            pump()
            return
        }
        pump()
    }
    error("Review panel did not settle, closed=$closed")
}

// Run inside the normal --frames session. Resize the same window so that a
// lost focus, a remounted article or a detached thread cannot pass unnoticed.
internal class ResizeChecks(
    private val host: UIHost, private val window: HeadlessWindow,
    private val prefix: String, private val pump: () -> Unit
) {
    private val original = window.ClientSize
    private val rotations = mutableListOf<Boolean>()
    private var timestamp = 0
    private fun get(id: String) = checkNotNull(locate(host.Root.RootElement, id)) { "Missing $id" }

    private fun resize(size: Size, area: Thickness = Thickness.Zero, scale: Double = 1.0) {
        window.Resize(size, scale)
        window.SendSafeArea(area)
        repeat(5) { pump() }
    }

    // Use the actual selection rectangles as an independent check of the
    // reader's line measurement, including the paragraph's two-space indent.
    private fun textRects(text: Element, start: Int, end: Int): System.Collections.Generic.List<AwAUI.Rect> {
        val selection = host.Root.Selection
        val paragraph = if (text.IsTextNode) checkNotNull(text.Parent) else text
        check(selection.Select(paragraph, start, end))
        val boxes = System.Collections.Generic.List<AwAUI.Rect>()
        check(selection.TryGetSelectionRects(paragraph, boxes))
        selection.Clear()
        return boxes
    }

    private fun characterTop(text: Element, offset: Int) =
        textRects(text, offset, offset + 1)[0].Top - get("article").BoundingRect.Top

    private fun checkInlineReview(number: Int) {
        val row = get("paragraph-0-$number")
        val text = checkNotNull(row.FirstChild)
        val boxes = textRects(text, 0, text.TextContent.length)
        val last = boxes[boxes.Count - 1]
        val badge = get("review-$number").BoundingRect
        check(badge.Width >= 44f && badge.Height >= 44f)
        check(badge.Right <= row.BoundingRect.Right + 1f)
        if (last.Right + badge.Width <= row.BoundingRect.Right + .5f) {
            check(abs(badge.Left - last.Right) < 2f && abs(badge.Center.Y - last.Center.Y) < 5f) {
                "Expected a review after $last, got $badge"
            }
        } else {
            check(abs(badge.Left - row.BoundingRect.Left) < 2f && badge.Center.Y > last.Bottom)
        }
    }

    private fun firstLine(index: Int = 0): () -> Unit {
        val chapter = get("section-$index")
        val top = get("article").BoundingRect.Top
        for (i in 0 until chapter.ChildCount) {
            val row = chapter.Children[i]
            if (!row.HasClass("paragraph-row") || row.BoundingRect.Bottom <= top) continue
            val text = checkNotNull(row.FirstChild)
            for (offset in text.TextContent.indices) {
                val gap = characterTop(text, offset)
                if (gap < -.5f) continue
                val id = checkNotNull(row.Id)
                return {
                    val actual = characterTop(checkNotNull(get(id).FirstChild), offset)
                    check(abs(actual - gap) <= 1.0f) {
                        "$id character $offset moved from $gap to $actual after resize to ${window.ClientSize}"
                    }
                }
            }
        }
        error("No visible prose")
    }

    private fun visible(id: String) {
        val node = get(id)
        val r = node.BoundingRect
        val size = window.ClientSize
        val margin = window.SafeAreaInsets
        check(node.IsVisible && !node.IsInert && r.Left >= margin.Left.toFloat() && r.Top >= margin.Top.toFloat() &&
            r.Right <= size.Width - margin.Right.toFloat() && r.Bottom <= size.Height - margin.Bottom.toFloat()) {
            "$id outside safe area in $size at $r"
        }
        val hit = checkNotNull(host.Root.Input.HitTester?.HitTest(r.Center))
        check(node.IsInclusiveAncestorOf(hit)) {
            "$id obscured in $size by ${hit.Tag}#${hit.Id}, expected at $r, displayed at ${node.GetBoundingClientRect()}"
        }
    }

    private fun touch(phase: RawPointerEventType, point: Point) {
        timestamp += 42
        var event = RawPointerEvent(phase, PointerType.Touch, 3L, point,
            if (phase == RawPointerEventType.Move || phase == RawPointerEventType.Cancel) PointerButtons.None else PointerButtons.Left,
            if (phase == RawPointerEventType.Up || phase == RawPointerEventType.Cancel) PointerButtons.None else PointerButtons.Left,
            KeyModifiers.None, TimeSpan.FromMilliseconds(timestamp.toDouble()), 1f, 0f, 0f, false)
        window.SendPointer(byref(event))
        pump()
    }

    private fun hover(id: String, device: PointerType = PointerType.Mouse) {
        timestamp += 42
        var event = RawPointerEvent(RawPointerEventType.Move, device, 1L, get(id).BoundingRect.Center,
            PointerButtons.None, PointerButtons.None, KeyModifiers.None, TimeSpan.FromMilliseconds(timestamp.toDouble()),
            0f, 0f, 0f, false)
        window.SendPointer(byref(event))
        pump()
    }

    private fun background(id: String) = checkNotNull(get(id).ComputedStyle).BackgroundColor.Value

    // Keep the pointer over the same button through a real layout pass.
    // AwAUI may still consider it hovered, but a finger left no visible cursor.
    private fun checkPointerSwitch(id: String, highlight: String) {
        visible(id)
        val idle = background(id)
        val point = get(id).BoundingRect.Center
        val size = window.ClientSize
        hover(id)
        check(background(id) == Color.Parse(highlight) && background(id) != idle) { "Mouse hover missing on $id" }
        touch(RawPointerEventType.Down, point)
        check(background(id) != idle) { "Touch press missing on $id" }
        touch(RawPointerEventType.Cancel, point)
        resize(Size(size.Width + 2f, size.Height), window.SafeAreaInsets)
        check(background(id) == idle) { "Stale hover on $id after touch cancellation and resize" }
        hover(id)
        check(background(id) == Color.Parse(highlight)) { "Mouse hover did not resume on $id" }
        touch(RawPointerEventType.Down, get(id).BoundingRect.Center)
        touch(RawPointerEventType.Cancel, get(id).BoundingRect.Center)
        resize(size, window.SafeAreaInsets)
        check(background(id) == idle)
    }

    fun tap(id: String) {
        visible(id)
        val point = get(id).BoundingRect.Center
        touch(RawPointerEventType.Down, point)
        touch(RawPointerEventType.Up, point)
        repeat(3) { pump() }
        if (id == "close-reviews") waitForReviews(host, true, pump)
    }

    fun login(settings: HeadlessPlatformSettings) {
        val primary = settings.PrimaryPointerCapability
        val any = settings.AnyPointerCapability
        val address = get("address")
        fun checkForm() {
            val width = window.ClientSize.Width - window.SafeAreaInsets.Left.toFloat() - window.SafeAreaInsets.Right.toFloat()
            val panel = get("library-sheet").BoundingRect
            check(abs(panel.Width - (if (width < 600f) width else 448f)) <= 1f)
            check(get("address") === address)
            for (id in listOf("close-library-sheet", "address", "connect", "account-mode")) visible(id)
            check(get("connect").BoundingRect.Height >= 44f)
        }
        try {
            checkPointerSwitch("connect", "#383838")
            settings.SetPointerCapabilities(PointerCapability.Coarse, PointerCapability.Coarse)
            resize(Size(1920f, 1080f))
            checkForm()
            checkPointerSwitch("close-library-sheet", "#f0f0f0")
            hover("account-mode")
            check(background("account-mode") == Color.White)
            hover("web-mode", PointerType.Pen)
            check(background("web-mode") == Color.Parse("#f0f0f0"))
            tap("remember")
            resize(Size(1918f, 1080f))
            check(get("remember").GetAttribute("aria-checked") == "true")
            check(checkNotNull(get("remember").ComputedStyle).Color.Value == Color.Parse("#525252"))
            tap("remember")
            println("PASS mouse, touch, pen hover, selection and relayout on fine and coarse pointers")
            resize(Size(1025f, 769f), scale = 2.0)
            checkForm()
            saveFrame(host, "$prefix-tablet-login.png")
            resize(Size(789f, 592f))
            checkForm()
            resize(Size(390f, 844f), Thickness(0.0, 47.0, 0.0, 34.0))
            waitForLibrarySheet(host) { pump() }
            checkForm()
            check(abs(get("library-sheet").BoundingRect.Bottom - 844f) < 1.0f)
            check(get("connect").BoundingRect.Bottom <= 810f)
            check(checkNotNull(host.Root.RootElement.ScrollController).MaxOffset.Y < 1f)
            saveFrame(host, "$prefix-connection-safe.png")
            resize(Size(844f, 510f))
            checkForm()
            resize(Size(888f, 550f), Thickness(22.0, 16.0, 22.0, 24.0))
            checkForm()
        } finally {
            settings.SetPointerCapabilities(primary, any)
            resize(original)
        }
        println("PASS login reflow, touch targets and safe areas on window resize")
    }

    fun focusedField() {
        val secret = get("secret")
        resize(Size(320f, 320f))
        visible("secret")
        check(get("secret") === secret && secret.IsFocused)
        resize(original)
        visible("secret")
        check(secret.IsFocused)
    }

    fun shelfSearch(app: Home, settings: HeadlessPlatformSettings) {
        val primary = settings.PrimaryPointerCapability
        val any = settings.AnyPointerCapability
        val folded = Size(390f, 844f)
        val unfolded = Size(800f, 820f)
        val bars = Thickness(0.0, 24.0, 0.0, 16.0)
        val ime = window.HeadlessTextInput
        try {
            settings.SetPointerCapabilities(PointerCapability.Coarse, PointerCapability.Coarse)
            resize(folded, bars)
            tap("toggle-sidebar")
            visible("close-library")
            resize(unfolded, bars)
            val field = get("search") as InputElement
            tap("search")
            ime.Show()
            val changes = ime.ClientChangedCount
            fun checkEditor(secondRow: Boolean) {
                visible("search")
                check(field === get("search") && field.IsFocused && ime.IsKeyboardShown &&
                    ime.ClientChangedCount == changes) { "Shelf reflow interrupted the input method" }
                val row = get("toggle-sidebar").BoundingRect
                check((field.BoundingRect.Top >= row.Bottom) == secondRow)
            }
            checkEditor(true)
            // IME insets reduce the height below 510. Undocking the sidebar
            // makes the content wider, moving the same input to the first row.
            resize(unfolded, Thickness(0.0, 24.0, 0.0, 330.0))
            checkEditor(false)
            ime.Compose("hu", 2)
            pump()
            resize(unfolded, bars)
            checkEditor(true)
            // Also exercise an actual window resize and folding while composing.
            resize(Size(800f, 500f), bars)
            checkEditor(false)
            resize(folded, bars)
            checkEditor(true)
            check(ime.IsComposing)
            ime.CommitComposition("湖")
            repeat(3) { pump() }
            checkEditor(true)
            check(field.Value == "湖" && locate(host.Root.RootElement, "book-2") == null)
            check(app.navigateBack())
            repeat(3) { pump() }
            check(!field.IsFocused && !ime.IsKeyboardShown && field.Value.isEmpty())
        } finally {
            settings.SetPointerCapabilities(primary, any)
            resize(original)
        }
        println("PASS shelf search retains focus, keyboard and composition through IME insets and folding")
    }

    fun pullLibrarySheet() {
        resize(Size(390f, 844f), Thickness(0.0, 47.0, 0.0, 34.0))
        waitForLibrarySheet(host) { pump() }
        val p = get("sheet-header").BoundingRect.Center
        touch(RawPointerEventType.Down, p)
        for (i in 1..8) touch(RawPointerEventType.Move, Point(p.X, p.Y + i * 17f))
        touch(RawPointerEventType.Up, Point(p.X, p.Y + 136f))
        for (i in 0..80) {
            pump()
            if (locate(host.Root.RootElement, "library-sheet") == null) break
        }
        check(locate(host.Root.RootElement, "library-sheet") == null)
        check(!get("shelf").IsInert)
        resize(original)
        checkPointerSwitch("connect-legado", "#f5f5f5")
        println("PASS mobile sheet drag dismissal and return to the shelf")
    }

    private fun checkPanelBounds() {
        fun wheel(id: String) {
            val point = get(id).BoundingRect.Center
            window.TrackpadScroll(point, 800f, 80f, ScrollPhase.Began)
            window.TrackpadScroll(point, 0f, 0f, ScrollPhase.Ended)
            repeat(4) { pump() }
        }
        fun checkBackdrop() {
            val shade = get("dismiss-reviews").GetBoundingClientRect()
            val size = window.ClientSize
            check(abs(shade.Top) < 1f && abs(shade.Left) < 1f &&
                abs(shade.Right - size.Width) < 1f && abs(shade.Bottom - size.Height) < 1f)
        }

        resize(Size(390f, 844f), Thickness(0.0, 47.0, 0.0, 34.0))
        val paper = get("article")
        val scroll = checkNotNull(paper.ScrollController)
        val before = scroll.OffsetY
        tap("typeset")
        visible("settings-panel")
        check(paper.IsInert)
        wheel("settings-panel")
        check(abs(scroll.OffsetY - before) < 1.0)
        tap("close-settings")
        tap("bookmarks")
        visible("marks-panel")
        wheel("marks-panel")
        check(abs(scroll.OffsetY - before) < 1.0)
        tap("close-marks")
        tap("comments")
        waitForReviews(host, false, pump)
        checkBackdrop()
        resize(Size(844f, 390f), Thickness(47.0, 0.0, 47.0, 21.0))
        waitForReviews(host, false, pump)
        visible("reviews")
        checkBackdrop()
        tap("close-reviews")
        tap("typeset")
        visible("settings-panel")
        resize(Size(568f, 320f), Thickness(24.0, 0.0, 28.0, 16.0))
        visible("settings-panel")
        val controls = checkNotNull(get("settings-panel").ScrollController)
        val y = scroll.OffsetY
        wheel("settings-panel")
        check(controls.OffsetY > 0 && abs(scroll.OffsetY - y) < 1.0)
        tap("typeset")
        check(!paper.IsInert)
    }

    fun reviewSheets(app: Home, settings: HeadlessPlatformSettings) {
        val primary = settings.PrimaryPointerCapability
        val any = settings.AnyPointerCapability
        val article = get("article")
        val scroll = checkNotNull(article.ScrollController)
        // Even the offscreen part of a moving sheet must not extend the window.
        val root = checkNotNull(host.Root.RootElement.ScrollController)
        var overflow = 0f
        val monitor = host.FrameCompleted.subscribe {
            overflow = maxOf(overflow, root.MaxOffset.X, root.MaxOffset.Y)
        }
        fun opened() {
            waitForReviews(host, false, pump)
            val box = get("reviews").BoundingRect
            check(box.Top > article.BoundingRect.Top && box.Bottom <= window.ClientSize.Height - window.SafeAreaInsets.Bottom.toFloat())
            check(get("article") === article && article.IsVisible && article.IsInert)
            visible("close-reviews")
        }
        fun closed() {
            waitForReviews(host, true, pump)
            check(get("article") === article && !article.IsInert)
        }
        fun drag(id: String, x: Float, y: Float) {
            val p = get(id).BoundingRect.Center
            touch(RawPointerEventType.Down, p)
            for (n in 1..8) touch(RawPointerEventType.Move, Point(p.X + x * n / 8, p.Y + y * n / 8))
            touch(RawPointerEventType.Up, Point(p.X + x, p.Y + y))
            repeat(2) { pump() }
        }
        try {
            settings.SetPointerCapabilities(PointerCapability.Coarse, PointerCapability.Coarse)
            checkPanelBounds()
            resize(Size(390f, 844f), Thickness(0.0, 47.0, 0.0, 34.0))
            scroll.JumpTo(0.0, 60.0)
            repeat(3) { pump() }
            val offset = scroll.OffsetY
            tap("review-2")
            opened()
            checkPointerSwitch("close-reviews", "#f0f0f0")
            visible("replies-0")
            saveFrame(host, "$prefix-phone-reviews.png")
            drag("review-handle", 0f, 28f)
            opened()
            val list = checkNotNull(get("review-list").ScrollController)
            drag("review-list", 0f, -128f)
            check(list.OffsetY > 0 && abs(scroll.OffsetY - offset) < 1.0)
            drag("review-list", 0f, 148f)
            opened()
            check(list.OffsetY < 1.0)
            tap("replies-0")
            visible("reply-body-0-0")
            check(get("review-list").ScrollController === list && list.OffsetY < 1.0)
            check(get("comment-body-0").IsVisible && get("comment-body-1").IsVisible)
            saveFrame(host, "$prefix-phone-replies.png")
            tap("replies-0")
            check(locate(host.Root.RootElement, "reply-list-0") == null)
            tap("replies-0")
            check(app.edgeBack())
            closed()
            check(abs(scroll.OffsetY - offset) < 1.0)
            tap("comments")
            opened()
            drag("review-list", 0f, 148f)
            closed()
            tap("comments")
            opened()
            drag("review-header", 130f, 0f)
            closed()
            resize(Size(1025f, 769f))
            tap("comments")
            opened()
            check(get("reviews").BoundingRect.Width <= 602f)
            val point = Point(30f, 105f)
            touch(RawPointerEventType.Down, point)
            touch(RawPointerEventType.Up, point)
            closed()
            check(overflow < .5f && abs(root.OffsetX) < .5 && abs(root.OffsetY) < .5) {
                "Reading overlay enlarged the root scroll area by $overflow"
            }
        } finally {
            monitor.close()
            settings.SetPointerCapabilities(primary, any)
            resize(original)
            scroll.JumpTo(0.0, 0.0)
            repeat(3) { pump() }
        }
        println("PASS bounded overlays, isolated scrolling, pull, right swipe and iOS edge back")
    }

    fun papers() {
        val article = get("article")
        val scroll = checkNotNull(article.ScrollController)
        resize(Size(390f, 844f))
        scroll.JumpTo(0.0, 160.0)
        repeat(3) { pump() }
        val y = scroll.OffsetY
        fun checkPaper(key: String, background: String, ink: String) {
            tap("typeset")
            tap("paper-$key")
            check(get("paper-$key").GetAttribute("aria-pressed") == "true")
            check(get("paper-auto").GetAttribute("aria-pressed") == "false")
            tap("close-settings")
            val paragraph = checkNotNull(get("section-0").Children[1].FirstChild)
            check(checkNotNull(paragraph.ComputedStyle).Color.Value == Color.Parse(ink)) { "Wrong ink for $key" }
            check(checkNotNull(window.Framebuffer).GetPixel(4, 140) == Color.Parse(background)) { "Wrong background for $key" }
            check(get("article") === article && abs(scroll.OffsetY - y) < 1.0)
            saveFrame(host, "$prefix-paper-$key.png")
        }
        checkPaper("white", "#ffffff", "#222222")
        checkPaper("paper", "#f3ead7", "#3b3226")
        checkPaper("green", "#cfe6cf", "#233423")
        checkPaper("night", "#141414", "#8f8a80")
        checkPaper("blue", "#dce9f5", "#1f2d3a")
        checkPaper("gray", "#3a3a3c", "#d8d8d8")
        tap("typeset")
        tap("night")
        check(get("paper-blue").HasClass("chosen"))
        tap("night")
        check(get("paper-gray").HasClass("chosen"))
        resize(Size(320f, 568f))
        for (key in listOf("white", "paper", "green", "blue", "gray", "night")) {
            visible("paper-$key")
            check(get("paper-$key").BoundingRect.Width >= 44f)
        }
        tap("paper-auto")
        check(get("paper-auto").GetAttribute("aria-pressed") == "true")
        tap("close-settings")
        resize(original)
        scroll.JumpTo(0.0, 0.0)
        repeat(3) { pump() }
        println("PASS reading palettes, day/night recall, touch targets and unchanged position")
    }

    fun preparePhone(app: Home) {
        val policy = ReadingOrientation { rotations.add(it) }
        app.readingOptions().Orientation = policy
        policy.UpdateScreen(844.0, 390.0, true)
        check(rotations.isEmpty()) { "Shelf requested portrait" }
    }

    fun phoneReading(app: Home) {
        val settings = app.readingOptions()
        val policy = checkNotNull(settings.Orientation)
        val store = checkNotNull(settings.Store)
        check(settings.Portrait && rotations == listOf(true))
        policy.UpdateScreen(390.0, 844.0, true)
        check(rotations.size == 1) { "Rotating a phone reissued its portrait request" }
        policy.UpdateScreen(600.0, 1200.0, true)
        policy.UpdateScreen(740.0, 840.0, true)
        policy.UpdateScreen(480.0, 700.0, true)
        policy.UpdateScreen(390.0, 844.0, false)
        check(rotations == listOf(true, false))
        policy.UpdateScreen(320.0, 512.0, true)
        check(rotations.last())
        policy.UpdateScreen(320.0, 512.0, false)
        check(!rotations.last())
        policy.UpdateScreen(390.0, 844.0, true)
        resize(Size(390f, 844f), Thickness(0.0, 47.0, 0.0, 34.0))
        tap("typeset")
        visible("phone-portrait")
        check(get("phone-portrait").GetAttribute("aria-checked") == "true")
        saveFrame(host, "$prefix-phone-portrait.png")
        tap("phone-portrait")
        check(get("phone-portrait").GetAttribute("aria-checked") == "false")
        check(!rotations.last() && !settings.Portrait)
        check(!ReadingSettings().apply { Load(store, false) }.Portrait)
        resize(Size(844f, 390f), Thickness(47.0, 0.0, 47.0, 21.0))
        policy.UpdateScreen(844.0, 390.0, true)
        check(!rotations.last())
        visible("phone-portrait")
        saveFrame(host, "$prefix-phone-rotation.png")
        visible("volume-turn")
        check(checkNotNull(get("settings-panel").ScrollController).MaxOffset.Y < 1f)
        tap("phone-portrait")
        check(rotations.last() && ReadingSettings().apply { Load(store, false) }.Portrait)
        tap("close-settings")
        rotations.clear()
        resize(original)
    }

    fun returnedToShelf(app: Home) {
        // The notebook check returned to the shelf and reopened the book once.
        check(rotations == listOf(false, true, false)) { "Reader orientation changes: $rotations" }
        app.readingOptions().Orientation = null
        println("PASS reader-only portrait preference, rotation, folding, split screen and shelf restoration")
    }

    fun pageTurns() {
        val article = get("article")
        val scroll = checkNotNull(article.ScrollController)
        val portrait = Size(390f, 844f)
        resize(portrait)
        fun point(x: Float, y: Float = 0.64f): Point {
            val r = article.BoundingRect
            return Point(r.Left + r.Width * x, r.Top + r.Height * y)
        }
        fun press(x: Float, y: Float = 0.64f) {
            touch(RawPointerEventType.Down, point(x, y))
            touch(RawPointerEventType.Up, point(x, y))
            repeat(3) { pump() }
        }
        fun drag(from: Float, to: Float, snapshot: String) {
            touch(RawPointerEventType.Down, point(from))
            for (i in 1..6) touch(RawPointerEventType.Move, point(from + (to - from) * i / 6f))
            if (snapshot.isNotEmpty()) saveFrame(host, "$prefix-$snapshot.png")
            touch(RawPointerEventType.Up, point(to))
            repeat(4) { pump() }
        }
        tap("typeset")
        visible("tap-turn")
        check(locate(host.Root.RootElement, "phone-portrait") == null)
        saveFrame(host, "$prefix-settings.png")
        tap("tap-turn")
        tap("turn-curl")
        tap("close-settings")
        press(0.85f)
        check(scroll.OffsetY < 1.0) { "Disabled tap moved the article" }
        for (mode in listOf("curl", "cover", "slide")) {
            if (mode != "curl") {
                tap("typeset")
                tap("turn-$mode")
                tap("close-settings")
            }
            drag(0.81f, 0.4f, mode)
            val y = scroll.OffsetY
            check(y in 100.0..scroll.ViewportSize.Height.toDouble()) { "$mode did not turn one page: $y" }
            val checkLine = firstLine()
            resize(Size(844f, 390f))
            checkLine()
            if (mode == "curl") {
                tap("typeset")
                visible("tap-turn")
                visible("turn-slide")
                tap("close-settings")
            }
            resize(portrait)
            checkLine()
            check(abs(scroll.OffsetY - y) < 2) { "Rotation lost the page: $y -> ${scroll.OffsetY}" }
            drag(0.12f, 0.62f, "")
            check(scroll.OffsetY < 1.0) { "Reverse $mode failed: ${scroll.OffsetY}" }
        }
        tap("typeset")
        tap("tap-turn")
        tap("close-settings")
        press(.5f)
        check(scroll.OffsetY < 1.0)
        press(.84f)
        check(scroll.OffsetY > 0.0)
        // Tap near the foot, including the blank area of a partial last page.
        var count = 1
        while (count < 10 && get("position").TextContent.contains("第 1 /")) {
            val old = scroll.OffsetY
            press(.98f, .94f)
            check(scroll.OffsetY > old) { "Bottom tap did not advance at $old" }
            count++
        }
        check(get("position").TextContent.contains("第 2 /"))
        press(.02f)
        check(get("position").TextContent.contains("第 1 /"))
        repeat(count - 1) { press(.02f) }
        check(scroll.OffsetY < 1.0)
        // The resized page now begins at a non-standard page boundary.
        // A round trip to the next page must return to that same line.
        press(.84f)
        val checkPage = firstLine()
        resize(Size(844f, 390f))
        checkPage()
        val pinned = scroll.OffsetY
        press(.84f)
        check(scroll.OffsetY > pinned + 1.0)
        press(.02f)
        check(abs(scroll.OffsetY - pinned) < 1.0)
        checkPage()
        tap("typeset")
        tap("turn-vertical")
        tap("close-settings")
        scroll.JumpTo(0.0, 0.0)
        repeat(3) { pump() }
        check(get("article") === article)
        resize(original)
        println("PASS page gestures, mode changes, rotation and tap settings")
    }

    // Start inside chapter two after a fresh open, with no prior scroll history.
    fun pullToPrevious() {
        resize(Size(390f, 844f), Thickness(0.0, 47.0, 0.0, 34.0))
        val article = get("article")
        val box = article.BoundingRect
        val start = Point(box.Center.X, box.Top + 95f)
        val end = Point(start.X, box.Bottom - 75f)
        touch(RawPointerEventType.Down, start)
        for (step in 1..10)
            touch(RawPointerEventType.Move, Point(start.X, start.Y + (end.Y - start.Y) * step / 10))
        touch(RawPointerEventType.Up, end)
        checkNotNull(article.ScrollController).Stop()
        repeat(3) { pump() }
        check(get("article") === article && get("position").TextContent.contains("第 1 /"))
        check(get("section-1").BoundingRect.Top in box.Top..box.Bottom)
        saveFrame(host, "$prefix-reverse.png")
        resize(original)
        println("PASS touch scroll from a resumed chapter into its predecessor")
    }

    fun reading() {
        val article = get("article")
        val scroll = checkNotNull(article.ScrollController)
        val portrait = Size(390f, 844f)
        val bars = Thickness(0.0, 47.0, 0.0, 34.0)
        resize(portrait, bars)
        checkInlineReview(2)
        checkInlineReview(4)
        saveFrame(host, "$prefix-inline-reviews.png")
        for (id in listOf("toc", "comments", "typeset", "next")) {
            visible(id)
            val box = get(id).BoundingRect
            check(box.Width >= 44f && box.Height >= 44f)
        }
        tap("toc")
        check(article.IsInert)
        visible("chapter-search")
        saveFrame(host, "$prefix-phone-toc.png")
        tap("close-toc")
        tap("typeset")
        visible("night")
        visible("larger")
        tap("typeset")
        val center = article.BoundingRect.Center
        touch(RawPointerEventType.Down, center)
        for (step in 1..10) touch(RawPointerEventType.Move, Point(center.X, center.Y - step * 10))
        touch(RawPointerEventType.Up, Point(center.X, center.Y - 100))
        repeat(8) { pump() }
        val offset = scroll.OffsetY
        check(offset > 30.0)
        tap("review-2")
        check(article.IsInert)
        waitForReviews(host, false, pump)
        val thread = get("reviews")
        resize(Size(1440f, 900f))
        check(thread === get("reviews") && !article.IsInert)
        check(get("chapters").BoundingRect.Right <= article.BoundingRect.Left &&
            article.BoundingRect.Right <= thread.BoundingRect.Left)
        saveFrame(host, "$prefix-wide-reviews.png")
        resize(Size(844f, 390f), Thickness(47.0, 0.0, 47.0, 21.0))
        check(get("reviews") === thread)
        waitForReviews(host, false, pump)
        tap("close-reviews")
        visible("back")
        visible("next")
        saveFrame(host, "$prefix-landscape.png")
        resize(Size(768f, 1024f))
        visible("chapter-search")
        check(get("chapters").BoundingRect.Right <= article.BoundingRect.Left)
        resize(portrait, bars)
        check(get("article") === article && abs(scroll.OffsetY - offset) < 2.0) {
            "Resize lost the reading position $offset -> ${scroll.OffsetY}"
        }
        // Start partway through a wrapped line. Each width lays out the
        // original leading character afresh, without accumulating drift.
        val paragraph = get("paragraph-0-2")
        scroll.JumpTo(0.0, scroll.OffsetY + (paragraph.BoundingRect.Top - article.BoundingRect.Top) + 55.0)
        repeat(3) { pump() }
        val initialY = scroll.OffsetY
        val checkLine = firstLine()
        saveFrame(host, "$prefix-line-portrait.png")
        resize(Size(844f, 390f), Thickness(47.0, 0.0, 47.0, 21.0))
        checkLine()
        saveFrame(host, "$prefix-line-landscape.png")
        for (width in listOf(360f, 498f, 539f, 605f, 739f, 768f, 920f, 1160f, 800f, 540f, 320f)) {
            resize(Size(width, 820f))
            checkLine()
            if (width < 540f) checkInlineReview(2)
            if (width == 540f) {
                val row = get("paragraph-0-2")
                check(abs(get("review-2").BoundingRect.Right - row.BoundingRect.Right) < 1f)
                check(get("review-2").BoundingRect.Left >= checkNotNull(row.FirstChild).BoundingRect.Right)
            }
        }
        resize(portrait, bars)
        checkLine()
        check(abs(scroll.OffsetY - initialY) < 1.0)
        // The final line of this chapter is clipped. The first complete
        // prose line in the viewport belongs to the following chapter.
        val chapter = get("section-0")
        val last = (chapter.ChildCount - 1 downTo 0).first { chapter.Children[it].HasClass("paragraph-row") }
        val bottom = chapter.Children[last].BoundingRect.Bottom
        scroll.JumpTo(0.0, scroll.OffsetY + (bottom - article.BoundingRect.Top) - 10.0)
        for (i in 0..120) {
            pump()
            if (locate(host.Root.RootElement, "chapter-1-review-2") != null) break
        }
        val nextLine = firstLine(1)
        resize(Size(904f, 720f))
        nextLine()
        resize(portrait, bars)
        nextLine()
        println("PASS first fully visible line through rotation, folding, repeated reflows and chapter boundaries")
        resize(original)
        scroll.JumpTo(0.0, 0.0)
        pump()
        pump()
        println("PASS touch, safe areas, input focus, responsive panels and reading position on resize")
    }
}
