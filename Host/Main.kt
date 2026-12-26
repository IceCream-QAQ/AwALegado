package awalegado

import AwAUI.Size
import AwAUI.Css.Values.CssLineStyle
import AwAUI.UI.FocusOrigin
import AwAUI.Headless.HeadlessWindow
import AwAUI.Platform.PhysicalKey
import AwAUI.Platform.KeyModifiers
import AwAUI.UI.Shortcuts
import AwAUI.UI.InputElement
import System.OperatingSystem
import AwAUI.UI.AppTheme
import System.Threading.Thread
import awaui.kotlin.hosting.*

class Launcher {
    fun run(args: Array<String>) {
        AppTheme.Use(AppTheme.None)
        if (args.size >= 2 && (args[0] == "--frames" || args[0] == "--check-local")) {
            preview(args)
            return
        }
        val smoke = args.firstOrNull() == "--window-check"
        val app = Home(smoke)
        try {
            application {
                name = "AwALegado"
                styleSheet(styles)
                window {
                    size(1120, 720)
                    minSize(880, 610)
                    content { app }
                }
                if (smoke) onHostCreated { host ->
                    checkNotNull(host.Dispatcher).Post {
                        host.RunFrame()
                        val menus = host.Platform.MenuBar.Menu?.Items?.Count ?: 0
                        println("AwALegado: " + host.BackendName + " / menu groups=" + menus + " / system menu=" + host.Platform.MenuBar.IsSupported)
                        host.Window.Close()
                    }
                }
            }
        } finally { app.close() }
    }
}

