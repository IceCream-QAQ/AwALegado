package awalegado

import AwAUI.Point
import AwAUI.Size
import AwAUI.Headless.HeadlessPlatformSettings
import AwAUI.Headless.HeadlessWindow
import AwAUI.Platform.*
import AwAUI.UI.UIHost
import System.TimeSpan
import awaui.kotlin.hosting.saveFrame
import kotlin.clr.byref
import kotlin.math.abs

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
        check(node.IsInclusiveAncestorOf(checkNotNull(host.Root.Input.HitTester?.HitTest(r.Center)))) {
            "$id obscured in $size"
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
        val thread = get("reviews")
        resize(Size(1440f, 900f))
        check(thread === get("reviews") && !article.IsInert)
        check(get("chapters").BoundingRect.Right <= article.BoundingRect.Left &&
            article.BoundingRect.Right <= thread.BoundingRect.Left)
        saveFrame(host, "$prefix-wide-reviews.png")
        resize(Size(844f, 390f), Thickness(47.0, 0.0, 47.0, 21.0))
        check(get("reviews") === thread)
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
