package Legado.Paging

import AwAUI.Platform.IReducedMotionPreference
import AwAUI.UI.*
import System.Diagnostics.Stopwatch
import System.Math
import kotlin.clr.byref
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal fun Element.reducedMotion() =
    Root?.Platform?.Get<IReducedMotionPreference>()?.PrefersReducedMotion == true

// Release the exact subscription when a drag interrupts an animation.
internal class FrameClock {
    private var unsubscribe: (() -> Unit)? = null
    fun start(host: UIHost, tick: (UIHost, Float) -> Unit) {
        stop()
        val start = Stopwatch.GetTimestamp()
        val link = host.FrameCompleted.subscribe {
            tick(it, Stopwatch.GetElapsedTime(start).TotalMilliseconds.toFloat())
        }
        unsubscribe = { link.close() }
        host.RequestFrame()
    }

    fun stop() {
        unsubscribe?.invoke()
        unsubscribe = null
    }
}

class ReviewSheet(private val bottomGap: Int = 6, private val close: () -> Unit) {
    val Panel = Ref<Element>()
    val Scrim = Ref<Element>()
    // Forms restrict dragging to the header so cursor and selection gestures
    // in a text field never dismiss the panel.
    val DragHandle = Ref<Element>()
    private var gestureTarget: Element? = null
    private val pan = PanGestureRecognizer().apply {
        MaxDistance = 12f
        LockAxis = true
    }
    private var panel: Element? = null
    private var scrim: Element? = null
    private val clock = FrameClock()
    private var dragging = false
    private var horizontal = false
    private var closing = false
    private var travel = 0f
    private var offset = 0f
    private var initial = 0f

    init {
        pan.Started.subscribe { begin(it) }
        pan.Changed.subscribe { move(it) }
        pan.Ended.subscribe { end(it) }
        pan.Cancelled.subscribe { if (dragging) settle(false) }
    }

    fun Layout(animate: Boolean = true) {
        val view = Panel.Current
        val shade = Scrim.Current
        if (view?.IsAttached != true || shade?.IsAttached != true) {
            if (panel != null) Dispose()
            return
        }
        val height = view.BoundingRect.Height
        if (height <= 0f) return
        val distance = height + bottomGap + view.Root!!.Host!!.Window.SafeAreaInsets.Bottom.toFloat()
        if (panel === view && scrim === shade) {
            if (abs(travel - distance) > 1f) {
                travel = distance
                if (!closing) settle(false)
            }
            return
        }
        Dispose()
        panel = view
        scrim = shade
        travel = distance
        gestureTarget = DragHandle.Current ?: view
        gestureTarget?.AddGestureRecognizer(pan)
        if (animate) {
            applyOffset(1f)
            settle(false)
        } else applyOffset(0f)
    }

    // The ScrollView consumes downward input until the list reaches its top.
    private fun begin(e: PanEvent) {
        if (closing || panel == null) return
        horizontal = abs(e.Total.X) > abs(e.Total.Y)
        if ((if (horizontal) e.Total.X else e.Total.Y) <= 0f) return
        clock.stop()
        dragging = true
        initial = offset
        move(e)
    }

    private fun move(e: PanEvent) {
        val view = panel ?: return
        if (!dragging) return
        val progress = if (horizontal) e.Total.X / view.BoundingRect.Width else e.Total.Y / travel
        applyOffset(initial + max(0f, progress))
    }

    private fun end(e: PanEvent) {
        val view = panel ?: return
        if (!dragging) return
        move(e)
        val distance = if (horizontal) e.Total.X else e.Total.Y
        val speed = if (horizontal) e.Velocity.X else e.Velocity.Y
        val threshold = min(112f, (if (horizontal) view.BoundingRect.Width else view.BoundingRect.Height) * .24f)
        settle(distance >= threshold || distance >= 24f && speed >= 650f)
    }

    fun Dismiss() {
        if (closing) return
        if (panel == null) close() else settle(true)
    }

    private fun settle(dismiss: Boolean) {
        clock.stop()
        dragging = false
        closing = dismiss
        val target = if (dismiss) 1f else 0f
        initial = offset
        val distance = abs(target - initial)
        val host = panel?.Root?.Host
        if (host == null || panel?.reducedMotion() == true || distance < .001f) {
            finish(target)
            return
        }
        val duration = max(100f, (if (dismiss) 185f else 245f) * sqrt(distance))
        clock.start(host) { owner, elapsed ->
            val t = elapsed / duration
            if (t >= 1f) finish(target)
            else {
                val eased = if (closing) t * t else 1f - (1f - t) * (1f - t) * (1f - t)
                applyOffset(initial + (target - initial) * eased)
                owner.RequestFrame()
            }
        }
    }

    private fun applyOffset(value: Float) {
        offset = value.coerceIn(0f, 1f)
        // Move layout too so clipping and hit testing follow the sheet.
        val bottom = bottomGap - Math.Round((offset * travel).toDouble()).toInt()
        panel?.SetStyleOverride("bottom", "${bottom}px")
        var props = VisualProps()
        props.Opacity = 1f - offset
        scrim?.SetVisualOverride(byref(props))
    }

    private fun finish(target: Float) {
        clock.stop()
        applyOffset(target)
        if (closing) close()
    }

    fun Dispose() {
        clock.stop()
        dragging = false
        closing = false
        gestureTarget?.RemoveGestureRecognizer(pan)
        gestureTarget = null
        panel?.SetStyleOverride("bottom", null)
        scrim?.ClearVisualOverride()
        panel = null
        scrim = null
    }
}