private fun preview(args: Array<String>) {
    val prefix = args[1]
    val w = args.getOrNull(2)?.toInt() ?: 1120
    val h = args.getOrNull(3)?.toInt() ?: 720
    val live = args.first() == "--check-local"
    val app = Home(true)
    headless(app, Size(w.toFloat(), h.toFloat()), styles) { host, platform ->
        val window = host.Window as HeadlessWindow
        fun pump() { Thread.Sleep(16); platform.RunFrame() }
        fun find(id: String) = locate(host.Root.RootElement, id)
        fun click(id: String) {
            val target = find(id) ?: error("Missing $id")
            check(!target.IsDisabled) { "Disabled: $id" }
            host.Root.Input.DispatchClick(target)
            platform.RunFrame()
        }
        fun waitFor(id: String, text: String = "") {
            for (i in 0..500) {
                pump()
                val found = find(id)
                if (found != null && (text.isEmpty() || found.TextContent.contains(text))) return
            }
            val reason = find("error") ?: find("notice") ?: find("reader-status")
            error("Timed out waiting for $id: ${reason?.TextContent}")
        }
        fun scroll() = checkNotNull(find("article")?.ScrollController)
        for (tick in 0..8) pump()
        saveFrame(host, "$prefix-connect.png")
        fun menuAction(name: String) {
            val menus = checkNotNull(host.Platform.MenuBar.Menu).Items
            for (i in 0 until menus.Count) {
                val items = menus[i].Submenu?.Items ?: continue
                for (j in 0 until items.Count) {
                    val item = items[j]
                    if (item.Text == name) {
                        check(item.IsEnabled)
                        item.RaiseClick()
                        pump()
                        return
                    }
                }
            }
            error("Missing menu action: $name")
        }
        fun primary(key: PhysicalKey) {
            window.TypeKey(key, Shortcuts.PrimaryModifier)
            pump()
        }
        fun checkField(id: String, dark: Boolean = false) {
            val input = checkNotNull(find(id))
            val field = checkNotNull(input.Parent)
            val style = checkNotNull(field.ComputedStyle)
            check(input.IsFocused && field.HasClass("field"))
            check(checkNotNull(input.ComputedStyle).OutlineStyle == CssLineStyle.None) { "$id has an inner focus ring" }
            check(style.OutlineStyle == CssLineStyle.Solid && style.OutlineWidth == 2f)
            check(style.OutlineColor.Value == AwAUI.Color.Parse(if (dark) "#bdbdbd" else "#737373"))
            check(input.BoundingRect.Top >= field.BoundingRect.Top && input.BoundingRect.Bottom <= field.BoundingRect.Bottom)
        }
        fun tabTo(id: String) {
            window.TypeKey(PhysicalKey.Tab)
            pump()
            check(find(id)?.IsFocused == true) { "Tab did not focus $id" }
        }
        fun checkInlineAction(id: String) {
            tabTo(id)
            val style = checkNotNull(find(id)?.ComputedStyle)
            check(style.OutlineStyle == CssLineStyle.None)
            check(style.BackgroundColor.Value == AwAUI.Color.Parse("#e9e9e9"))
        }
        if (!live) {
            val address = checkNotNull(find("address"))
            host.Root.FocusManager.Focus(address, FocusOrigin.Pointer)
            pump()
            checkField("address")
            saveFrame(host, "$prefix-focus.png")
            tabTo("help")
            check(address.Parent?.ComputedStyle?.OutlineStyle == CssLineStyle.None)
            tabTo("secret")
            checkField("secret")
            checkInlineAction("reveal")
            click("appearance-dark")
            saveFrame(host, "$prefix-dark-connect.png")
            click("appearance-light")
            click("appearance-system")
            platform.AppearancePreference.PrefersDark = true
            pump()
            address.Focus()
            pump()
            checkField("address", dark = true)
            platform.HeadlessSettings.SetHighContrast(true)
            pump()
            check(address.Parent?.ComputedStyle?.OutlineColor?.Value == AwAUI.Color.Parse("#ffffff"))
            platform.HeadlessSettings.SetHighContrast(false)
            platform.AppearancePreference.PrefersDark = false
            pump()
            checkField("address")
            if (OperatingSystem.IsMacOS()) {
                val secret = checkNotNull(find("secret")) as InputElement
                secret.Focus()
                window.SendText("temporary")
                pump()
                platform.HeadlessClipboard.Text = "lgd_offline"
                menuAction("全选")
                menuAction("粘贴")
                pump()
                check(secret.Value == "lgd_offline")
                app.apiKey = ""
                pump()
            }
        }
        fun type(id: String, value: String) {
            check(checkNotNull(find(id)).Focus())
            window.SendText(value)
            pump()
        }
        click("connect")
        waitFor("error")
        if (live) {
            type("address", "http://127.0.0.1:18955")
            type("secret", "lgd_invalid")
            click("reveal")
            click("reveal")
            click("connect")
            waitFor("error", "API Key")
            app.apiKey = ""
            pump()
            type("secret", checkNotNull(System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_KEY")))
            window.TypeKey(PhysicalKey.Enter)
            pump()
        } else {
            click("sample")
        }
        waitFor("shelf")
        saveFrame(host, "$prefix-shelf.png")
        primary(PhysicalKey.KeyF)
        check(find("search")?.IsFocused == true) { "Find must work with no preceding click" }
        type("search", "湖")
        checkField("search")
        checkInlineAction("clear")
        check(find("book-1") != null && find("book-2") == null)
        click("clear")
        check(find("book-2") != null)
        if (OperatingSystem.IsMacOS()) menuAction("隐藏侧栏") else click("toggle-sidebar")
        check(find("library-sidebar") == null)
        click("toggle-sidebar")
        click("library-1")
        if (!live) check(find("book-1") == null)
        click("library-2")
        if (!live) check(find("book-1") != null)
        click("library-0")
        click("appearance-dark")
        saveFrame(host, "$prefix-dark-shelf.png")
        click("appearance-system")
        checkNotNull(find("search")).Focus()
        primary(PhysicalKey.Digit2)
        check(find("list")?.HasClass("selected") == true)
        primary(PhysicalKey.Digit1)
        check(find("grid")?.HasClass("selected") == true)
        click("list")
        click("sort")
        saveFrame(host, "$prefix-list.png")
        click("sort")
        click("grid")
        if (live) {
            click("refresh")
            for (i in 0..80) { pump(); if (find("notice") == null) break }
            click("book-1")
        } else click("continue")
        waitFor("article")
        pump()
        if (live) {
            click("toc-0")
            waitFor("chapter-heading", "前言")
        }
        saveFrame(host, "$prefix-reading.png")
        primary(PhysicalKey.Equal)
        waitFor("size", "21")
        primary(PhysicalKey.Minus)
        waitFor("size", "20")
        click("larger")
        primary(PhysicalKey.Digit0)
        waitFor("size", "20")
        click("toc")
        check(find("chapter-search") == null)
        primary(PhysicalKey.KeyF)
        waitFor("chapter-search")
        check(find("chapter-search")?.IsFocused == true)
        window.TypeKey(PhysicalKey.Escape)
        pump()
        click("next")
        waitFor("chapter-heading", if (live) "夜航" else "第二章")
        click("prev")
        waitFor("chapter-heading", if (live) "前言" else "第一章")
        pump()
        window.TypeKey(PhysicalKey.ArrowRight)
        waitFor("chapter-heading", if (live) "夜航" else "第二章")
        type("chapter-search", if (live) "春日" else "回邮")
        checkField("chapter-search")
        checkInlineAction("clear-toc")
        check(find("toc-0") == null)
        click("toc-2")
        waitFor("chapter-heading", if (live) "春日" else "第三章")
        check(find("next")?.IsDisabled == true)
        click("toc-0")
        waitFor("chapter-heading", if (live) "前言" else "第一章")
        pump()
        val y = scroll().MaxOffset.Y.toDouble() * 0.43
        check(y > 40.0)
        scroll().JumpTo(0.0, y / 2)
        pump()
        scroll().JumpTo(0.0, y)
        pump()
        click("back")
        waitFor("shelf")
        if (live) click("book-1") else click("continue")
        waitFor("article")
        pump()
        val restored = scroll().OffsetY
        println("Scroll $y -> $restored")
        check(kotlin.math.abs(restored - y) < 3.0)
        click("larger")
        waitFor("size", "21")
        click("night")
        check(checkNotNull(find("chapter-search")).Focus())
        pump()
        checkField("chapter-search", dark = true)
        click("sans")
        click("song")
        click("toc")
        pump()
        saveFrame(host, "$prefix-night.png")
        click("back")
        waitFor("shelf")
        check(find("appearance-dark")?.HasClass("selected") == true)
        click("appearance-system")
        click("leave")
        waitFor("connect")
        println("PASS live=$live login, appearance, focus, filters, shortcuts, reading, progress and disconnect")
    }
    app.close()
}

private fun locate(element: AwAUI.UI.Element, id: String): AwAUI.UI.Element? {
    if (element.Id == id) return element
    var child = element.FirstChild
    while (child != null) {
        val match = locate(child, id)
        if (match != null) return match
        child = child.NextSibling
    }
    return null
}
