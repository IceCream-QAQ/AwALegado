package awalegado

import AwAUI.Size
import AwAUI.Media.MediaRegistry
import AwAUI.Media.HeadlessMediaBackend
import AwAUI.Media.Desktop.DesktopMedia
import AwAUI.WebView.WebViewRegistry
import AwAUI.WebView.Desktop.DesktopWebView
import AwAUI.Css.Values.CssLineStyle
import AwAUI.UI.FocusOrigin
import AwAUI.Headless.HeadlessWindow
import AwAUI.Platform.PhysicalKey
import AwAUI.Platform.ScrollPhase
import AwAUI.Platform.KeyModifiers
import AwAUI.Platform.MemorySecureStorage
import Legado.LoginStore
import Legado.Paging.ReadingSettings
import Legado.Verification.PlatformLoginStore
import System.Threading.CancellationToken
import AwAUI.UI.Shortcuts
import AwAUI.UI.InputElement
import AwAUI.UI.ImageElement
import System.OperatingSystem
import System.Runtime.InteropServices.RuntimeInformation
import AwAUI.UI.AppTheme
import System.Threading.Thread
import awaui.kotlin.hosting.*

class Launcher {
    fun run(args: Array<String>) {
        // On musl the initial thread can report only the currently mapped stack.
        // Give AwAUI a known stack for reconciliation, including headless runs.
        if (RuntimeInformation.RuntimeIdentifier.startsWith("linux-musl-")) {
            val ui = Thread({ -> launch(args) }, 8 * 1024 * 1024)
            ui.Start()
            ui.Join()
        } else launch(args)
    }

