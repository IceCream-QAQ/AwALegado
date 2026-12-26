package awalegado

import AwAUI.Platform.*
import AwAUI.UI.UIRoot
import System.OperatingSystem
import System.TimeSpan
import kotlin.clr.byref

internal fun NativeMenu.item(name: String, keys: String? = null, enabled: Boolean = true,
                             action: () -> Unit): NativeMenuItem {
    val entry = NativeMenuItem(name) { action() }
    entry.Gesture = keys
    entry.IsEnabled = enabled
    Items.Add(entry)
    return entry
}

internal fun NativeMenu.group(name: String, block: NativeMenu.() -> Unit) {
    val parent = NativeMenuItem()
    parent.Text = name
    parent.Submenu = NativeMenu().apply(block)
    Items.Add(parent)
}

// Route standard Edit commands through the same text input, undo and
// selection handling as their keyboard equivalents, including secure fields.
private fun UIRoot.edit(key: PhysicalKey, text: String, shift: Boolean = false) {
    val mods = if (shift) KeyModifiers.Meta or KeyModifiers.Shift else KeyModifiers.Meta
    for (phase in listOf(RawKeyEventType.Down, RawKeyEventType.Up)) {
        var input = RawKeyEvent(phase, key, mods, false, 0, TimeSpan.Zero)
        Input.DispatchKey(byref(input), text)
    }
}

internal fun UIRoot.installMenus(appearance: Appearance, title: String,
                                 view: NativeMenu.() -> Unit, extra: NativeMenu.() -> Unit) {
    Host?.TopLevel?.Title = title
    if (!OperatingSystem.IsMacOS()) return
    val bar = Platform.MenuBar
    if (!bar.IsSupported) return
    val root = this
    val menu = NativeMenu()
    menu.group("文件") {
        item("关闭窗口", "Meta+W") { root.Host?.Window?.Close() }
    }
    menu.group("编辑") {
        item("撤销", "Meta+Z") { root.edit(PhysicalKey.KeyZ, "z") }
        item("重做", "Meta+Shift+Z") { root.edit(PhysicalKey.KeyZ, "z", true) }
        Items.Add(NativeMenuItem.Separator())
        item("剪切", "Meta+X") { root.edit(PhysicalKey.KeyX, "x") }
        item("复制", "Meta+C") { root.edit(PhysicalKey.KeyC, "c") }
        item("粘贴", "Meta+V") { root.edit(PhysicalKey.KeyV, "v") }
        item("全选", "Meta+A") { root.edit(PhysicalKey.KeyA, "a") }
    }
    menu.group("显示") {
        view()
        if (Items.Count > 0) Items.Add(NativeMenuItem.Separator())
        group("外观") {
            item("跟随系统") { appearance.select("system") }.IsChecked = appearance.current("system")
            item("浅色") { appearance.select("light") }.IsChecked = appearance.current("light")
            item("深色") { appearance.select("dark") }.IsChecked = appearance.current("dark")
        }
    }
    menu.extra()
    bar.Menu = menu
}
