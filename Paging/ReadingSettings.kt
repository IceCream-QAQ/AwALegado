package Legado.Paging

import AwAUI.Platform.MemoryPreferencesStore
import AwAUI.Platform.PreferencesStore
import System.Exception
import System.Func2

// A CLR delegate is part of the Android and iOS host contract.
interface IVolumeButtons {
    fun Listen(page: Func2<Boolean, Boolean>?)
}

class ReadingSettings {
    var Buttons: IVolumeButtons? = null
    var Orientation: ReadingOrientation? = null
    var Store: PreferencesStore? = null
    var Mode = "vertical"
        private set
    var Tap = true
        private set
    var Volume = false
        private set
    var Portrait = true
        private set
    var PinnedToc = true
        private set
    val Paged get() = Mode != "vertical"
    val HasButtons get() = Buttons != null

    private fun normalize(value: String?) = when (value) {
        "curl", "cover", "slide" -> value
        else -> "vertical"
    }

    fun Load(preferences: PreferencesStore, isolated: Boolean) {
        val db = Store ?: (if (isolated) MemoryPreferencesStore() else preferences)
        Store = db
        try {
            Mode = normalize(db.GetString("AwALegado.pageTurn", ""))
            Tap = db.GetBool("AwALegado.tapTurn", true)
            Volume = db.GetBool("AwALegado.volumeTurn", false)
            Portrait = db.GetBool("AwALegado.phonePortrait", true)
            PinnedToc = db.GetBool("AwALegado.pinnedToc", true)
        } catch (_: Exception) { /* Keep session defaults if preferences are unavailable. */ }
    }

    fun SavePinnedToc(visible: Boolean): Boolean {
        PinnedToc = visible
        val db = Store ?: return false
        if (!db.IsSupported) return false
        return try {
            db.SetBool("AwALegado.pinnedToc", visible)
            db.Flush()
            true
        } catch (_: Exception) { false }
    }

    fun Save(mode: String, tap: Boolean, volume: Boolean, portrait: Boolean = Portrait): Boolean {
        Mode = normalize(mode)
        Tap = tap
        Volume = volume
        Portrait = portrait
        val db = Store ?: return false
        if (!db.IsSupported) return false
        return try {
            db.SetString("AwALegado.pageTurn", Mode)
            db.SetBool("AwALegado.tapTurn", Tap)
            db.SetBool("AwALegado.volumeTurn", Volume)
            db.SetBool("AwALegado.phonePortrait", Portrait)
            db.Flush()
            true
        } catch (_: Exception) { false }
    }
}