    private fun launch(args: Array<String>) {
        // The Mac bundle runs as Yuntu. Keep the original AwAUI preferences
        // and Keychain namespace even if NativeAOT falls back to the process name.
        if (OperatingSystem.IsMacOS()) AwAUI.Platform.DesktopServices.AppId = "AwALegado"
        MediaRegistry.RegisterDefault(DesktopMedia.CreateBackend())
        WebViewRegistry.RegisterDefault(DesktopWebView.CreateBackend())
        AppTheme.Use(AppTheme.None)
        if (args.size == 3 && args[0] == "--check-libraries") {
            checkLibraries(args[1], args[2].toInt())
            return
        }
        if (args.size >= 2 && (args[0] == "--frames" || args[0] == "--check-local" || args[0] == "--check-account")) {
            if (OperatingSystem.IsMacOS() && args[0] != "--frames" &&
                System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_VOICE") == "native") {
                // AVPlayer delivers readiness on the main run loop. The normal
                // headless driver only pumps the synthetic window's dispatcher.
                val mac = AwAUI.MacOS.MacPlatform()
                val test = Thread({ ->
                    try { preview(args) }
                    finally { mac.Dispatcher.Post { mac.Exit() } }
                }, 8 * 1024 * 1024)
                test.Start()
                mac.Run()
                test.Join()
            } else preview(args)
            return
        }
        val smoke = args.firstOrNull() == "--window-check"
        val app = Home(smoke)
        if (!smoke) app.enableUpdates()
        try {
            application {
                name = appDisplayName()
                styleSheet(styles)
                window {
                    size(1120, 720)
                    minSize(320, 320)
                    content { app }
                }
                if (smoke) onHostCreated { host ->
                    checkNotNull(host.Dispatcher).Post {
                        host.RunFrame()
                        val menus = host.Platform.MenuBar.Menu?.Items?.Count ?: 0
                        check(host.TopLevel?.Title == appDisplayName())
                        if (OperatingSystem.IsMacOS()) check(AwAUI.Platform.DesktopServices.AppId == "AwALegado")
                        println(appDisplayName() + " / " + host.BackendName + " / menu groups=" + menus + " / system menu=" + host.Platform.MenuBar.IsSupported)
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
    if (!live && args.size == 2) checkUpdates(prefix)
    val voices = System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_VOICE")
    val mock = if (live && voices == "headless") HeadlessMediaBackend() else null
    if (mock != null) {
        mock.DefaultDuration = System.TimeSpan.FromSeconds(2.0)
        MediaRegistry.RegisterDefault(mock)
    }
    val storage = MemorySecureStorage()
    val app = Home(true, PlatformLoginStore(storage))
    headless(app, Size(w.toFloat(), h.toFloat()), styles) { host, platform ->
        val window = host.Window as HeadlessWindow
        fun pump() { Thread.Sleep(16); platform.RunFrame() }
        fun find(id: String) = locate(host.Root.RootElement, id)
        fun click(id: String) {
            val target = find(id) ?: error("Missing $id")
            check(!target.IsDisabled) { "Disabled: $id" }
            host.Root.Input.DispatchClick(target)
            platform.RunFrame()
            if (id in listOf("settings", "add-library", "connect-legado"))
                waitForLibrarySheet(host) { pump() }
            if (id == "close-reviews") waitForReviews(host, true) { pump() }
        }
        fun systemBack() {
            check(app.navigateBack()) { "Expected an in-app back target" }
            pump()
        }
        fun waitFor(id: String, text: String = "") {
            for (i in 0..500) {
                pump()
                val found = find(id)
                if (found != null && (text.isEmpty() || found.TextContent.contains(text))) return
            }
            val reason = find("error") ?: find("notice") ?: find("reader-status") ?: find("comment-error") ?: find("next-error")
            error("Timed out waiting for $id: ${reason?.TextContent}")
        }
        fun openLibrary() {
            if (find("library-sidebar") == null) click("toggle-sidebar")
        }
        fun settings() {
            openLibrary()
            click("settings")
            waitFor("sample")
        }
        fun showToc() {
            if (find("chapters") == null) click("toc")
        }
        fun savedToc(): Boolean {
            val store = checkNotNull(app.readingOptions().Store)
            return ReadingSettings().apply { Load(store, false) }.PinnedToc
        }
        fun jumpTo(index: Int) {
            showToc()
            click("toc-$index")
        }
        fun checkChapter(index: Int) {
            val heading = checkNotNull(find("chapter-heading"))
            check(find("section-$index")?.IsInclusiveAncestorOf(heading) == true) { "Expected chapter $index" }
            if (find("chapters") != null) check(find("toc-$index")?.HasClass("current") == true)
        }
        fun showTools() {
            if (find("size") == null) click("typeset")
        }
        fun scroll() = checkNotNull(find("article")?.ScrollController)
        val resize = if (!live && args.size == 2) ResizeChecks(host, window, prefix) { pump() } else null
        for (tick in 0..8) pump()
        waitFor("import-first")
        check(find("connect") == null && find("address") == null && !app.navigateBack())
        saveFrame(host, "$prefix-home.png")
        if (resize != null) {
            click("connect-legado")
            resize.pullLibrarySheet()
        }
        openLibrary()
        val brand = checkNotNull(find("brand-name")).TextContent
        check(brand.contains("云图") && brand.contains("Yuntu"))
        click("add-library")
        waitFor("provider-legado")
        saveFrame(host, "$prefix-add.png")
        click("provider-legado")
        waitFor("address")
        check(find("shelf")?.IsInert == true)
        saveFrame(host, "$prefix-connect.png")
        resize?.login(platform.HeadlessSettings)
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
            platform.AppearancePreference.PrefersDark = true
            pump()
            saveFrame(host, "$prefix-dark-connect.png")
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
            resize?.focusedField()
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
            click("help")
            check(find("help")?.GetAttribute("aria-expanded") == "true")
            systemBack()
            check(find("help")?.GetAttribute("aria-expanded") == "false")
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
        fun track(distance: Double) {
            val center = checkNotNull(find("article")).BoundingRect.Center
            window.TrackpadScroll(center, distance.toFloat(), 0f, ScrollPhase.Began)
            window.TrackpadScroll(center, 0f, 0f, ScrollPhase.Ended)
            pump()
            pump()
        }
        fun chapterTop(index: Int): Double {
            val section = checkNotNull(find("section-$index"))
            val frame = checkNotNull(find("article")).BoundingRect
            return scroll().OffsetY + section.BoundingRect.Top - frame.Top
        }
        fun checkWindow(index: Int, previous: Int, next: Int) {
            if (previous >= 0) waitFor("section-$previous")
            if (next >= 0) waitFor("section-$next")
            pump()
            checkChapter(index)
            val article = checkNotNull(find("article"))
            val actual = mutableListOf<String>()
            for (i in 0 until article.ChildCount) {
                val id = article.Children[i].Id.orEmpty()
                if (id.startsWith("section-")) actual.add(id)
            }
            val expected = listOf(previous, index, next).filter { it >= 0 }.map { "section-$it" }
            check(actual == expected) { "Chapter $index: expected $expected, got $actual" }
        }
        fun checkShortBook() {
            fun windowAt(index: Int) {
                checkWindow(index, index - 1, if (index == 6) -1 else index + 1)
                val y = scroll().OffsetY - chapterTop(index)
                check(kotlin.math.abs(y) < 2.0) { "Chapter $index shifted by $y" }
            }
            jumpTo(6)
            waitFor("position", "第 7 /")
            windowAt(6)
            val last = checkNotNull(find("section-6"))
            for (index in 5 downTo 0) {
                track(chapterTop(index) - scroll().OffsetY)
                windowAt(index)
            }
            check(!last.IsAttached)
            for (index in 1..6) {
                track(chapterTop(index) - scroll().OffsetY)
                windowAt(index)
            }
            check(find("section-6") !== last)
            // The active chapter changes before its heading reaches the top.
            // Dropping an older chapter must preserve even a negative offset.
            jumpTo(3)
            windowAt(3)
            val middle = checkNotNull(find("section-3"))
            track(chapterTop(4) - scroll().OffsetY - 30.0)
            checkWindow(4, 3, 5)
            check(find("section-3") === middle && kotlin.math.abs(scroll().OffsetY - chapterTop(4) + 30.0) < 2.0)
            track(chapterTop(3) - scroll().OffsetY)
            windowAt(3)
            jumpTo(0)
            waitFor("position", "第 1 /")
            windowAt(0)
            println("PASS short chapters in both directions, direct jump, eviction and reload")
        }
        fun checkContinuous() {
            val article = checkNotNull(find("article"))
            val first = checkNotNull(find("section-0"))
            val viewport = scroll().ViewportSize.Height.toDouble()
            val near = (first.BoundingRect.Height - viewport * 1.4).coerceAtLeast(0.0)
            scroll().JumpTo(0.0, near)
            waitFor("section-1")
            if (!live) waitFor("chapter-1-review-2")
            check(kotlin.math.abs(scroll().OffsetY - near) < 2.0)
            checkChapter(0)
            val edge = chapterTop(1)
            val joint = edge - viewport * 0.45
            scroll().JumpTo(0.0, joint)
            pump()
            pump()
            check(first.BoundingRect.Bottom > article.BoundingRect.Top)
            check(checkNotNull(find("section-1")).BoundingRect.Top < article.BoundingRect.Bottom)
            checkChapter(0)
            saveFrame(host, "$prefix-continuous.png")
            if (!live) {
                // Click a visible paragraph of the next chapter before it is current.
                click("chapter-1-review-2")
                waitFor("comment-body-0", "读到这里")
                click("close-reviews")
                pump()
                checkChapter(0)
            }
            track(edge - scroll().OffsetY + 90)
            waitFor("chapter-heading", if (live) "夜航" else "第二章")
            checkChapter(1)
            check(find("article") === article && find("section-0") === first)
            waitFor("position", "第 2 /")
            track(joint - scroll().OffsetY)
            waitFor("chapter-heading", if (live) "前言" else "第一章")
            checkChapter(0)
            track(edge - scroll().OffsetY + 115)
            waitFor("position", "第 2 /")
            val relative = scroll().OffsetY - chapterTop(1)
            check(relative > 0)
            click("back")
            waitFor("shelf")
            click("book-1")
            waitFor("chapter-heading", if (live) "夜航" else "第二章")
            if (!live) waitFor("review-2")
            checkWindow(1, 0, 2)
            check(kotlin.math.abs(scroll().OffsetY - chapterTop(1) - relative) < 2.0) {
                "Wrong chapter offset after reopening: expected $relative, got ${scroll().OffsetY}"
            }
            if (resize != null) resize.pullToPrevious()
            else track(chapterTop(1) - scroll().OffsetY - 145.0)
            checkWindow(0, -1, 1)
            track(chapterTop(1) - scroll().OffsetY + relative)
            checkWindow(1, 0, 2)
            val secondEnd = chapterTop(1) + checkNotNull(find("section-1")).BoundingRect.Height
            // With a short chapter on a tablet, 1.2 screens before its
            // end can be back inside chapter one, which evicts chapter three.
            // Approach the end without reversing the user's scroll.
            if (secondEnd - viewport * 1.2 > scroll().OffsetY)
                scroll().JumpTo(0.0, secondEnd - viewport * 1.2)
            waitFor("end-of-book")
            checkChapter(1)
            track(chapterTop(2) - scroll().OffsetY + 10)
            waitFor("position", "第 3 /")
            check(find("next")?.IsDisabled == true)
            checkChapter(2)
            check(find("loading-next") == null)
            jumpTo(0)
            waitFor("chapter-heading", if (live) "前言" else "第一章")
            if (!live) waitFor("review-2")
            pump()
            println("PASS continuous reading, chapter boundaries, reverse scrolling, chapter-relative resume and last chapter")
        }
        fun checkLongBook() {
            click("book-4")
            waitFor("section-2")
            check(find("section-1") == null) // index 1 is a volume header
            checkChapter(0)
            click("back")
            waitFor("shelf")
            // No scroll took place. Loading ahead must not change server progress.
            click("book-4")
            waitFor("section-2")
            checkChapter(0)
            for (index in 2..8) {
                waitFor("section-$index")
                // The two short chapters can be shorter than one tall phone
                // screen. No fourth chapter should be needed to reach this one.
                for (i in 0..500) {
                    if (scroll().MaxOffset.Y >= chapterTop(index).toFloat() + 80f) break
                    pump()
                }
                val point = chapterTop(index) + 80.0
                check(point <= scroll().MaxOffset.Y.toDouble() + 0.5) { "Read-ahead stalled before $index" }
                track(point - scroll().OffsetY)
                waitFor("position", "第 ${index+1} /")
                checkWindow(index, if (index == 2) 0 else index - 1, index + 1)
                pump()
                val offset = scroll().OffsetY - chapterTop(index)
                check(kotlin.math.abs(offset - 80.0) < 3.0) { "Chapter $index moved to $offset instead of 80" }
            }
            waitFor("section-9")
            check(find("section-0") == null)
            track(chapterTop(9) - scroll().OffsetY + 100.0)
            waitFor("position", "第 10 /")
            scroll().JumpTo(0.0, scroll().MaxOffset.Y.toDouble())
            waitFor("next-error")
            check(find("section-9") != null && find("section-10") == null)
            click("retry-next")
            waitFor("next-error")
            jumpTo(11)
            waitFor("end-of-book")
            checkChapter(11)
            check(find("next-error") == null)
            waitFor("previous-error")
            click("retry-previous")
            waitFor("previous-error")
            checkChapter(11)
            check(kotlin.math.abs(scroll().OffsetY - chapterTop(11)) < 2.0) {
                "Previous chapter retry shifted the title by ${scroll().OffsetY - chapterTop(11)}"
            }
            jumpTo(7)
            checkWindow(7, 6, 8)
            for (index in 6 downTo 2) {
                track(chapterTop(index) + 40.0 - scroll().OffsetY)
                checkWindow(index, if (index == 2) 0 else index - 1, index + 1)
                check(kotlin.math.abs(scroll().OffsetY - chapterTop(index) - 40.0) < 3.0)
            }
            track(-scroll().OffsetY)
            checkWindow(0, -1, 2)
            click("back")
            waitFor("shelf")
            println("PASS bidirectional short chapters, volume skip, three sections, error and retry at either end")
        }
        val withPictures = live && System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_PICTURES") == "1"
        fun decoded(id: String) {
            for (i in 0..250) {
                pump()
                val image = find(id) as? ImageElement ?: continue
                val bitmap = image.Content?.Bitmap ?: continue
                if (image.BoundingRect.Width <= 0) continue
                val size = maxOf(bitmap.Width, bitmap.Height)
                when (id) {
                    "cover-3" -> check(size == 576) { "Wrong custom cover size $size" }
                    "cover-4", "cover-2" -> check(size == 256)
                    "comment-body-31-img-1" -> check(size == 660) { "Unscaled comment image $size" }
                    "picture-original" -> check(size > 660) { "Viewer kept the thumbnail" }
                    else -> check(size in 1..96) { "Wrong avatar size $size" }
                }
                return
            }
            saveFrame(host, "$prefix-$id-missing.png")
            error("No decoded thumbnail for $id")
        }
        fun checkVoices() {
            fun state(id: String, label: String) {
                for (i in 0..360) {
                    pump()
                    if (find(id)?.AriaLabel == label) return
                }
                saveFrame(host, "$prefix-voice-error.png")
                val button = find(id)
                error("Expected $id $label, got ${button?.AriaLabel} / ${button?.TextContent}")
            }
            val top = "voice-comment-body-0"
            val preview = "voice-preview-0"
            val reply = "voice-reply-body-0-1"
            waitFor("review-4")
            click("review-4")
            waitForReviews(host, false) { pump() }
            state(top, "播放语音")
            if (withPictures) {
                decoded("comment-avatar-0")
                decoded("preview-avatar-0")
            }
            check(find("comment-body-0") == null)
            check(mock == null || mock.CreatedInstances.Count == 0)
            click(top)
            state(top, "暂停语音")
            mock?.CreatedInstances?.get(0)?.Advance(System.TimeSpan.FromSeconds(1.0))
            waitFor("voice-time-comment-body-0", "0:01")
            click(top)
            state(top, "继续播放语音")
            saveFrame(host, "$prefix-voice.png")
            click(top)
            state(top, "暂停语音")
            click(preview)
            state(preview, "暂停语音")
            state(top, "播放语音")
            if (mock != null) check(mock.CreatedInstances[0].IsDisposed)
            click("replies-0")
            state("voice-reply-body-0-0", "暂停语音")
            waitFor(reply)
            if (withPictures) {
                decoded("reply-avatar-0-0")
                decoded("reply-avatar-0-1")
                saveFrame(host, "$prefix-avatars.png")
            }
            click(reply)
            state(reply, "重试语音")
            click(reply)
            state(reply, "暂停语音")
            saveFrame(host, "$prefix-voice-reply.png")
            click("replies-0")
            if (mock != null) check(mock.CreatedInstances[2].IsDisposed)
            click("switch--1")
            state(top, "播放语音")
            if (withPictures) {
                decoded("comment-avatar-0")
                waitFor("comment-avatar-1-letter", "春")
                println("PASS paragraph, preview, expanded reply and chapter avatars, nickname fallback")
            }
            click(top)
            state(top, "暂停语音")
            mock?.CreatedInstances?.get(3)?.Advance(System.TimeSpan.FromSeconds(3.0))
            state(top, "重新播放语音")
            if (mock != null) {
                pump()
                check(mock.CreatedInstances[3].IsDisposed)
                mock.AutoReadyOnOpen = false
                click(top)
                for (i in 0..240) {
                    pump()
                    if (mock.CreatedInstances.Count >= 5) break
                }
                state(top, "取消加载语音")
                click(top)
                state(top, "播放语音")
                check(mock.CreatedInstances[4].IsDisposed)
                mock.AutoReadyOnOpen = true
                click(top)
                state(top, "暂停语音")
                mock.CreatedInstances[5].SimulateError(AwAUI.Media.MediaErrorCode.DecodeError, "test")
                state(top, "重试语音")
                pump()
                check(mock.CreatedInstances[5].IsDisposed)
            }
            click(top)
            state(top, "暂停语音")
            window.SendLifecycle(AwAUI.Platform.AppLifecycle.Background)
            window.SendLifecycle(AwAUI.Platform.AppLifecycle.Active)
            state(top, "播放语音")
            if (mock != null) check(mock.CreatedInstances[6].IsDisposed)
            click(top)
            state(top, "暂停语音")
            systemBack()
            waitForReviews(host, true) { pump() }
            if (mock != null) check(mock.CreatedInstances[7].IsDisposed)
            println("PASS $voices audio, pause, resume, switch, inline replies, retry, completion, background and dismissal")
        }

        fun checkReviews() {
            fun picture(id: String, emoji: Boolean = false) {
                for (i in 0..500) {
                    pump()
                    val image = find(id) as? ImageElement ?: continue
                    if (image.Content?.Bitmap == null) continue
                    val rect = image.GetBoundingClientRect()
                    if (rect.Width > 0 && rect.Height > 0 && (if (emoji) rect.Width <= 24 else rect.Width > 48))
                        return
                }
                val list = checkNotNull(find("review-list"))
                saveFrame(host, "$prefix-picture-error.png")
                error("Missing decoded comment image $id, offset=${list.ScrollController.OffsetY}, first=${find("comment-body-0")?.GetBoundingClientRect()}")
            }
            waitFor("review-2")
            check(find("review--1") != null && find("review--2") != null)
            if (jwt) check(find("review--3") != null)
            click("review-2")
            waitFor("comment-body-0", if (jwt) "比喻" else "猫")
            waitFor("review-more")
            waitForReviews(host, false) { pump() }
            if (jwt) {
                picture("comment-body-0-img-1")
                picture("preview-0-img-1", true)
                picture("comment-body-1-img-0")
                click("comment-body-0-img-1-open")
                waitFor("picture-viewer")
                val before = window.SafeAreaInsets
                window.SendSafeArea(AwAUI.Platform.Thickness(26.0, 47.0, 26.0, 34.0))
                repeat(4) { pump() }
                val close = checkNotNull(find("close-picture")).BoundingRect
                saveFrame(host, "$prefix-picture-safe.png")
                check(close.Top >= 47f && close.Right <= window.ClientSize.Width - 26f) {
                    "Picture close button outside safe area: $close"
                }
                window.SendSafeArea(before)
                repeat(4) { pump() }
                saveFrame(host, "$prefix-picture.png")
                systemBack()
                check(find("picture-viewer") == null && find("reviews") != null)
            }
            saveFrame(host, "$prefix-comments.png")
            val originalList = checkNotNull(find("review-list"))
            val originalComment = checkNotNull(find("comment-body-0"))
            val buttonOnScreen = checkNotNull(find("replies-0")).BoundingRect.Center.Y < originalList.BoundingRect.Bottom
            click("replies-0")
            if (jwt) click("replies-1")
            waitFor("reply-body-0-1", if (jwt) "那艘船" else "伏笔")
            check(find("review-list") === originalList && find("comment-body-0") === originalComment)
            check(find("review-title")?.TextContent == "第 2 段" && find("switch--1") != null)
            check(find("comment-body-1") != null && find("reply-body-0-2") == null)
            check(find("replies-0")?.GetAttribute("aria-expanded") == "true")
            if (jwt) {
                waitFor("reply-body-1-0", "第二组")
                if (buttonOnScreen && originalList.BoundingRect.Height > 200f) {
                    val first = checkNotNull(find("reply-body-0-0")).BoundingRect
                    check(first.Bottom <= originalList.BoundingRect.Bottom + 1f) { "First reply hidden at $first" }
                }
                picture("comment-body-0-img-1")
                picture("reply-body-0-0-img-1", true)
                picture("reply-body-0-1-img-1")
                click("reply-body-0-1-img-1-open")
                waitFor("picture-viewer")
                click("dismiss-picture")
                check(find("picture-viewer") == null && find("reply-list-0") != null)
                click("reply-more-0")
            }
            click("review-more")
            waitFor("comment-body-2", if (jwt) "第二页" else "手写信")
            waitFor("comments-end")
            if (jwt) {
                waitFor("reply-body-0-2", "第二页回复")
                check(find("reply-more-0") == null && find("reply-body-0-3") == null)
                systemBack()
                check(find("reply-list-1") == null && find("reply-list-0") != null)
                val scroll = originalList.ScrollController
                val top = checkNotNull(find("replies-0")).BoundingRect.Top
                scroll.JumpTo(0.0, scroll.OffsetY + (top - originalList.BoundingRect.Top) - 30.0)
                repeat(3) { pump() }
            }
            saveFrame(host, "$prefix-replies.png")
            host.Root.FocusManager.ClearFocus()
            systemBack()
            check(find("review-list") === originalList && find("reply-list-0") == null)
            check(find("comment-body-2") != null && find("replies-0")?.GetAttribute("aria-expanded") == "false")
            click("replies-0")
            check(find(if (jwt) "reply-body-0-2" else "reply-body-0-1") != null)
            click("replies-0")
            check(find("reply-list-0") == null)
            if (jwt) {
                val list = checkNotNull(find("review-list")?.ScrollController)
                list.JumpTo(0.0, list.MaxOffset.Y.toDouble())
                waitFor("comment-body-2-img-1-retry")
                click("comment-body-2-img-1-retry")
                waitFor("comment-body-2-img-1-retry")
            }
            click("switch--1")
            waitFor("review-title", "章评")
            waitFor("comment-body-0")
            if (jwt) picture("comment-body-0-img-1")
            if (withPictures) {
                decoded("comment-avatar-0")
                decoded("preview-avatar-0")
                repeat(3) { pump() }
                check(find("comment-avatar-0-letter") == null && find("comment-avatar-1-letter")?.TextContent == "春")
            }
            saveFrame(host, "$prefix-chapter-comments.png")
            click("replies-0")
            waitFor("reply-body-0-1")
            check(find("review-title")?.TextContent == "章评")
            if (jwt) {
                click("replies-1")
                waitFor("reply-retry-1")
                click("reply-retry-1")
                waitFor("reply-retry-1")
                check(find("reply-body-0-1") != null && find("review-more") != null && find("comment-error") == null)
            }
            click("switch--2")
            waitFor("review-title", "章末")
            waitFor("comment-body-0")
            check(find("reply-list-0") == null)
            if (jwt) {
                picture("comment-body-0-img-0")
                if (withPictures) decoded("comment-avatar-0")
                val list = checkNotNull(find("review-list")?.ScrollController)
                check(list.OffsetY < 1.0) { "New comment list opened at ${list.OffsetY}" }
                check(find("comment-body-31") == null) { "Mounted the entire comment feed" }
                list.JumpTo(0.0, list.MaxOffset.Y.toDouble())
                waitFor("comment-body-31", "第 31 条")
                check(find("comment-body-0") == null)
                check(find("comment-body-0-img-0") == null)
                if (withPictures) {
                    check(find("comment-avatar-0") == null)
                    decoded("comment-body-31-img-1")
                    click("comment-body-31-img-1-open")
                    decoded("picture-original")
                    click("dismiss-picture")
                }
                list.JumpTo(0.0, 0.0)
                picture("comment-body-0-img-0")
                if (withPictures) decoded("comment-avatar-0")
                val view = checkNotNull(find("review-list"))
                val afterPicture = checkNotNull(find("comment-body-0")?.Parent).BoundingRect.Bottom - view.BoundingRect.Top
                list.JumpTo(0.0, afterPicture.toDouble())
                waitFor("replies-1")
                click("replies-1")
                waitFor("reply-body-1-0")
                check(find("voice-reply-body-1-0") != null && find("reply-body-1-47") == null)
                val replyTop = list.OffsetY + checkNotNull(find("reply-list-1")).BoundingRect.Top - view.BoundingRect.Top
                list.JumpTo(0.0, replyTop + 2400.0)
                repeat(4) { pump() }
                check(find("reply-body-1-0") == null && find("reply-body-1-47") == null)
                check((1..46).any { i ->
                    val box = find("reply-body-1-$i")?.BoundingRect
                    box != null && box.Bottom > view.BoundingRect.Top && box.Top < view.BoundingRect.Bottom
                }) { "No visible replies after jumping into a long thread" }
                list.JumpTo(0.0, list.MaxOffset.Y.toDouble())
                waitFor("comment-body-31")
                check(find("reply-list-1") == null)
                list.JumpTo(0.0, afterPicture.toDouble())
                waitFor("reply-body-1-0")
                list.JumpTo(0.0, list.MaxOffset.Y.toDouble())
                waitFor("comment-body-31")
                val expandedHeight = list.MaxOffset.Y
                systemBack()
                repeat(3) { pump() }
                check(list.MaxOffset.Y < expandedHeight - 2000f && find("comment-body-31") != null)
                list.JumpTo(0.0, afterPicture.toDouble())
                waitFor("replies-1")
                check(find("review-list") === view && find("reply-list-1") == null)
                println("PASS bounded comments and replies, jump, reverse scroll and retained expansion")
                println("PASS review images, emoji, preview, back, retry and offscreen unloading")
                click("switch--3")
                waitFor("review-title", "作家说")
                waitFor("comment-body-0")
            }
            systemBack()
            waitForReviews(host, true) { pump() }
            click("review--1")
            waitFor("comment-body-0")
            if (find("article")?.IsInert == true) click("close-reviews")
            click("next")
            waitFor("chapter-heading", if (jwt) "风的方向" else "第二章")
            check(find("reviews") == null)
            if (jwt) check(find("review-2") == null)
            click("prev")
            waitFor("review-2")
            println("PASS paragraph, chapter, end notes, inline replies, independent pagination and chapter switch")
        }
        fun checkNotes() {
            click("bookmarks")
            if (live) waitFor("marks-status", "已同步")
            if (jwt) {
                click("marks-tab-3")
                waitFor("mark-0", "窗前")
                click("edit-mark-0")
                type("note-input", "晚风")
                click("save-note")
                waitFor("mark-0", "晚风")
                click("marks-tab-1")
                click("delete-mark-0")
                click("confirm-delete")
                waitFor("marks-status", "已同步")
                click("close-marks")
                return
            }
            click("add-bookmark")
            waitFor("mark-0")
            click("close-marks")
            val p = checkNotNull(find("paragraph-0-1"))
            val prose = if (p.HasClass("inlineReview")) p else checkNotNull(p.FirstChild)
            check(host.Root.Selection.Select(prose, 2, 6))
            waitFor("note-text")
            saveFrame(host, "$prefix-selection.png")
            if (resize == null) click("note-text") else resize.tap("note-text")
            waitFor("note-input")
            type("note-input", "窗前")
            click("ink-1")
            saveFrame(host, "$prefix-editor.png")
            click("save-note")
            click("marks-tab-3")
            waitFor("mark-0", "窗前")
            if (live) waitFor("marks-status", "已同步")
            saveFrame(host, "$prefix-marks.png")
            click("locate-mark-0")
            pump()
            check(host.Root.Selection.GetHighlights(prose).Count == 1)
            saveFrame(host, "$prefix-highlight.png")
            if (!live) {
                val docked = find("chapters") != null
                check(savedToc())
                click("toc")
                if (!docked) click("close-toc")
                check(find("chapters") == null && savedToc() == !docked)
                click("back")
                waitFor("shelf")
                click("continue")
                waitFor("article")
                check(find("chapters") == null) { "Reopening the book restored a hidden directory" }
                if (docked) {
                    click("toc")
                    check(find("chapters") != null && savedToc())
                }
                println("PASS directory preference after closing and reopening, docked=$docked")
                click("bookmarks")
                click("marks-tab-3")
                waitFor("mark-0", "窗前")
                click("delete-mark-0")
                click("confirm-delete")
                check(find("mark-0") == null)
                systemBack()
            }
            println("PASS selected text, notes, highlights, bookmark navigation")
        }
        click("connect")
        waitFor("error")
        if (live) {
            type("address", "http://127.0.0.1:18955")
            check(find("remember")?.GetAttribute("aria-checked") == "false")
            click("remember")
            check(find("remember")?.GetAttribute("aria-checked") == "true")
            if (jwt) {
                check(find("secret") == null)
                click("connect")
                waitFor("username")
                checkField("username")
                systemBack()
                check(find("username") == null && find("secret") == null)
                check((checkNotNull(find("address")) as InputElement).Value.isNotEmpty())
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
            systemBack()
            systemBack()
            waitFor("import-first")
            check(find("address") == null && !app.navigateBack())
            for (i in 0..100) { if (find("notice") == null) break; pump() }
            val picker = platform.HeadlessStorageProvider
            picker.EnqueueOpenFile(picker.CreateFile("山水集.txt", "第一章 湖心\n窗前的湖面泛起点点涟漪。\n石桥的另一端，灯火明灭。\n第二章 晚风\n渡口无人。" +
                "\n第三章 月光\n湖上有船。\n第四章 归帆\n树影摇曳。\n第五章 细雨\n水面泛波。\n第六章 过桥\n路灯亮起。\n第七章 归来\n远处是家。"))
            click("import-first")
            waitFor("continue")
            saveFrame(host, "$prefix-local.png")
            resize?.preparePhone(app)
            click("continue")
            waitFor("article")
            resize?.phoneReading(app)
            checkNotes()
            checkShortBook()
            click("back")
            waitFor("shelf")
            resize?.returnedToShelf(app)
            openLibrary()
            click("library-4")
            waitFor("library-note-0")
            saveFrame(host, "$prefix-library-notes.png")
            click("library-note-0")
            waitFor("article")
            click("back")
            waitFor("library-note-0")
            systemBack()
            settings()
            saveFrame(host, "$prefix-preferences.png")
            click("sample")
        }
        waitFor("book-1")
        check(find("library-sheet") == null)
        if (withPictures) {
            decoded("cover-3")
            decoded("cover-4")
            if (jwt) decoded("cover-2") else check(find("cover-2") == null)
            saveFrame(host, "$prefix-covers.png")
        }
        saveFrame(host, "$prefix-shelf.png")
        resize?.shelfSearch(app, platform.HeadlessSettings)
        if (live) {
            systemBack()
            waitFor("book-remote-1-1")
            check(!app.navigateBack()) { "System back must not disconnect a real account" }
            openLibrary()
            click("source-remote-1")
        }
        primary(PhysicalKey.KeyF)
        check(find("search")?.IsFocused == true) { "Find must work with no preceding click" }
        type("search", "湖")
        checkField("search")
        checkInlineAction("clear")
        check(find("book-1") != null && find("book-2") == null)
        systemBack()
        check(find("clear") == null && find("search")?.IsFocused == false)
        check(find("book-2") != null)
        openLibrary()
        if (find("close-library") != null) {
            systemBack()
            check(find("library-sidebar") == null && find("shelf") != null)
            openLibrary()
        }
        if (OperatingSystem.IsMacOS()) menuAction("隐藏侧栏") else click("toggle-sidebar")
        check(find("library-sidebar") == null)
        click("toggle-sidebar")
        click("library-1")
        if (!live) check(find("book-1") == null)
        systemBack()
        check(find(if (live) "book-remote-1-1" else "book-1") != null && find("shelf") != null)
        openLibrary()
        click("library-2")
        if (!live) check(find("book-1") != null)
        openLibrary()
        click("library-0")
        if (live) { openLibrary(); click("source-remote-1") }
        settings()
        click("appearance-dark")
        click("close-library-sheet")
        saveFrame(host, "$prefix-dark-shelf.png")
        settings()
        click("appearance-system")
        click("close-library-sheet")
        checkNotNull(find("search")).Focus()
        primary(PhysicalKey.Digit2)
        check(find("list")?.HasClass("selected") == true)
        primary(PhysicalKey.Digit1)
        check(find("grid")?.HasClass("selected") == true)
        click("list")
        click("sort")
        if (withPictures) {
            decoded("cover-3")
            decoded("cover-4")
            println("PASS decoded covers in grid and list, account=$jwt")
        }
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
            jumpTo(0)
            waitFor("chapter-heading", "前言")
        }
        if (!live) waitFor("review-2")
        if (!live) {
            // Cross a paragraph boundary and the inline review badge on compact screens.
            val first = checkNotNull(find("paragraph-0-1"))
            val last = checkNotNull(find("paragraph-0-2"))
            val start = if (first.HasClass("inlineReview")) first else checkNotNull(first.FirstChild)
            val end = if (last.HasClass("inlineReview")) last else checkNotNull(last.FirstChild)
            check(host.Root.Selection.Select(start, 4, end, 6))
            waitFor("mark-text")
            if (resize == null) click("mark-text") else resize.tap("mark-text")
            pump()
            check(host.Root.Selection.GetHighlights(start).Count == 1)
            check(host.Root.Selection.GetHighlights(end).Count == 1)
            click("bookmarks")
            click("marks-tab-2")
            click("delete-mark-0")
            click("confirm-delete")
            click("close-marks")
            pump()
            check(host.Root.Selection.GetHighlights(end).Count == 0)
        }
        if (live) check(find("comments") == null) // local TXT
        if (live && System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_ANNOTATIONS") == "1") checkNotes()
        saveFrame(host, "$prefix-reading.png")
        resize?.reading()
        resize?.reviewSheets(app, platform.HeadlessSettings)
        resize?.papers()
        resize?.pageTurns()
        val paper = checkNotNull(find("article"))
        if (find("typeset") != null) {
            click("typeset")
            check(find("size") != null)
            systemBack()
            check(find("size") == null && find("article") === paper)
        }
        showToc()
        type("chapter-search", "xxxxxxxx")
        check(find("toc-0") == null)
        systemBack()
        checkChapter(0)
        check(find("toc-0") != null && find("clear-toc") == null)
        if (find("close-toc") != null) {
            window.TypeKey(PhysicalKey.ArrowLeft, KeyModifiers.Alt)
            pump()
            check(find("chapters") == null && find("article") === paper)
        }
        if (!live) checkReviews()
        checkContinuous()
        showTools()
        primary(PhysicalKey.Equal)
        waitFor("size", "21")
        primary(PhysicalKey.Minus)
        waitFor("size", "20")
        click("larger")
        primary(PhysicalKey.Digit0)
        waitFor("size", "20")
        val hadSidebar = find("chapters") != null
        if (hadSidebar) click("toc")
        check(find("chapter-search") == null)
        checkNotNull(find("article")).Focus()
        primary(PhysicalKey.KeyF)
        waitFor("chapter-search")
        check(find("chapter-search")?.IsFocused == true)
        window.TypeKey(PhysicalKey.Escape)
        pump()
        if (hadSidebar) {
            check(!savedToc()) { "Find changed the saved sidebar preference" }
            click("toc")
        }
        click("next")
        waitFor("chapter-heading", if (live) "夜航" else "第二章")
        click("prev")
        waitFor("chapter-heading", if (live) "前言" else "第一章")
        pump()
        window.TypeKey(PhysicalKey.ArrowRight)
        waitFor("chapter-heading", if (live) "夜航" else "第二章")
        showToc()
        type("chapter-search", if (live) "春日" else "回邮")
        checkField("chapter-search")
        checkInlineAction("clear-toc")
        check(find("toc-0") == null)
        jumpTo(2)
        waitFor("chapter-heading", if (live) "春日" else "第三章")
        check(find("next")?.IsDisabled == true)
        jumpTo(0)
        waitFor("chapter-heading", if (live) "前言" else "第一章")
        pump()
        val chapterHeight = checkNotNull(find("section-0")).BoundingRect.Height
        val y = (chapterHeight - scroll().ViewportSize.Height).coerceAtLeast(chapterHeight / 3) * 0.43
        check(y > 40.0)
        scroll().JumpTo(0.0, y / 2)
        pump()
        scroll().JumpTo(0.0, y)
        pump()
        check(app.navigateBack())
        check(app.navigateBack()) { "A second back request must wait for the pending save" }
        waitFor("shelf")
        if (live) click("book-1") else click("continue")
        waitFor("article")
        pump()
        val restored = scroll().OffsetY
        println("Scroll $y -> $restored")
        check(kotlin.math.abs(restored - y) < 3.0)
        showTools()
        click("larger")
        waitFor("size", "21")
        click("night")
        click("sans")
        click("song")
        // On a tablet the directory can stay mounted behind reading settings.
        // Exercise the real Find command instead of focusing an inert input.
        if (find("settings-panel") != null && find("chapters") != null)
            check(find("chapter-search")?.IsInert == true)
        check(checkNotNull(find("song")).Focus())
        primary(PhysicalKey.KeyF)
        waitFor("chapter-search")
        pump()
        check(find("settings-panel") == null && find("chapter-search")?.IsFocused == true) {
            "Find must dismiss reading settings and focus chapter search"
        }
        checkField("chapter-search", dark = true)
        click("toc")
        pump()
        saveFrame(host, "$prefix-night.png")
        click("back")
        waitFor("shelf")
        settings()
        check(find("appearance-dark")?.HasClass("selected") == true)
        click("appearance-system")
        click("close-library-sheet")
        if (live) {
            checkLongBook()
            click("book-3")
            waitFor("article")
            if (voices != null && (jwt || System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_REVIEWS") == "1"))
                checkVoices()
            if (jwt) checkReviews()
            click("back")
            waitFor("shelf")
        }
        if (!live) {
            systemBack()
            waitFor("shelf")
            check(find("book-1") == null && find("continue") != null)
            check(!app.navigateBack())
            check(storage.GetAsync(LoginStore.Slot, CancellationToken.None).GetAwaiter().GetResult() == null)
        }
        println("PASS contextual back, nested panels, search, progress flush and root fallback")
        println("PASS live=$live login, appearance, focus, filters, shortcuts, reading and progress")
    }
    app.close()
    if (live) checkRemembered(storage, jwt)
}

private fun checkRemembered(storage: MemorySecureStorage, jwt: Boolean) {
    // Recreate the entire UI host. Only this test's simulated vault survives.
    val entry = checkNotNull(storage.GetAsync(LoginStore.Slot, CancellationToken.None).GetAwaiter().GetResult())
    check(entry.startsWith("http://127.0.0.1:18955\n" + if (jwt) "jwt:" else "lgd_"))
    if (jwt) check(!entry.contains(checkNotNull(System.Environment.GetEnvironmentVariable("AWALEGADO_TEST_PASSWORD"))))
    val app = Home(true, PlatformLoginStore(storage))
    headless(app, Size(390f, 844f), styles) { host, platform ->
        fun find(id: String) = locate(host.Root.RootElement, id)
        fun pump() { Thread.Sleep(16); platform.RunFrame() }
        for (i in 0..500) { pump(); if (find("book-remote-1-1") != null) break }
        check(find("book-remote-1-1") != null && find("notice") == null) { "Saved login did not restore shelf" }
        host.Root.Input.DispatchClick(checkNotNull(find("toggle-sidebar")))
        pump()
        host.Root.Input.DispatchClick(checkNotNull(find("manage-remote-1")))
        pump()
        host.Root.Input.DispatchClick(checkNotNull(find("leave")))
        pump()
        host.Root.Input.DispatchClick(checkNotNull(find("leave")))
        for (i in 0..200) { pump(); if (find("import-first") != null && find("leave") == null) break }
        check(find("import-first") != null && find("address") == null && find("leave") == null)
        check(storage.GetAsync(LoginStore.Slot, CancellationToken.None).GetAwaiter().GetResult() == null)
    }
    app.close()
    println("PASS saved login across UI host recreation and removal on disconnect")
}

internal fun locate(element: AwAUI.UI.Element, id: String): AwAUI.UI.Element? {
    if (element.Id == id) return element
    var child = element.FirstChild
    while (child != null) {
        val match = locate(child, id)
        if (match != null) return match
        child = child.NextSibling
    }
    return null
}
