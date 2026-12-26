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
import AwAUI.UI.UIHost
import AwAUI.UI.NativeViewHostElement
import Legado.Challenge
import Legado.Verification.CapView
import System.Threading.Thread
import awaui.kotlin.hosting.*

class Launcher {
    fun run(args: Array<String>) {
        AppTheme.Use(AppTheme.None)
        if (args.size >= 2 && (args[0] == "--frames" || args[0] == "--check-local" || args[0] == "--check-account")) {
            preview(args)
            return
        }
        if (args.firstOrNull() == "--check-website") {
            checkWebsite()
            return
        }
        if (args.firstOrNull() == "--check-challenge") {
            checkVerificationGate()
            return
        }
        if (args.firstOrNull() == "--webview-check") {
            checkWebKit()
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
    val jwt = args.first() == "--check-account"
    val live = jwt || args.first() == "--check-local"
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
            val reason = find("error") ?: find("notice") ?: find("reader-status") ?: find("comment-error")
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
            check(find("username") == null && find("secret") == null)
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
            click("key-mode")
            checkNotNull(find("address")).Focus()
            pump()
            tabTo("help")
            check(address.Parent?.ComputedStyle?.OutlineStyle == CssLineStyle.None)
            tabTo("secret")
            checkField("secret")
            checkInlineAction("reveal")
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
            }
            click("account-mode")
            click("key-mode")
            check((checkNotNull(find("secret")) as InputElement).Value.isEmpty())
            saveFrame(host, "$prefix-key.png")
            click("web-mode")
            check(find("secret") == null && find("username") == null)
            saveFrame(host, "$prefix-web.png")
            click("account-mode")
        }
        if (live && !jwt) click("key-mode")
        fun type(id: String, value: String) {
            check(checkNotNull(find(id)).Focus())
            window.SendText(value)
            pump()
        }
        fun checkReviews() {
            waitFor("review-2")
            check(find("review--1") != null && find("review--2") != null)
            if (jwt) check(find("review--3") != null)
            click("review-2")
            waitFor("comment-body-0", if (jwt) "比喻" else "猫")
            waitFor("review-more")
            saveFrame(host, "$prefix-comments.png")
            click("replies-0")
            waitFor("comment-body-1", if (jwt) "那艘船" else "伏笔")
            check(find("comment-body-2") == null)
            saveFrame(host, "$prefix-replies.png")
            click("review-back")
            click("review-more")
            waitFor("comment-body-2", if (jwt) "第二页" else "手写信")
            waitFor("comments-end")
            click("switch--1")
            waitFor("review-title", "章评")
            waitFor("comment-body-0")
            saveFrame(host, "$prefix-chapter-comments.png")
            click("switch--2")
            waitFor("review-title", "章末")
            waitFor("comment-body-0")
            if (jwt) {
                click("switch--3")
                waitFor("review-title", "作家说")
                waitFor("comment-body-0")
            }
            click("close-reviews")
            check(find("reviews") == null)
            click("review--1")
            waitFor("comment-body-0")
            click("next")
            waitFor("chapter-heading", if (jwt) "风的方向" else "第二章")
            check(find("reviews") == null)
            if (jwt) check(find("review-2") == null)
            click("prev")
            waitFor("review-2")
            println("PASS paragraph, chapter, end notes, pagination, replies and chapter switch")
        }
        click("connect")
        waitFor("error")
        if (live) {
            type("address", "http://127.0.0.1:18955")
            if (jwt) {
                check(find("secret") == null)
                click("connect")
                waitFor("username")
                checkField("username")
                tabTo("secret")
                checkField("secret")
                type("username", checkNotNull(System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_USER")))
                type("secret", checkNotNull(System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_PASSWORD")))
            } else {
                type("secret", "lgd_invalid")
                click("reveal")
                click("reveal")
                click("connect")
                waitFor("error", "API Key")
                app.apiKey = ""
                pump()
                type("secret", checkNotNull(System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_KEY")))
            }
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
        if (!live) waitFor("review-2")
        if (live) check(find("comments") == null) // local TXT
        saveFrame(host, "$prefix-reading.png")
        if (!live) checkReviews()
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
        if (live) {
            click("book-3")
            waitFor("article")
            if (jwt) checkReviews()
            else check(find("comments") == null)
            click("back")
            waitFor("shelf")
        }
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


// Loads the official widget and tests its ready message, without attempting
// a human challenge or using a real server, user credential or captcha proof.
private fun checkWebKit() {
    var host: UIHost? = null
    var result = "window closed"
    val finish: (String) -> Unit = { message ->
        result = message
        host?.Window?.Close()
    }
    application {
        name = "AwALegado"
        window("验证组件检查") {
            size(384, 244)
            content {
                CapView(Challenge("https://legado.invalid:8955", "https://captcha.invalid/demo/"), false,
                    { finish("unexpected response") }, { finish(it) }, { finish("ready") })
            }
        }
        onHostCreated { host = it }
    }
    check(result == "ready") { result }
    println("PASS WKWebView, Cap widget and origin-scoped message bridge")
}


// Exercise discovery against the disposable server, then stop at the visible
// widget. This test never clicks the widget or submits a captcha response.
private fun checkVerificationGate() {
    val app = Home(true)
    var stage = 0
    try {
        application {
            name = "AwALegado"
            styleSheet(styles)
            window("本机自动测试 · 无需操作，请勿输入账号密码") {
                size(900, 630)
                content { app }
            }
            onHostCreated { host ->
                val dispatcher = checkNotNull(host.Dispatcher)
                fun field(id: String) = locate(host.Root.RootElement, id)
                fun fill(id: String, text: String) {
                    check(checkNotNull(field(id)).Focus())
                    host.Root.Input.DispatchTextInput(text)
                    host.RunFrame()
                }
                host.FrameCompleted.subscribe {
                    if (stage == 1 && field("use-web-session") != null) {
                        stage = 4
                        dispatcher.Post {
                            check(field("secret") == null)
                            host.Root.Input.DispatchClick(checkNotNull(field("use-embedded")))
                            host.RunFrame()
                            fill("username", "verification-check")
                            fill("secret", "test-only")
                            stage = 5
                            host.Root.Input.DispatchClick(checkNotNull(field("connect")))
                        }
                    } else if (stage == 5 && field("cap-status")?.TextContent?.contains("完成验证") == true) {
                        stage = 2
                        dispatcher.Post {
                            check(field("secret") == null)
                            host.Root.Input.DispatchClick(checkNotNull(field("cancel-verification")))
                            host.RunFrame()
                            check(field("secret") != null && field("cancel-verification") == null)
                            stage = 3
                            host.Window.Close()
                        }
                    } else if ((stage == 1 || stage == 5) && field("error") != null) {
                        stage = -1
                        dispatcher.Post { host.Window.Close() }
                    }
                }
                dispatcher.Post {
                    host.RunFrame()
                    fill("address", "http://127.0.0.1:18955")
                    check(field("username") == null && field("secret") == null)
                    stage = 1
                    host.Root.Input.DispatchClick(checkNotNull(field("connect")))
                }
            }
        }
    } finally { app.close() }
    check(stage == 3) { "Challenge was not displayed and cancelled" }
    println("PASS Cap discovery -> website first -> optional embedded widget -> cancel")
}

// Local test only. The temporary server's own frontend signs in to its
// disposable test account. Nothing is injected into the app's WebView.
private fun checkWebsite() {
    val app = Home(true)
    var stage = 0
    try {
        application {
            name = "AwALegado"
            styleSheet(styles)
            window("本机自动测试 · 无需操作，请勿输入账号密码") {
                size(920, 650)
                content { app }
            }
            onHostCreated { host ->
                val dispatcher = checkNotNull(host.Dispatcher)
                fun field(id: String) = locate(host.Root.RootElement, id)
                fun click(id: String) {
                    host.Root.Input.DispatchClick(checkNotNull(field(id)))
                    host.RunFrame()
                }
                var loadingView: NativeViewHostElement? = null
                var mountedAfterLoad = false
                host.FrameCompleted.subscribe {
                    val surface = field("login-webview") as? NativeViewHostElement
                    if (stage <= 1 && surface != null) {
                        if (field("web-status") != null && loadingView == null) loadingView = surface
                        if (field("web-status") == null && surface === loadingView &&
                            surface.IsAttached && surface.IsVisible && !surface.Handle.IsEmpty &&
                            surface.AttachedSlot != null && surface.BoundingRect.Height > 0f) {
                            mountedAfterLoad = true
                        }
                    }
                    if (stage == 2 && field("book-3") != null) {
                        stage = 3
                        dispatcher.Post { host.Window.Close() }
                    }
                }
                dispatcher.Post {
                    host.RunFrame()
                    click("web-mode")
                    check(field("secret") == null)
                    check(checkNotNull(field("address")).Focus())
                    host.Root.Input.DispatchTextInput("http://127.0.0.1:18955")
                    host.RunFrame()
                    click("connect")
                    check(field("use-web-session") != null)
                    stage = 1
                    System.Threading.Tasks.Task.Delay(4500).GetAwaiter().OnCompleted {
                        dispatcher.Post {
                            if (stage == 1) {
                                val current = field("login-webview") as? NativeViewHostElement
                                check(mountedAfterLoad && current != null && current === loadingView &&
                                    current.IsAttached && !current.Handle.IsEmpty && current.AttachedSlot != null) {
                                    "The login web view was lost when the loading notice disappeared"
                                }
                                println("PASS loading notice removed with the same live WebKit view")
                                stage = 2
                                click("use-web-session")
                            }
                        }
                    }
                    System.Threading.Tasks.Task.Delay(12000).GetAwaiter().OnCompleted {
                        if (stage < 3) dispatcher.Post {
                            println("Website check stopped at stage $stage")
                            host.Window.Close()
                        }
                    }
                }
            }
        }
    } finally { app.close() }
    check(stage == 3) { "Expected authenticated native shelf after website sign-in" }
    println("PASS WebKit website sign-in, explicit handoff, account check and native shelf")
}
