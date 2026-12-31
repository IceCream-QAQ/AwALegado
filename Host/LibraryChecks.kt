package awalegado

import AwAUI.Platform.MemorySecureStorage
import AwAUI.Platform.MemoryPreferencesStore
import AwAUI.Headless.HeadlessWindow
import AwAUI.Size
import Legado.LoginStore
import Legado.NativeStorage
import Legado.Verification.PlatformLoginStore
import System.IO.Directory
import System.Threading.CancellationToken
import System.Threading.Thread
import awaui.kotlin.hosting.*

internal fun waitForLibrarySheet(host: AwAUI.UI.UIHost, pump: () -> Unit) {
    for (i in 0..80) {
        val scrim = locate(host.Root.RootElement, "dismiss-library-sheet") ?: return
        if (scrim.VisualOverride.IsIdentity) { pump(); return }
        pump()
    }
    error("Library sheet did not settle")
}

// The fixture serves two independent namespaces with the same numeric book ID.
// Only the simulated OS vault and this test's local directory survive a restart.
internal fun checkLibraries(prefix: String, port: Int) {
    val base = "http://127.0.0.1:$port"
    val store = MemorySecureStorage()
    val preferences = MemoryPreferencesStore()
    val dir = Directory.CreateTempSubdirectory("awalegado-library-ui-")
    val local = NativeStorage(dir.FullName)
    fun saved() = store.GetAsync(LoginStore.Slot, CancellationToken.None).GetAwaiter().GetResult().orEmpty()
    fun remember(value: String) {
        store.SetAsync(LoginStore.Slot, value, CancellationToken.None).GetAwaiter().GetResult()
    }
    fun launch(first: Boolean) {
        val app = Home(true, PlatformLoginStore(store))
        app.readingOptions().Store = preferences
        app.LibraryStorage = local
        headless(app, if (first) Size(1120f, 720f) else Size(390f, 844f), styles) { host, platform ->
            fun pump() { Thread.Sleep(18); platform.RunFrame() }
            fun find(id: String) = locate(host.Root.RootElement, id)
            fun waitFor(id: String, text: String = "") {
                for (i in 0..300) {
                    pump()
                    val element = find(id)
                    if (element != null && element.TextContent.contains(text)) return
                }
                saveFrame(host, "$prefix-error.png")
                error("Expected $id $text")
            }
            fun click(id: String) {
                val element = checkNotNull(find(id)) { "Missing $id" }
                check(!element.IsInert && !element.IsDisabled) { "Unavailable $id" }
                host.Root.Input.DispatchClick(element)
                pump()
            }
            fun sidebar() { if (find("library-sidebar") == null) click("toggle-sidebar") }
            fun all() { sidebar(); click("library-0") }
            fun rename(index: Int, alias: String) {
                sidebar()
                click("manage-remote-$index")
                waitFor("library-name")
                check(checkNotNull(find("library-name")).Focus())
                (host.Window as HeadlessWindow).SendText(alias)
                pump()
                click("rename-library")
                check(find("library-sheet") == null)
            }
            fun read(id: String, text: String, bookmark: Boolean) {
                click(id)
                waitFor("chapter-heading", text)
                val article = checkNotNull(find("article")?.ScrollController)
                article.JumpTo(0.0, 240.0)
                repeat(4) { pump() }
                click("bookmarks")
                if (bookmark) {
                    click("add-bookmark")
                    waitFor("mark-0")
                } else check(find("mark-0") == null)
                click("close-marks")
                click("back")
                waitFor("shelf")
            }
            waitFor("book-remote-1-1")
            check(find("address") == null)
            if (first) {
                sidebar()
                click("add-library")
                click("provider-legado")
                click("key-mode")
                app.address = "$base/west"
                app.apiKey = "lgd_west"
                pump()
                click("remember")
                click("connect")
                waitFor("book-1")
                check(saved().contains("lgd_east") && saved().contains("lgd_west"))
                rename(1, "东岸书房")
                rename(2, "西岸藏书")
                all()
                val picker = platform.HeadlessStorageProvider
                picker.EnqueueOpenFile(picker.CreateFile("南风.txt", "第一章 清晨\n木窗外是一片树林。"))
                click("import-book")
                waitFor("book-remote-2-1")
                for (i in 0..120) { if (find("notice") == null) break; pump() }
                waitFor("shelf-count", "3 本")
                check(checkNotNull(find("shelf-count")).BoundingRect.Height < 26f)
                saveFrame(host, "$prefix-all.png")
                read("book-remote-1-1", "东岸", true)
                read("book-remote-2-1", "西岸", false)
                sidebar()
                click("library-4")
                waitFor("library-note-0")
                click("library-note-0")
                waitFor("chapter-heading", "东岸")
                click("back")
                waitFor("shelf")
            } else {
                waitFor("book-remote-2-1")
                waitFor("library-warning")
                saveFrame(host, "$prefix-mobile.png")
                sidebar()
                click("source-remote-1")
                waitFor("library-title", "东岸书房")
                sidebar()
                click("source-remote-3")
                waitFor("source-error")
                saveFrame(host, "$prefix-offline.png")
                sidebar()
                click("source-local")
                waitFor("continue")
                click("continue")
                waitFor("chapter-heading", "清晨")
                click("back")
                waitFor("shelf")
                sidebar()
                click("library-3")
                waitFor("library-title", "已读完")
                check(find("book-remote-1-1") == null && find("book-remote-2-1") == null)
                waitFor("shelf-count", "1 本")
                all()
                saveFrame(host, "$prefix-finished.png")
                sidebar()
                click("manage-remote-2")
                waitForLibrarySheet(host) { pump() }
                saveFrame(host, "$prefix-manage.png")
                click("leave")
                click("leave")
                for (i in 0..180) { pump(); if (find("library-sheet") == null) break }
                check(!saved().contains("lgd_west") && saved().contains("lgd_east") && saved().contains("lgd_offline"))
                all()
                waitFor("book-remote-1-1")
                check(find("book-remote-2-1") == null)
            }
        }
        app.close()
    }
    try {
        remember("$base/east\nlgd_east")
        launch(true)
        remember(saved() + "\n$base/offline\nlgd_offline")
        launch(false)
        println("PASS local and remote shelves, colliding IDs, notes, offline recovery and selective removal")
    } finally { dir.Delete(true) }
}
