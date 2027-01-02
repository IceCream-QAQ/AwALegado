package awalegado

import AwAUI.UI.Component
import AwAUI.UI.Element
import Legado.ReviewItem
import awaui.kotlin.*

// Keep media and playback subscriptions on the row that reads them. Keeping
// the same component when the window moves also preserves selection and focus.
// Use explicit nodes here: kAwA inserts a View into the current scope as
// soon as it is constructed, even when its reply thread is still collapsed.
private class ReviewRow(
    private val item: ReviewItem, private val index: Int,
    private val render: (UiScope, ReviewItem, Int) -> Unit
) : Component() {
    init { Key = index }
    override fun Build() = ui { render(this, item, index) }
}

// Feeds only append. A new paragraph gets a new window, while a collapsed
// reply thread keeps its measurements. Both use the same scroll viewport.
internal class ReviewRows(
    private val viewport: () -> Element?, private val items: () -> Array<ReviewItem>,
    private val gap: Int, private val render: (UiScope, ReviewItem, Int) -> Unit
) : Component() {
    private val bounds = ref()
    private var heights = DoubleArray(0)
    private var mounted = mutableMapOf<Int, ReviewRow>()
    private var first = 0
    private var end = 0
    private var before = 0.0
    private var after = 0.0
    private var followEnd = false
    private var detach: () -> Unit = {}

    init { Key = this }

    override fun OnMount() {
        val layout = checkNotNull(Root).LayoutCompleted.subscribe { measure() }
        detach = { layout.close() }
    }

    override fun OnUnmount() {
        detach()
        detach = {}
        followEnd = false
        mounted.clear()
    }

    fun heightAt(index: Int) = heights[index]

    // System Back can close a whole thread while its parent is far above
    // the screen. Drop its extra space without remounting the hidden rows.
    fun restoreHeight(index: Int, height: Double) {
        if (index in first until end) return
        val delta = height - heights[index]
        if (index < first) before += delta else after += delta
        heights[index] = height
        Invalidate()
    }

    private fun measure() {
        val list = viewport() ?: return
        val view = list.BoundingRect
        val scroll = list.ScrollController
        val stack = bounds.Current ?: return
        if (view.Height <= 0f) return
        // A jump to the very end can replace estimates with much taller
        // rows. Finish that jump once, without taking over a drag or fling.
        if (followEnd) {
            followEnd = false
            if (!scroll.IsScrolling && scroll.OffsetY + 1 < scroll.MaxOffset.Y) {
                scroll.JumpTo(0.0, scroll.MaxOffset.Y.toDouble())
                return
            }
        }
        // Heights include one gap so a folded run takes exactly the same
        // space as its rows. Take measurements before removing any children.
        var child = if (first > 0) 1 else 0
        for (i in first until end) {
            val h = stack.Children[child++].BoundingRect.Height
            if (h > 0f) heights[i] = h.toDouble() + gap
        }
        if (heights.size <= 4) return
        val top = (view.Top - stack.BoundingRect.Top).toDouble()
        val low = top - view.Height
        val high = top + 2 * view.Height
        var start = first
        var y = before
        while (start > 0 && y > low) y -= heights[--start]
        while (start < heights.size - 1 && y + heights[start] < low) y += heights[start++]
        var stop = start
        var bottom = y
        do { bottom += heights[stop++] } while (stop < heights.size && bottom < high)
        if (first == start && end == stop) return
        followEnd = end < stop && stop == heights.size && scroll.OffsetY > 0.0 &&
            !scroll.IsScrolling && scroll.OffsetY + 1 >= scroll.MaxOffset.Y
        while (end < stop) after -= heights[end++]
        while (end > stop) after += heights[--end]
        first = start
        before = y
        // Replace the spacers in this layout pass, before drawing even a
        // large jump from the scrollbar. The ScrollView itself stays mounted.
        InvalidateFromLayout()
    }

    private fun UiScope.space(height: Double, key: String) {
        VStack {}.height((height - gap + .5).toInt().coerceAtLeast(0)).fixed().key(key)
    }

    override fun Build() = ui {
        val rows = items()
        if (heights.size < rows.size) {
            val old = heights.size
            heights = heights.copyOf(rows.size)
            for (i in old until rows.size) {
                val item = rows[i]
                val estimate = (if (gap > 0) 100.0 else 134.0) +
                    (if (item.TotalReplies > 0) 90 else 0) +
                    (if (!item.ImageUrl.isNullOrBlank()) 170 else 0) +
                    (if (!item.AudioUrl.isNullOrBlank()) 48 else 0)
                heights[i] = estimate
                after += estimate
            }
        }
        if (end == 0 || rows.size <= 4) while (end < minOf(4, rows.size)) after -= heights[end++]
        val active = mutableMapOf<Int, ReviewRow>()
        VStack(gap) {
            if (first > 0) space(before, "before")
            for (i in first until end) {
                val row = mounted[i] ?: ReviewRow(rows[i], i, render)
                active[i] = row
                node(row)
            }
            if (end < rows.size) space(after, "after")
        }.fillWidth().fixed().ref(bounds)
        mounted = active
    }
}
