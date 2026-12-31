package awalegado

import AwAUI.Platform.PointerButtons
import AwAUI.Platform.PointerType
import AwAUI.Platform.Thickness
import AwAUI.UI.Node
import AwAUI.UI.PointerEvent
import AwAUI.UI.UIRoot
import awaui.kotlin.*
import kotlin.math.ceil

// The host supplies logical dimensions. Keep the system bars outside every
// screen's content, including the login surface and transient panels.
internal class Viewport {
    var width by state(1120)
        private set
    var height by state(720)
        private set
    var padding by state("")
        private set
    var bottomInset by state(0)
        private set
    // A tablet can fit a navigation rail and still need touch-sized controls.
    // Decide each region independently instead of inferring a device type.
    private var touch by state(false)
    val compact get() = width < 880 || height < 510 || touch
    val dockLibrary get() = width >= 768 && height >= 510
    val libraryWidth get() = (width / 5).coerceIn(if (compact) 224 else 208, 252)
    val dockToc get() = width >= 740 && height >= 420
    val dockReviews get() = !touch && width >= 800 && height >= 420
    val bothPanels get() = width >= 1280 && height >= 510
    val tocWidth get() = (width / 5).coerceIn(234, 300)
    val reviewsWidth get() = (width * 28 / 100).coerceIn(322, 420)

    fun observe(root: UIRoot): () -> Unit {
        val host = checkNotNull(root.Host)
        fun measure(area: Thickness) {
            touch = root.HasCoarsePrimaryPointer
            val size = root.ViewportSize
            if (size.Width <= 0 || size.Height <= 0) return
            val left = ceil(area.Left).toInt()
            val top = ceil(area.Top).toInt()
            val right = ceil(area.Right).toInt()
            val bottom = ceil(area.Bottom).toInt()
            bottomInset = bottom
            width = (size.Width.toInt() - left - right).coerceAtLeast(1)
            height = (size.Height.toInt() - top - bottom).coerceAtLeast(1)
            padding = if (area.IsZero) "" else "padding:${top}px ${right}px ${bottom}px ${left}px"
        }
        measure(host.Window.SafeAreaInsets)
        val layout = root.LayoutCompleted.subscribe { measure(host.Window.SafeAreaInsets) }
        val safe = host.SafeAreaChanged.subscribe { measure(it) }
        return { layout.close(); safe.close() }
    }
}

// AwAUI can synthesize mouse enter/leave at the last touch position after
// layout. Only actual pointer moves and presses should change the input mode.
// The window root keeps that mode across screens without rebuilding the view.
private fun trackPointer(event: PointerEvent, moving: Boolean) {
    if (event.IsSynthetic) return
    val root = event.CurrentTarget?.Root?.RootElement ?: return
    val hover = event.PointerType == PointerType.Mouse ||
        (moving && event.PointerType == PointerType.Pen && event.Buttons == PointerButtons.None && event.Pressure == 0f)
    if (hover != (root.GetAttribute("data-hover") != null))
        root.SetAttributeOverride("data-hover", if (hover) "" else null)
}

internal fun <N : Node> N.screen(appearance: Appearance, viewport: Viewport, paper: ReadingPaper? = null) =
    classes(appearance.classesFor(paper?.dark ?: appearance.dark) +
        (if (paper == null) "" else " paper-${paper.key}") +
        (if (viewport.compact) " compact" else "")).css(viewport.padding)
        .configureElement {
            it.OnPointerDownCapture = { event -> trackPointer(event, moving = false) }
            it.OnPointerMoveCapture = { event -> trackPointer(event, moving = true) }
        }

// Keep the scrolling surface mounted behind a compact panel so closing it
// restores the original position without reloading its contents.
internal fun <N : Node> N.covered(hidden: Boolean, keepVisible: Boolean = false): N {
    if (hidden) css(if (keepVisible) "pointer-events:none" else "visibility:hidden;pointer-events:none").configureElement {
        it.Attributes["inert"] = ""
        it.Attributes["aria-hidden"] = "true"
    }
    return this
}
