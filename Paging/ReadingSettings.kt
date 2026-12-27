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
    var Store: PreferencesStore? = null
    var Mode = "vertical"
        private set
    var Tap = true
        private set
    var Volume = false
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
        } catch (_: Exception) { /* Keep session defaults if preferences are unavailable. */ }
    }

    fun Save(mode: String, tap: Boolean, volume: Boolean): Boolean {
        Mode = normalize(mode)
        Tap = tap
        Volume = volume
        val db = Store ?: return false
        if (!db.IsSupported) return false
        return try {
            db.SetString("AwALegado.pageTurn", Mode)
            db.SetBool("AwALegado.tapTurn", Tap)
            db.SetBool("AwALegado.volumeTurn", Volume)
            db.Flush()
            true
        } catch (_: Exception) { false }
    }
}
