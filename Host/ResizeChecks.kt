package awalegado

import AwAUI.Point
import AwAUI.Color
import AwAUI.Size
import AwAUI.Headless.HeadlessPlatformSettings
import AwAUI.Headless.HeadlessWindow
import AwAUI.Platform.*
import AwAUI.UI.UIHost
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
    private var timestamp = 0
    private fun get(id: String) = checkNotNull(locate(host.Root.RootElement, id)) { "Missing $id" }

    private fun resize(size: Size, area: Thickness = Thickness.Zero, scale: Double = 1.0) {
        window.Resize(size, scale)
        window.SendSafeArea(area)
        repeat(5) { pump() }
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
            if (phase == RawPointerEventType.Move) PointerButtons.None else PointerButtons.Left,
            if (phase == RawPointerEventType.Up) PointerButtons.None else PointerButtons.Left,
            KeyModifiers.None, TimeSpan.FromMilliseconds(timestamp.toDouble()), 1f, 0f, 0f, false)
        window.SendPointer(byref(event))
        pump()
    }

    private fun tap(id: String) {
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
        fun checkForm(split: Boolean) {
            val width = window.ClientSize.Width - window.SafeAreaInsets.Left.toFloat() - window.SafeAreaInsets.Right.toFloat()
            val form = get("login-scroll").BoundingRect
            check(abs(form.Width - (if (split) width / 2f else width)) <= 1f) { "Login column $form in $width" }
            check(get("address") === address)
            for (id in listOf("appearance-dark", "address", "connect", "sample")) visible(id)
            check(get("sample").BoundingRect.Height >= 44f)
        }
        try {
            settings.SetPointerCapabilities(PointerCapability.Coarse, PointerCapability.Coarse)
            resize(Size(1920f, 1080f))
            checkForm(true)
            resize(Size(1025f, 769f), scale = 2.0)
            checkForm(true)
            saveFrame(host, "$prefix-tablet-login.png")
            resize(Size(789f, 592f))
            checkForm(false)
            resize(Size(844f, 510f))
            checkForm(true)
            resize(Size(888f, 550f), Thickness(22.0, 16.0, 22.0, 24.0))
            checkForm(true)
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

    fun reviewSheets(app: Home, settings: HeadlessPlatformSettings) {
        val primary = settings.PrimaryPointerCapability
        val any = settings.AnyPointerCapability
        val article = get("article")
        val scroll = checkNotNull(article.ScrollController)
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
            resize(Size(390f, 844f), Thickness(0.0, 47.0, 0.0, 34.0))
            scroll.JumpTo(0.0, 60.0)
            repeat(3) { pump() }
            val offset = scroll.OffsetY
            tap("review-2")
            opened()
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
            visible("review-back")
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
        } finally {
            settings.SetPointerCapabilities(primary, any)
            resize(original)
            scroll.JumpTo(0.0, 0.0)
            repeat(3) { pump() }
        }
        println("PASS floating comments, scroll handoff, pull, right swipe and iOS edge back")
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
            if (mode == "curl") {
                resize(Size(844f, 390f))
                tap("typeset")
                visible("tap-turn")
                visible("turn-slide")
                tap("close-settings")
                resize(portrait)
                check(abs(scroll.OffsetY - y) < 2) { "Rotation lost the page: $y -> ${scroll.OffsetY}" }
            }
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
        tap("typeset")
        tap("turn-vertical")
        tap("close-settings")
        check(get("article") === article)
        resize(original)
        println("PASS page gestures, mode changes, rotation and tap settings")
    }

    fun reading() {
        val article = get("article")
        val scroll = checkNotNull(article.ScrollController)
        val portrait = Size(390f, 844f)
        val bars = Thickness(0.0, 47.0, 0.0, 34.0)
        resize(portrait, bars)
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
        resize(original)
        scroll.JumpTo(0.0, 0.0)
        pump()
        pump()
        println("PASS touch, safe areas, input focus, responsive panels and reading position on resize")
    }
}
