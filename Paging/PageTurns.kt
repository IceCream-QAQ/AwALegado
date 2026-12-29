package Legado.Paging

import AwAUI.Color
import AwAUI.Point
import AwAUI.Rect
import AwAUI.Platform.*
import AwAUI.UI.*
import System.Environment
import System.Math
import System.Numerics.Vector2
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

class PageTurns(
    private val scroll: ScrollController, private val settings: ReadingSettings,
    private val atBoundary: (Boolean) -> Unit
) {
    // Block default flings and keyboard offsets on a paginated viewport.
    private class LockedScroll : NestedScrollConnection() {
        override fun OnPreScroll(available: Vector2, source: ScrollSource) = available
        override fun OnPreFling(velocity: Vector2) = velocity
    }

    private val layer = Ref<Element>()
    private val pan = PanGestureRecognizer().apply { Axis = PanAxis.X; MaxDistance = 10f }
    private val locked = LockedScroll()
    private var gestures: Element? = null
    private var active = false
    private var listening = false
    private var dark = false
    private var lineHeight = 36
    private var paper = Color.White
    private var visibleHeight = Float.MAX_VALUE
    private val anchor = ReadingAnchor(scroll)
    val LineWidthChanged get() = anchor.widthChanged
    private var pageBreak: Double? = null
    private val clock = FrameClock()
    private var pointer = 0L
    private var pressedAt = 0.0
    private var start = Point(0f, 0f)
    private var tap = false
    private var drag = false
    private var lastWheel = 0L
    private var wheelDelta = 0f
    private var transition: PageTransition? = null
    private var progress = 0f
    private var direction = 0
    private var destination: Leaf? = null

    init {
        pan.Started.subscribe { beginPan(it) }
        pan.Changed.subscribe { continuePan(it) }
        pan.Ended.subscribe { endPan(it) }
        pan.Cancelled.subscribe { Cancel() }
    }

    fun Layer() = PaintSurface { dc, box ->
        if (settings.Paged) {
            val effect = transition
            if (effect != null) effect.paint(dc, box, progress)
            else if (visibleHeight < box.Height)
                dc.FillRect(Rect(box.X, box.Y + visibleHeight, box.Width, box.Height - visibleHeight), paper)
        }
    }.apply {
        Id = "turn-layer"
        Ref = layer
        Style = StyleValue("position:absolute;left:0;top:0;width:100%;height:100%;pointer-events:none;z-index:1")
    }

    fun Configure(article: ElementNode) {
        article.OnPointerDownCapture = { down(it) }
        article.OnPointerMoveCapture = {
            if (it.PointerId != pointer || abs(it.Position.X - start.X) > 8 || abs(it.Position.Y - start.Y) > 8)
                tap = false
        }
        article.OnPointerCancel = { tap = false; drag = false; Cancel() }
        article.OnClickCapture = { click(it) }
        article.OnWheel = { wheel(it) }
    }

    fun Sync(enabled: Boolean, night: Boolean, background: Color, line: Int) {
        active = enabled
        if (!active || paper != background) Cancel()
        paper = background
        dark = night
        lineHeight = line
        val next = if (settings.Paged && active) scroll.Element else null
        if (next !== gestures) {
            gestures?.RemoveGestureRecognizer(pan)
            gestures = next
            next?.AddGestureRecognizer(pan)
        }
        scroll.NestedConnection = if (settings.Paged) locked else null
        scroll.ScrollbarWidth = if (settings.Paged) ScrollbarWidth.None else ScrollbarWidth.Auto
        val listen = active && settings.Volume && settings.HasButtons
        if (listen != listening) {
            listening = listen
            if (listen) settings.Buttons?.Listen { forward ->
                val use = listening && canTurn()
                if (use) Turn(forward)
                use
            } else settings.Buttons?.Listen(null)
        }
        repaint()
    }

    private fun canTurn(): Boolean {
        val article = scroll.Element ?: return false
        return active && article.IsAttached && !article.IsInert &&
            article.Root?.Input?.ActiveTextInputElement == null && scroll.ViewportSize.Height > 0
    }

    fun ResetPosition() {
        anchor.clear()
        pageBreak = null
    }

    fun Target(row: Element, offset: Int) = anchor.target(row, offset)

    fun LinePosition(row: Element, offset: Int) = ReadingAnchor(scroll).target(row, offset)

    fun Remember(initial: Boolean = false) {
        if (!initial || !anchor.valid)
            anchor.capture(minOf(scroll.ViewportSize.Height, visibleHeight).toDouble())
    }

    fun ShiftOrigin(delta: Double) {
        pageBreak = pageBreak?.let { it + delta }
    }

    fun Align(fallback: Double, lastChapter: Element?): Double {
        Cancel()
        visibleHeight = Float.MAX_VALUE
        repaint()
        val line = if (lastChapter != null) null else anchor.resolve(settings.Paged)
        val wanted = line ?: fallback
        pageBreak = if (settings.Paged) line else null
        if (!settings.Paged) return wanted
        val pages = measure(scroll, lineHeight, pageBreak)
        if (pages.isEmpty()) return wanted
        val leaf = if (lastChapter == null) pages[locate(pages, wanted)]
            else pages.lastOrNull { it.chapter === lastChapter } ?: return wanted
        visibleHeight = leaf.height
        return leaf.top
    }

    fun Turn(forward: Boolean) {
        if (!canTurn()) return
        Cancel()
        scroll.Stop()
        if (settings.Paged) {
            if (prepare(forward, .85f)) settle(true) else atBoundary(forward)
        } else {
            val step = max(1.0, scroll.ViewportSize.Height.toDouble() - lineHeight)
            val target = (scroll.OffsetY + (if (forward) step else -step)).coerceIn(0.0, scroll.MaxOffset.Y.toDouble())
            if (abs(target - scroll.OffsetY) < .5) atBoundary(forward)
            else if (scroll.Element?.reducedMotion() == true) scroll.JumpTo(0.0, target)
            else scroll.ScrollTo(0.0, target, ScrollAnimation.Default)
        }
    }

    private fun down(e: PointerEvent) {
        tap = false
        drag = false
        val article = e.CurrentTarget ?: return
        if (!active || e.Button != PointerButtons.Left || e.Modifiers != KeyModifiers.None ||
            article.Root?.Selection?.HasSelection == true) return
        if (settings.Paged && e.Position.Y - article.BoundingRect.Top >= visibleHeight) {
            // Blank space is tappable, but the hidden paragraph must not get focus.
            e.PreventDefault()
            e.StopPropagation()
        } else {
            var element: Element? = e.Target
            while (element != null && element !== article) {
                if (element.IsFocusable || element.Tag == "button") return
                element = element.Parent
            }
        }
        start = e.Position
        pressedAt = e.Timestamp.TotalMilliseconds
        pointer = e.PointerId
        tap = settings.Tap
        drag = settings.Paged
    }

    private fun click(e: PointerEvent) {
        val article = e.CurrentTarget ?: return
        val r = article.BoundingRect
        if (settings.Paged && !e.IsSynthetic && e.Position.Y - r.Top >= visibleHeight) e.StopPropagation()
        if (!tap || !canTurn() || e.IsSynthetic || e.PointerId != pointer || e.DefaultPrevented ||
            article.Root?.Selection?.HasSelection == true || e.Timestamp.TotalMilliseconds - pressedAt > 450) return
        tap = false
        val x = (e.Position.X - r.Left) / r.Width
        if (x <= .35f || x >= .65f) Turn(x >= .65f)
    }

    private fun wheel(e: WheelEvent) {
        if (!settings.Paged || !canTurn() || e.Modifiers != KeyModifiers.None) return
        e.PreventDefault()
        e.StopPropagation()
        val delta = if (abs(e.DeltaX) > abs(e.DeltaY)) e.DeltaX else e.DeltaY
        val now = Environment.TickCount64
        if (delta == 0f || now - lastWheel < 270 || e.MomentumPhase != ScrollPhase.None) return
        if (Math.Sign(wheelDelta) != Math.Sign(delta)) wheelDelta = 0f
        wheelDelta += delta
        if (e.IsPrecise && abs(wheelDelta) < 32) return
        lastWheel = now
        wheelDelta = 0f
        Turn(delta > 0)
    }

    private fun beginPan(e: PanEvent) {
        tap = false
        if (!drag || !canTurn()) { drag = false; return }
        Cancel()
        scroll.Stop()
        val box = scroll.Element!!.BoundingRect
        prepare(e.Total.X < 0, (start.Y - box.Top) / box.Height)
        continuePan(e)
    }

    private fun continuePan(e: PanEvent) {
        if (!drag || destination == null) return
        progress = (e.Total.X * direction / scroll.ViewportSize.Width).coerceIn(0f, 1f)
        repaint()
    }

    private fun endPan(e: PanEvent) {
        if (!drag || !canTurn()) return
        continuePan(e)
        drag = false
        val distance = e.Total.X * direction / scroll.ViewportSize.Width
        val commit = distance >= .22f || distance > .04f && e.Velocity.X * direction > 480
        if (destination != null) settle(commit) else if (commit) atBoundary(direction < 0)
    }

    private fun prepare(forward: Boolean, origin: Float): Boolean {
        direction = if (forward) -1 else 1
        val pages = measure(scroll, lineHeight, pageBreak)
        val i = locate(pages, scroll.OffsetY)
        val next = pages.getOrNull(i - direction) ?: return false
        destination = next
        progress = 0f
        val article = scroll.Element
        val host = article?.Root?.Host
        if (host != null && !article.reducedMotion()) {
            val effect = PageTransition(host, article, pages[i], next, settings.Mode, paper, dark, origin)
            if (effect.ready) transition = effect
        }
        return true
    }

    private fun settle(commit: Boolean) {
        if (commit) {
            val next = destination ?: return
            visibleHeight = next.height
            scroll.JumpTo(0.0, next.top)
        }
        val initial = progress
        val goal = if (commit) 1f else 0f
        val host = scroll.Element?.Root?.Host
        val distance = abs(goal - initial)
        if (transition == null || distance < .01f || host == null) { Cancel(); return }
        val duration = (if (settings.Mode == "curl") 315f else 230f) * sqrt(distance)
        clock.start(host) { _, elapsed ->
            val t = elapsed / duration
            if (t >= 1f || layer.Current?.IsAttached != true) Cancel()
            else {
                progress = initial + (goal - initial) * (1f - (1f - t) * (1f - t) * (1f - t))
                repaint()
            }
        }
        repaint()
    }

    private fun repaint() {
        layer.Current?.MarkDirty(ElementDirtyFlags.Paint)
        layer.Current?.Root?.Host?.RequestFrame()
    }

    fun Cancel() {
        clock.stop()
        destination = null
        transition = null
        repaint()
    }

    fun Dispose() {
        active = false
        if (listening) settings.Buttons?.Listen(null)
        listening = false
        gestures?.RemoveGestureRecognizer(pan)
        gestures = null
        scroll.NestedConnection = null
        Cancel()
    }
}
