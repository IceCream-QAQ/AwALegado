package awalegado

import AwAUI.UI.ImageSource
import AwAUI.UI.Role
import System.Threading.CancellationToken
import System.Exception
import Legado.*
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

private const val loginName = "AwALegado.OpenAPI.v1"

class Home(private val isolated: Boolean = false) : View() {
    var address by state("")
    var apiKey by state("")
    private var exposed by state(false)
    private var remember by state(false)
    private var help by state(false)
    private var stored = false
    private var busy by state("")
    private var message by state("")
    private var active: Detail? = null
    private var opened: Page? = null
    private var screen by state("connect")
    private var session: Session? = null
    private var shelf by state(emptyArray<Book>())
    private val model = ShelfModel()
    private val appearance = Appearance()
    private val keyField = ref()
    private val artwork = ImageSource.FromBytes(Session.Artwork, "paper")
    private val storage get() = Root?.Host?.Platform?.SecureStorage

    private var releaseListeners: () -> Unit = {}
    override fun onDisappear() {
        releaseListeners()
        appearance.detach()
    }

    override fun onAppear() {
        val root = checkNotNull(Root)
        appearance.attach(root)
        val subscription = root.LayoutCompleted.subscribe {
            val width = root.ViewportSize.Width.toInt()
            if (width > 0) model.windowWidth = width
        }
        // The shelf can be entered with no focused element. Register commands
        // at the root so the first shortcut also works before the first click.
        val keys = root.Input.PreviewKeyDown.subscribe { event ->
            if (screen == "shelf" && !event.DefaultPrevented) model.shortcut(event) { refresh() }
        }
        releaseListeners = { subscription.close(); keys.close() }
        if (isolated) return
        val vault = storage ?: return
        if (!vault.IsSupported) return
        try {
            val saved = vault.GetAsync(loginName, CancellationToken.None).GetAwaiter().GetResult()
            if (!saved.isNullOrBlank() && saved.contains('\n')) {
                address = saved.substringBefore('\n')
                apiKey = saved.substringAfter('\n')
                stored = true
                remember = true
                connect(false)
            }
        } catch (_: Exception) { message = "无法读取系统钥匙串，请手动连接。" }
    }

    private fun storeLogin(save: Boolean) {
        if (!save && !stored) return
        try {
            val vault = storage
            if (vault == null || !vault.IsSupported) {
                message = "当前系统无法使用安全存储，本次连接未保存。"
                return
            }
            if (save) {
                vault.SetAsync(loginName, address.trim() + "\n" + apiKey.trim(), CancellationToken.None).GetAwaiter().GetResult()
            } else {
                vault.RemoveAsync(loginName, CancellationToken.None).GetAwaiter().GetResult()
            }
            stored = save
        } catch (_: Exception) {
            message = if (save) "写入钥匙串失败，本次连接未保存。" else "未能删除已保存的连接，请检查钥匙串。"
        }
    }

    private fun forget() {
        storeLogin(false)
        apiKey = ""
        remember = false
    }

    fun close() {
        session?.Dispose()
        session = null
    }

    private fun cancel() {
        message = ""
        session?.Cancel()
        busy = ""
    }

    private fun fail(reason: String) {
        busy = ""
        message = reason
    }

    private fun connect(sample: Boolean) {
        if (busy.isNotEmpty()) return
        message = ""
        close()
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        try {
            val connection = Session(address, apiKey, sample) { task -> dispatcher.Post(task) }
            session = connection
            busy = "正在连接"
            connection.Shelf({ books ->
                if (!sample) storeLogin(remember)
                apiKey = ""
                exposed = false
                busy = ""
                shelf = books
                screen = "shelf"
            }, { fail(it) })
        } catch (ex: Exception) { fail(Session.Explain(ex)) }
    }

    private fun disconnect() {
        message = ""
        if (session?.IsSample == false) forget()
        close()
        busy = ""
        model.choose(0)
        shelf = emptyArray<Book>()
        screen = "connect"
    }

