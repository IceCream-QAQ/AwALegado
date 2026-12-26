package awalegado

import AwAUI.Platform.IAppearancePreference
import AwAUI.Platform.ISystemBarsService
import AwAUI.Platform.SystemBarStyle
import AwAUI.Platform.WindowTheme
import AwAUI.UI.UIRoot
import System.Exception
import System.OperatingSystem
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

internal class Appearance {
    private var systemDark by state(false)
    private var contrast by state(false)
    private var selected by state("system")
    val mode get() = selected
    private var root: UIRoot? = null
    private var release: () -> Unit = {}
    val dark get() = selected == "dark" || (selected == "system" && systemDark)
    fun classesFor(isDark: Boolean) = "base" + (if (isDark) " night" else "") + (if (contrast) " contrast" else "")

    fun attach(owner: UIRoot) {
        root = owner
        val service = owner.Platform.Get<IAppearancePreference>()
        val settings = owner.Platform.Settings
        systemDark = service?.PrefersDark ?: false
        contrast = settings?.HighContrast ?: false
        val appearance = service?.PrefersDarkChanged?.subscribe { systemDark = it }
        val change = settings?.Changed?.subscribe { contrast = settings.HighContrast }
        release = { appearance?.close(); change?.close() }
        val prefs = owner.Platform.Preferences
        if (prefs.IsSupported) {
            try {
                val stored = prefs.GetString("AwALegado.appearance", "system")
                if (stored == "light" || stored == "dark") selected = stored
            } catch (_: Exception) { }
        }
        syncWindow()
    }

    fun detach() {
        release()
        root = null
        release = {}
    }

    private fun syncWindow() {
        root?.Host?.TopLevel?.Theme = when (selected) {
            "light" -> WindowTheme.Light
            "dark" -> WindowTheme.Dark
            else -> WindowTheme.System
        }
    }

    fun current(mode: String) = mode == selected

    // On edge-to-edge hosts the page also fills the area behind the clock
    // and the system buttons. Change their contrast without changing app mode.
    fun systemBars(onDark: Boolean) {
        if (!OperatingSystem.IsIOS() && !OperatingSystem.IsAndroidVersionAtLeast(35)) return
        val bars = root?.Platform?.Get<ISystemBarsService>() ?: return
        val style = if (onDark) SystemBarStyle.LightContent else SystemBarStyle.DarkContent
        bars.SetStatusBarStyle(style)
        if (OperatingSystem.IsAndroid()) bars.SetNavigationBarStyle(style)
    }

    fun select(mode: String) {
        selected = mode
        syncWindow()
        val prefs = root?.Platform?.Preferences ?: return
        if (prefs.IsSupported) try {
            prefs.SetString("AwALegado.appearance", mode)
            prefs.Flush()
        } catch (_: Exception) { }
    }
}

internal fun UiScope.appearancePicker(a: Appearance) {
    HStack(2) {
        for (mode in listOf("system", "light", "dark")) {
            val icon = if (mode == "system") "monitor" else if (mode == "light") "sun" else "moon"
            val text = if (mode == "system") "跟随系统" else if (mode == "light") "浅色外观" else "深色外观"
            Button(action = { a.select(mode) }) { Icon(icon).size(15) }
                .id("appearance-$mode").accessibilityLabel(text).segment(a.current(mode))
        }
    }.classes("segments").accessibilityLabel("外观")
}
