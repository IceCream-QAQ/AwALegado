package Legado.Paging

// Width and height are the full display bounds in dp/pt, before keyboard
// and safe-area insets. Rotating a phone must not change its classification.
class ReadingOrientation(private val setPortrait: (Boolean) -> Unit) {
    companion object {
        const val TabletWidth = 600
    }

    private var requested = false
    private var phone = false
    private var locked = false

    fun UpdateScreen(width: Double, height: Double, fullscreen: Boolean) {
        val shortSide = minOf(width, height)
        val longSide = maxOf(width, height)
        phone = fullscreen && shortSide > 0.0 && shortSide < TabletWidth && longSide >= shortSide * 1.6
        apply()
    }

    // Reading owns the request. Display changes can release/reacquire it
    // without changing the saved preference or recreating the reader.
    fun Request(portrait: Boolean) {
        requested = portrait
        apply()
    }

    private fun apply() {
        val next = requested && phone
        if (locked == next) return
        locked = next
        setPortrait(next)
    }
}