    private fun UiScope.connectForm() {
        val waiting = busy.isNotEmpty()
        HStack {
            VStack {
                HStack {
                    brand()
                    Spacer()
                    appearancePicker(appearance)
                }.fixed().css("padding:22px 28px 0")
                ScrollView {
                    VStack {
                        VStack {
                            Text("连接书架").classes("h1").configureElement { it.Role = Role.Heading }
                            Text("连接 Legado Web，同步书架与阅读进度。")
                                .classes("note").css("margin-top:6px")
                            HStack {
                                Text("服务器地址").classes("label")
                                Spacer()
                                if (address.startsWith("http://", ignoreCase = true) && !address.startsWith("http://127.0.0.1")
                                    && !address.startsWith("http://localhost")) Text("公网请使用 HTTPS").classes("hint")
                            }.height(28).css("margin-top:21px")
                            HStack(9) {
                                Icon("server").size(15)
                                TextField("http://localhost:8955", address) {
                                    if (stored && it != address) apiKey = ""
                                    address = it
                                    message = ""
                                }.id("address").expanded().disabled { waiting }.accessibilityLabel("服务器地址")
                                    .onSubmit { keyField.Current?.Focus() }
                            }.classes("field").css("margin-top:3px")
                            HStack {
                                Text("API Key").classes("label")
                                Spacer()
                                Button(action = { help = !help }) {
                                    HStack(4) {
                                        Icon("circle-help").size(13)
                                        Text(if (help) "收起说明" else "如何获取")
                                    }
                                }.classes("link").id("help").accessibilityLabel("如何获取 API Key")
                                    .configureElement { it.Attributes["aria-expanded"] = help.toString() }
                            }.css("margin-top:13px")
                            HStack(9) {
                                Icon("key-round").size(15)
                                TextField("输入 lgd_ 开头的密钥", apiKey) { apiKey = it; message = "" }
                                    .apply { InputType = if (exposed) "text" else "password"; IsSensitive = true }
                                    .expanded().id("secret").ref(keyField).accessibilityLabel("API Key")
                                    .disabled { waiting }.onSubmit { connect(false) }
                                symbol(if (exposed) "eye-off" else "eye", if (exposed) "隐藏密钥" else "显示密钥") {
                                    exposed = !exposed
                                }.id("reveal").pressed(exposed)
                            }.classes("field").css("margin-top:3px;padding-right:4px")
                            if (help) Text("在网页版打开「我的 → API Key」，创建并复制密钥。")
                                .classes("hint").css("margin-top:7px")
                            HStack {
                                Button(action = { remember = !remember }) {
                                    HStack(8) {
                                        VStack {
                                            if (remember) Icon("check").size(12)
                                        }.classes(if (remember) "check checked" else "check")
                                        Text("保存到系统钥匙串").fontSize(13)
                                    }
                                }.classes("link").id("remember").disabled { waiting }
                                    .accessibilityLabel("保存到系统钥匙串").configureElement {
                                        it.Role = Role.CheckBox
                                        it.Attributes["aria-checked"] = remember.toString()
                                    }
                                Spacer()
                                if (stored && !waiting) Button("忘记连接") {
                                    message = ""
                                    forget()
                                }.classes("link")
                            }.css("margin-top:10px")
                            if (message.isNotEmpty()) HStack(8) {
                                Icon("circle-alert").size(15)
                                Text(message).expanded().id("error")
                            }.classes("notice").padding(10).cornerRadius(7).css("margin-top:8px")
                                .configureElement { it.Role = Role.Alert }
                            Button(action = { if (waiting) cancel() else connect(false) }) {
                                HStack(8) {
                                    Text(if (waiting) "正在连接，点击取消" else "连接书架")
                                    Icon(if (waiting) "x" else "arrow-right").size(15)
                                }
                            }.classes("primary").id("connect").fillWidth().css("margin-top:18px")
                            Button(action = { connect(true) }) {
                                HStack(7) { Icon("book-open").size(15); Text("打开试读书架") }
                            }.classes("outline").fillWidth().css("margin-top:10px").id("sample").disabled { waiting }
                        }.fixed().css("width:100%;max-width:344px")
                    }.fixed().fillWidth().css("align-items:center;justify-content:center;min-height:100%;padding:24px 36px 70px")
                }.expanded().css("min-height:0")
            }.expanded().fillHeight().css("min-width:0")
            VStack {
                VStack {
                    Image(artwork).fillWidth().fillHeight().css("object-fit:cover")
                        .opacity(if (appearance.dark) 0.67 else 1.0).configureElement { it.Role = Role.Presentation }
                }.fillWidth().fillHeight().css("border-radius:13px;overflow:hidden;background-color:#101010")
            }.fillHeight().fixed().css("width:50%;padding:12px 12px 12px 0")
        }.classes(appearance.classes).onKeyDown { ev ->
            if (!ev.IsComposing && ev.Key == "Escape" && (waiting || help)) {
                if (waiting) cancel() else help = false
                ev.PreventDefault()
            }
        }
    }

    private fun refresh() {
        if (busy.isNotEmpty()) return
        busy = "正在刷新书架"
        message = ""
        session?.Shelf({ shelf = it; busy = "" }, { fail(it) })
    }

    private fun open(book: Book) {
        if (busy.isNotEmpty()) return
        message = ""
        busy = "正在打开《${book.Name}》"
        session?.Open(book.Id, { detail, page ->
            busy = ""
            active = detail
            opened = page
            screen = "reading"
        }, { fail(it) })
    }

    private fun menus() {
        val root = Root ?: return
        if (screen == "connect") {
            root.installMenus(appearance, "AwALegado", {}) {
                group("书架") {
                    item("连接书架", enabled = busy.isEmpty()) { connect(false) }
                    item("打开试读书架", enabled = busy.isEmpty()) { connect(true) }
                }
            }
        } else if (screen == "shelf") {
            root.installMenus(appearance, "AwALegado", {
                item(if (model.sidebar) "隐藏侧栏" else "显示侧栏", "Meta+Control+S") { model.sidebar = !model.sidebar }
                item("网格视图", "Meta+1") { model.listing = false }.IsChecked = !model.listing
                item("列表视图", "Meta+2") { model.listing = true }.IsChecked = model.listing
            }) {
                group("书架") {
                    item("搜索图书", "Meta+F") { model.focus() }
                    item("刷新书架", "Meta+R", busy.isEmpty()) { refresh() }
                    item(if (session?.IsSample == true) "连接服务器…" else "断开连接") { disconnect() }
                }
            }
        }
    }

    override fun body() = ui {
        effect(screen, appearance.mode, model.sidebar, model.listing, busy) { menus() }
        if (screen == "connect") connectForm()
        else if (screen == "reading") {
            Reading(appearance, checkNotNull(session), checkNotNull(active), checkNotNull(opened)) { book ->
                shelf = shelf.map { if (it.Id == book.Id) book else it }.toTypedArray()
                active = null
                opened = null
                screen = "shelf"
            }
        } else library(appearance, model, checkNotNull(session), shelf, busy, message,
            { refresh() }, { cancel() }, { disconnect() }, { open(it) })
    }
}
