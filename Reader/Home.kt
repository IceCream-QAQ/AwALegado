package awalegado

import AwAUI.Platform.KeyModifiers
import AwAUI.Platform.PhysicalKey
import AwAUI.Platform.PointerButtons
import AwAUI.Platform.FilePickerOptions
import AwAUI.Platform.FilePickerFileType
import AwAUI.UI.ImageSource
import AwAUI.UI.KeyEvent
import AwAUI.UI.Role
import System.OperatingSystem
import System.Exception
import Legado.*
import Legado.Paging.ReadingSettings
import Legado.Verification.CapView
import Legado.Verification.PlatformLoginStore
import Legado.Verification.SiteLoginView
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

class Home(private val isolated: Boolean = false, private val deviceStore: LoginStore? = null) : View() {
    var address by state("")
    var apiKey by state("")
    private var account by state(true)
    private var webMode by state(false)
    private var siteView: SiteLoginView? = null
    private var fieldsReady by state(false)
    private var embedded by state(false)
    private val actionLabel get() = when {
        storageBusy -> "正在处理登录状态…"
        webMode -> "打开原站登录页"
        !account -> "连接书架"
        !fieldsReady -> "继续"
        else -> "登录并同步"
    }
    private var username by state("")
    private var password by state("")
    private val userField = ref()
    private var login: SignIn? = null
    private var verification by state<CapView?>(null)
    private var capReady by state(false)
    private var exposed by state(false)
    private var remember by state(false)
    private var help by state(false)
    private var stored by state(false)
    private var canRemember by state(true)
    private var storageBusy by state(false)
    private var busy by state("")
    private var message by state("")
    private var reader: Reading? = null
    private val readingSettings = ReadingSettings()
    fun readingOptions(): ReadingSettings = readingSettings
    private var screen by state("connect")
    private var session: Session? = null
    var LibraryStorage: ReaderStorage? = null
    private var previous: Session? = null
    private var previousShelf = emptyArray<Book>()
    private var shelf by state(emptyArray<Book>())
    private val viewport = Viewport()
    private val model = ShelfModel(viewport)
    private val updates get() = model.updates
    private val updateVisible get() = updates?.visible == true && (screen == "connect" || screen == "shelf") &&
        !storageBusy && busy.isEmpty() && verification == null

    private val appearance = Appearance()
    private val keyField = ref()
    private val formScroll = scrollController()
    private val artwork = ImageSource.FromBytes(Session.Artwork, "paper")
    private var storage: LoginStore? = null

    fun enableUpdates(destination: UpdateDestination? = null, client: ReleaseClient? = null) {
        val target = UpdateTarget.Current() ?: return
        model.updates = UpdateDialog(client ?: ReleaseClient(target)).also { it.destination = destination }
    }

    private var releaseListeners: () -> Unit = {}
    override fun onDisappear() {
        updates?.detach()
        releaseListeners()
        appearance.detach()
        storage = null
        close()
    }

    override fun onAppear() {
        val root = checkNotNull(Root)
        voiceEvent("ready")
        readingSettings.Load(root.Platform.Preferences, isolated)
        updates?.attach(root, readingSettings.Store)
        appearance.attach(root)
        val stopMeasuring = viewport.observe(root)
        // Navigation works even if a panel just removed the focused control.
        val keys = root.Input.PreviewKeyDown.subscribe { event ->
            if (!event.DefaultPrevented && !event.IsComposing) {
                if (isBackKey(event)) {
                    if (event.IsRepeat || navigateBack()) {
                        event.PreventDefault()
                        event.StopPropagation()
                    }
                } else if (!updateVisible && screen == "shelf") model.shortcut(event) { refresh() }
            }
        }
        val pointer = root.Input.PreviewPointerDown.subscribe { event ->
            if (!event.DefaultPrevented && event.Button == PointerButtons.X1 && navigateBack()) {
                event.PreventDefault()
                event.StopPropagation()
            }
        }
        val lifecycle = checkNotNull(root.Host).LifecycleChanged.subscribe {
            if (it == AwAUI.Platform.AppLifecycle.Active && screen != "reading") updates?.checkLatest(false)
            if (it == AwAUI.Platform.AppLifecycle.Background) reader?.stopVoice()
            if (it == AwAUI.Platform.AppLifecycle.Active && (screen == "reading" || screen == "shelf"))
                session?.Notes?.Resume(shelf)
        }
        val images = root.Images.Loaded.subscribe { source, error ->
            if (source is ReaderImage) {
                source.failed = error != null
                source.ready = error == null
            }
        }
        val layout = root.LayoutCompleted.subscribe {
            val connection = session
            if (connection != null && screen == "shelf") model.covers.layout(connection, model.bookList.Current)
            else model.covers.clear()
        }
        releaseListeners = {
            stopMeasuring(); keys.close(); pointer.close(); lifecycle.close()
            images.close(); layout.close()
        }
        val vault = deviceStore ?: PlatformLoginStore(root.Platform.SecureStorage)
        storage = vault
        canRemember = vault.IsSupported
        if (isolated || !canRemember) return
        val dispatcher = checkNotNull(root.Host?.Dispatcher)
        storageBusy = true
        vault.Load({ dispatcher.Post(it) }, { saved, ok ->
            if (IsMounted && storage === vault) {
                storageBusy = false
                stored = !ok || saved != null
                if (!ok) message = "无法读取保存的连接，请重新登录或选择「忘记连接」。"
                else if (saved != null) {
                    address = saved.Address
                    account = saved.IsAccount
                    remember = true
                    connect(false, saved)
                }
            }
        })
    }

    private fun isBackKey(event: KeyEvent): Boolean = when (event.Modifiers) {
        KeyModifiers.None -> event.Key == "Escape" || event.Key == "BrowserBack" || event.Key == "GoBack"
        KeyModifiers.Meta -> event.PhysicalKey == PhysicalKey.BracketLeft
        // Alt+Left also moves by word in text fields.
        KeyModifiers.Alt -> event.PhysicalKey == PhysicalKey.ArrowLeft && Root?.Input?.ActiveTextInputElement == null
        else -> false
    }

    // A committed iOS edge swipe dismisses the entire sheet, including a
    // thread displayed inside it. The ordinary Back action still pops one level.
    fun edgeBack(): Boolean {
        if (IsMounted && screen == "reading" && reader?.dismissReviewSheet() == true) return true
        return navigateBack()
    }

    // A native back request pops one visible layer. Only the host decides
    // what to do at the root. In particular, Back never clears a saved login.
    fun navigateBack(): Boolean {
        if (!IsMounted) return false
        if (updateVisible) {
            updates?.dismiss()
            return true
        }
        if (storageBusy) return true
        when (screen) {
            "reading" -> reader?.navigateBack()
            "website" -> {
                if (busy.isNotEmpty() || siteView?.TryGoBack() != true) leaveWebsite()
            }
            "shelf" -> when {
                model.overlay && model.sidebar -> model.sidebar = false
                busy.isNotEmpty() || message.isNotEmpty() -> cancel()
                model.navigateBack() -> return true
                session?.IsLocal == true -> disconnect()
                session?.IsSample == true -> disconnect()
                else -> return false
            }
            "connect" -> when {
                busy.isNotEmpty() || verification != null -> cancel()
                help -> help = false
                message.isNotEmpty() -> message = ""
                exposed -> exposed = false
                fieldsReady -> {
                    endLogin()
                    password = ""
                    fieldsReady = false
                    embedded = false
                    Root?.FocusManager?.ClearFocus()
                }
                else -> return false
            }
            else -> return false
        }
        return true
    }

    private fun storeLogin(value: String?, done: () -> Unit = {}) {
        if (value == null && !stored) { done(); return }
        val vault = checkNotNull(storage)
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        storageBusy = true
        vault.Change(address, value, { dispatcher.Post(it) }, { ok ->
            if (IsMounted && storage === vault) {
                storageBusy = false
                if (ok) stored = value != null
                else {
                    stored = true // Leave the explicit removal action available.
                    remember = false
                    message = if (value != null) "登录未保存，重启后需重新登录。" else "删除失败，请重试「忘记连接」。"
                }
                done()
            }
        })
    }

    private fun forget() {
        storeLogin(null)
        apiKey = ""
        password = ""
        remember = false
    }

    private fun endLogin() {
        login?.Dispose()
        login = null
        verification = null
    }

    fun close() {
        model.covers.clear()
        reader?.stopVoice()
        endLogin()
        previous?.Dispose()
        previous = null
        previousShelf = emptyArray<Book>()
        session?.Dispose()
        session = null
    }

    private fun cancel() {
        message = ""
        endLogin()
        session?.Cancel()
        busy = ""
    }

    private fun fail(reason: String, restoring: Boolean = false) {
        endLogin()
        busy = ""
        if (reason == AccountLibrary.Expired || reason == WebLibrary.KeyRejected) {
            if (screen == "shelf") disconnect() else if (restoring) forget()
        }
        message = reason
    }

    private fun enter(connection: Session, credential: String, restoring: Boolean = false) {
        connection.Attach(libraryStorage())
        session = connection
        busy = if (connection.IsLocal) "正在读取本地书架" else "正在同步书架"
        connection.Shelf({ books ->
            apiKey = ""
            password = ""
            exposed = false
            val openShelf = {
                busy = ""
                shelf = books
                screen = "shelf"
            }
            // Do not rewrite the vault on every cold start. A transient network
            // error before this point leaves the last working login intact.
            if (connection.IsSample || connection.IsLocal || restoring) openShelf()
            else storeLogin(if (remember) credential else null, openShelf)
        }, { fail(it, restoring) })
    }

    private fun signedIn(connection: Session, ticket: String, restoring: Boolean = false) {
        username = login?.Account ?: username
        endLogin()
        password = ""
        enter(connection, "jwt:$ticket", restoring)
    }

    private fun submit(attempt: SignIn, proof: String) {
        if (login !== attempt) return
        verification = null
        busy = "正在登录"
        attempt.Submit(username, password, proof, { client, ticket -> signedIn(client, ticket) }, { fail(it) })
    }

    private fun connect(sample: Boolean, saved: SavedConnection? = null) {
        if (storageBusy || busy.isNotEmpty()) return
        if (!sample && webMode && saved == null) {
            openWebsite()
            return
        }
        message = ""
        close()
        exposed = false
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        try {
            if (sample || !account) {
                val key = saved?.Credential ?: apiKey.trim()
                enter(Session(address, key, sample) { task -> dispatcher.Post(task) }, key, saved != null)
                return
            }
            val attempt = SignIn(address) { task -> dispatcher.Post(task) }
            login = attempt
            if (saved != null) {
                busy = "正在恢复登录"
                attempt.Restore(saved.Credential, { client, ticket -> signedIn(client, ticket, true) }, { fail(it, true) })
                return
            }
            if (!fieldsReady) {
                // Resolve the login flow before asking for a password. Sites with
                // Cap own the complete challenge, form and server verification.
                busy = "正在检查登录方式"
                attempt.Check({ challenge ->
                    if (challenge.Required) openWebsite()
                    else {
                        busy = ""
                        fieldsReady = true
                        Root?.RequestAfterLayout { userField.Current?.Focus() }
                    }
                }, { fail(it) })
                return
            }
            if (username.isBlank() || password.isEmpty()) {
                fail("请输入用户名和密码。")
                return
            }
            busy = "正在检查登录配置"
            attempt.Check({ challenge ->
                if (challenge.Required && !embedded) openWebsite()
                else if (challenge.Required) {
                    busy = "等待人机验证"
                    capReady = false
                    verification = CapView(challenge, appearance.dark,
                        { proof -> submit(attempt, proof) },
                        { reason ->
                            if (login === attempt) {
                                mode(true, true, fromChallenge = true)
                                fail(reason)
                            }
                        }, { if (login === attempt) capReady = true })
                } else submit(attempt, "")
            }, { fail(it) })
        } catch (ex: Exception) { fail(Session.Explain(ex)) }
    }

    private fun mode(useAccount: Boolean, web: Boolean = false, fromChallenge: Boolean = false) {
        if (!fromChallenge && (storageBusy || busy.isNotEmpty() || account == useAccount && webMode == web)) return
        account = useAccount
        webMode = web
        fieldsReady = false
        embedded = false
        password = ""
        apiKey = ""
        message = ""
        help = false
        exposed = false
    }

    private fun openWebsite() {
        if (siteView != null) return
        cancel()
        close()
        account = true
        webMode = true
        fieldsReady = false
        embedded = false
        exposed = false
        password = ""
        apiKey = ""
        help = false
        try {
            val view = SiteLoginView(address) { status -> message = status }
            siteView = view
            screen = "website"
            message = "正在打开登录页…"
        } catch (ex: Exception) { fail(Session.Explain(ex)) }
    }

    private fun leaveWebsite() {
        cancel()
        siteView = null
        screen = "connect"
    }

    private fun importLogin(view: SiteLoginView) {
        if (busy.isNotEmpty() || view !== siteView) return
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        busy = "确认登录中"
        message = ""
        view.Connect({ ticket ->
            if (view === siteView) {
                val attempt = SignIn(view.Address) { task -> dispatcher.Post(task) }
                login = attempt
                attempt.Restore(ticket, { client, verified ->
                    if (view === siteView && attempt === login) {
                        siteView = null
                        screen = "connect"
                        signedIn(client, verified)
                    } else client.Dispose()
                }, { reason ->
                    if (view === siteView && attempt === login) fail(reason)
                })
            }
        }, { reason ->
            if (view === siteView) fail(reason)
        })
    }

    private fun useEmbeddedLogin() {
        leaveWebsite()
        mode(true)
        fieldsReady = true
        embedded = true
        Root?.RequestAfterLayout { userField.Current?.Focus() }
    }

    private fun UiScope.website(view: SiteLoginView) {
        val waiting = busy.isNotEmpty()
        val compact = viewport.compact
        VStack {
            HStack(if (compact) 4 else 10) {
                if (compact) symbol("chevron-left", "返回") { leaveWebsite() }.id("web-back")
                else {
                    command("chevron-left", "返回") { leaveWebsite() }.id("web-back")
                    divider()
                }
                Icon(if (view.Secure) "lock" else "circle-alert").size(15)
                VStack(1) {
                    Text(view.HostName).single().bold()
                    if (!compact && !view.Secure) Text("HTTP · 仅在可信网络登录").classes("hint")
                }.css(if (compact) "flex:1;min-width:0" else "max-width:230px;min-width:0")
                symbol("refresh-cw", "重新加载登录页") {
                    message = "正在重新加载登录页…"
                    view.Reload()
                }.id("reload-web").disabled { waiting }
                if (!compact) {
                    Spacer()
                    Button("改用内置登录") { useEmbeddedLogin() }.classes("quiet command").id("use-embedded").disabled { waiting }
                    divider()
                    Text("在网页中登录后").classes("hint")
                }
                Button(action = { importLogin(view) }) {
                    HStack(8) {
                        Text(if (waiting) busy else "连接书架")
                        if (!compact) Icon("arrow-right").size(14)
                    }
                }.classes("primary").height(if (compact) 44 else 32).id("use-web-session").disabled { waiting }
            }.key("login-bar").toolbar("网页登录")
            if (compact) HStack(8) {
                Text(if (view.Secure) "登录后点「连接书架」" else "HTTP · 仅在可信网络登录")
                    .classes("hint").expanded()
                Button("改用内置登录") { useEmbeddedLogin() }.classes("link").id("use-embedded").disabled { waiting }
            }.key("login-options").padding(horizontal=16).fixed()
            // Keep both siblings mounted. Removing a preceding unkeyed row can
            // unmount the live WKWebView and dispose its controller mid-login.
            VStack {
                if (message.isNotEmpty()) HStack(7) {
                    Icon("info").size(15)
                    Text(message).expanded().single().id("web-status")
                }.classes("notice").height(36).fixed().padding(horizontal=22)
            }.key("login-notice").height(if (message.isEmpty()) 0 else 36).fixed()
            VStack { node(view) }.key("login-surface").expanded().fillWidth().css("min-height:0")
        }.screen(appearance, viewport)
    }

    private fun UiScope.credentials(waiting: Boolean, sectionGap: Int) {
        HStack(2) {
            Button("账号登录") { mode(true) }.segment(account && !webMode).expanded().id("account-mode").disabled { waiting }
            Button("网页登录") { mode(true, true) }.segment(webMode).expanded().id("web-mode").disabled { waiting }
            Button("API Key") { mode(false) }.segment(!account).expanded().id("key-mode").disabled { waiting }
        }.classes("segments").fillWidth().css("margin-top:${sectionGap}px")
        HStack {
            Text("服务器地址").classes("label")
            Spacer()
            if (address.startsWith("http://", ignoreCase = true) && !address.startsWith("http://127.0.0.1")
                && !address.startsWith("http://localhost")) Text("公网请使用 HTTPS").classes("hint")
        }.height(26).css("margin-top:12px")
        HStack(9) {
            Icon("server").size(15)
            TextField("http://localhost:8955", address) {
                if (it != address) {
                    apiKey = ""
                    username = ""
                    password = ""
                    exposed = false
                    embedded = false
                    fieldsReady = false
                }
                address = it
                message = ""
            }.id("address").expanded().disabled { waiting }.accessibilityLabel("服务器地址")
                .onSubmit { if (webMode || account && !fieldsReady) connect(false) else if (account) userField.Current?.Focus() else keyField.Current?.Focus() }
        }.classes("field").css("margin-top:3px")
        if (webMode) {
            HStack(10) {
                Icon("shield-check").size(17)
                Text("在原站网页完成登录和人机验证。看到书架后，点击右上角「连接书架」使用本次会话。")
                    .classes("note").expanded()
            }.padding(12).classes("plate").fixed().css("margin-top:15px")
            return
        }
        if (account && !fieldsReady) {
            Text("填写地址后自动检测登录方式。需要人机验证时，将在应用内打开原站登录页。")
                .classes("hint").fillWidth().fixed().css("margin-top:9px")
            return
        }
        if (account) {
            Text("用户名").classes("label").css("margin-top:13px;margin-bottom:6px")
            HStack(9) {
                Icon("user-round").size(15)
                TextField("Legado Web 用户名", username) { username = it; message = "" }
                    .id("username").ref(userField).expanded().disabled { waiting }.accessibilityLabel("用户名")
                    .onSubmit { keyField.Current?.Focus() }
            }.classes("field")
        }
        val label = if (account) "密码" else "API Key"
        HStack {
            Text(label).classes("label")
            Spacer()
            if (!account) Button(action = { help = !help }) {
                HStack(4) {
                    Icon("circle-help").size(13)
                    Text(if (help) "收起说明" else "如何获取")
                }
            }.classes("link").id("help").accessibilityLabel("如何获取 API Key")
                .configureElement { it.Attributes["aria-expanded"] = if (help) "true" else "false" }
        }.height(if (viewport.compact && !account) 44 else 26).css("margin-top:9px")
        HStack(9) {
            Icon(if (account) "lock" else "key-round").size(15)
            TextField(if (account) "输入密码" else "输入 lgd_ 开头的密钥", if (account) password else apiKey) {
                if (account) password = it else apiKey = it
                message = ""
            }.apply { InputType = if (exposed) "text" else "password"; IsSensitive = true }
                .expanded().key(label).id("secret").ref(keyField).accessibilityLabel(label)
                .disabled { waiting }.onSubmit { connect(false) }
            symbol(if (exposed) "eye-off" else "eye", if (exposed) "隐藏$label" else "显示$label") {
                exposed = !exposed
            }.id("reveal").pressed(exposed).disabled { waiting }
        }.classes("field").css("margin-top:3px;padding-right:4px")
        if (help) Text("在网页版打开「我的 → API Key」，创建并复制密钥。")
            .classes("hint").css("margin-top:6px")
    }

    private fun UiScope.verify(view: CapView) {
        Icon("shield-check").size(27)
        Text("完成人机验证").classes("h1").css("margin-top:14px")
        Text { if (capReady) "请在下方完成验证，成功后将自动继续登录。" else "正在加载验证组件…" }
            .id("cap-status").classes("note").css("margin:7px 0 18px")
        node(view)
        Button("改用原站网页登录") { openWebsite() }.classes("outline").fillWidth().id("cap-web").css("margin-top:16px")
        Button("取消登录") { cancel() }.classes("link").fillWidth().id("cancel-verification").css("margin-top:9px")
    }

    private fun libraryStorage(): ReaderStorage {
        val supplied = LibraryStorage
        if (supplied != null) return supplied
        val store = if (isolated) NativeStorage(System.IO.Directory.CreateTempSubdirectory("AwALegado-").FullName)
            else NativeStorage.desktop()
        LibraryStorage = store
        return store
    }

    private fun localShelf() {
        if (busy.isNotEmpty() || storageBusy || session?.IsLocal == true) return
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        endLogin()
        message = ""
        password = ""
        apiKey = ""
        if (screen == "shelf") {
            previous = session
            previousShelf = shelf
        } else close()
        model.choose(0)
        if (model.overlay) model.sidebar = false
        val local = Session.Local(libraryStorage()) { dispatcher.Post(it) }
        session = local
        shelf = emptyArray<Book>()
        screen = "shelf"
        enter(local, "")
    }

    private fun importBook() {
        val local = session ?: return
        if (!local.IsLocal || busy.isNotEmpty()) return
        val files = Root?.Platform?.Files ?: return
        val options = FilePickerOptions()
        options.Title = "导入图书"
        val type = FilePickerFileType("电子书和纯文本")
        for (pattern in listOf("*.txt", "*.epub", "*.md", "*.text")) type.Patterns.Add(pattern)
        for (mime in listOf("text/plain", "application/epub+zip", "text/markdown")) type.MimeTypes.Add(mime)
        for (uti in listOf("public.plain-text", "org.idpf.epub-container", "net.daringfireball.markdown"))
            type.AppleUniformTypeIdentifiers.Add(uti)
        options.FileTypes.Add(type)
        message = ""
        busy = "正在导入图书"
        try {
            // Present the platform picker on the UI thread, read its stream on a worker.
            val choice = files.OpenFileAsync(options)
            local.Import({ library, token ->
                val file = choice.await()
                if (file == null) null else {
                    token.ThrowIfCancellationRequested()
                    val input = file.OpenReadAsync().await()
                    try { library.Import(file.Name, input, token) } finally { input.Dispose() }
                }
            }, { added ->
                busy = ""
                if (added != null) {
                    model.reset()
                    model.choose(0)
                    val duplicate = shelf.any { it.Id == added.Id }
                    if (duplicate) message = "《${added.Name}》已在本地书架。"
                    else shelf = (listOf(added) + shelf.toList()).toTypedArray()
                }
            }, { fail(it) })
        } catch (_: Exception) { fail("无法打开系统文件选择器。") }
    }

    private fun removeLocal(book: Book) {
        if (busy.isNotEmpty()) return
        val local = session ?: return
        if (!local.IsLocal) return
        busy = "正在移除图书"
        local.RemoveLocal(book.Id, {
            busy = ""
            shelf = shelf.filter { it.Id != book.Id }.toTypedArray()
            model.removing = 0
            if (shelf.isEmpty()) model.managing = false
        }, { fail("移除未完成，请刷新本地书架。") })
    }

    private fun disconnect() {
        message = ""
        if (session?.IsLocal == true) {
            session?.Dispose()
            session = previous
            previous = null
            shelf = previousShelf
            previousShelf = emptyArray<Book>()
            model.reset()
            model.choose(0)
            busy = ""
            if (model.overlay) model.sidebar = false
            if (session != null) return
        } else if (session?.IsSample == false) forget()
        close()
        username = ""
        fieldsReady = false
        embedded = false
        busy = ""
        model.choose(0)
        shelf = emptyArray<Book>()
        screen = "connect"
    }

    private fun revealLoginField() {
        val owner = Root ?: return
        owner.RequestAfterLayout {
            val focused = owner.FocusManager.FocusedElement
            val form = formScroll.Element
            if (screen == "connect" && focused != null && form != null && form.IsInclusiveAncestorOf(focused)) {
                val field = if (focused.Parent?.HasClass("field") == true) focused.Parent else focused
                val box = checkNotNull(field).BoundingRect
                val bounds = form.BoundingRect
                val shift = when {
                    box.Top < bounds.Top + 6 -> box.Top - bounds.Top - 12
                    box.Bottom > bounds.Bottom - 6 -> box.Bottom - bounds.Bottom + 12
                    else -> 0f
                }
                if (shift != 0f) formScroll.JumpTo(0.0, formScroll.OffsetY + shift)
            }
        }
    }

    private fun UiScope.connectForm() {
        val waiting = storageBusy || busy.isNotEmpty()
        val compact = viewport.compact
        // The touch header and first step need about 550 points with normal
        // spacing. Give space back to the form before reducing any hit areas.
        val short = compact && viewport.height < 560
        val sectionGap = if (short) 8 else 18
        val formPadding = when {
            short -> "padding:8px 20px 10px"
            compact -> "padding:20px 20px 28px"
            else -> "padding:18px 36px 48px"
        }
        HStack {
            VStack {
                HStack {
                    brand()
                    Spacer()
                    appearancePicker(appearance)
                }.fixed().css(if (compact) "padding:12px 16px 0" else "padding:22px 28px 0")
                ScrollView(formScroll) {
                    VStack {
                        if (!viewport.splitLogin && viewport.height >= 720) {
                            VStack {
                                Image(artwork).fillWidth().fillHeight().css("object-fit:cover")
                                    .opacity(if (appearance.dark) 0.67 else 1.0).configureElement { it.Role = Role.Presentation }
                            }.key("login-cover").fixed().fillWidth().height((viewport.height - 610).coerceIn(110, 166))
                                .css("max-width:400px;border-radius:14px;overflow:hidden;background-color:#101010;margin-bottom:22px")
                        }
                        VStack {
                            val cap = verification
                            if (cap != null) verify(cap)
                            else {
                                Text(if (webMode) "使用网页登录" else if (account) "登录 Legado Web" else "连接书架").classes("h1").configureElement { it.Role = Role.Heading }
                                Text(if (account) "同步书架、阅读进度，查看段评与章评。" else "使用开放接口同步书架与进度，查看书源评论。")
                                    .classes("note").css("margin-top:5px")
                                credentials(waiting, sectionGap)
                                HStack {
                                    val rememberText = if (account) "记住登录状态" else "记住 API Key"
                                    if (canRemember) Button(action = { remember = !remember }) {
                                        HStack(8) {
                                            VStack {
                                                if (remember) Icon("check").size(12)
                                            }.classes(if (remember) "check checked" else "check")
                                            Text(rememberText).fontSize(13)
                                        }
                                    }.classes("link").id("remember").disabled { waiting }
                                        .accessibilityLabel(rememberText).configureElement {
                                            it.Role = Role.CheckBox
                                            it.Attributes["aria-checked"] = if (remember) "true" else "false"
                                        }
                                    else Text("此设备无法保存登录状态。").classes("hint")
                                    Spacer()
                                    if (stored && !waiting) Button("忘记连接") {
                                        message = ""
                                        forget()
                                    }.classes("link").id("forget")
                                }.css("margin-top:10px")
                                if (remember && OperatingSystem.IsLinux() && !OperatingSystem.IsAndroid())
                                    Text("凭据保存在当前用户的本地文件中，未加密。").classes("hint").fixed()
                                if (message.isNotEmpty()) HStack(8) {
                                    Icon("circle-alert").size(15)
                                    Text(message).expanded().id("error")
                                }.classes("notice").padding(10).cornerRadius(7).css("margin-top:8px")
                                    .configureElement { it.Role = Role.Alert }
                                Button(action = { if (waiting) cancel() else connect(false) }) {
                                    HStack(8) {
                                        Text(if (waiting && !storageBusy) "$busy，点击取消" else actionLabel)
                                        Icon(if (storageBusy) "clock" else if (waiting) "x" else "arrow-right").size(15)
                                    }
                                }.classes("primary").id("connect").fillWidth().disabled { storageBusy }.css("margin-top:${sectionGap}px")
                                HStack(8) {
                                    Button(action = { localShelf() }) {
                                        HStack(7) { Icon("library").size(15); Text("本地书架") }
                                    }.classes("outline").expanded().id("local").disabled { waiting }
                                    Button(action = { connect(true) }) {
                                        HStack(7) { Icon("book-open").size(15); Text("试读书架") }
                                    }.classes("outline").expanded().id("sample").disabled { waiting }
                                }.fillWidth().fixed().css("margin-top:10px")
                                updates?.entry(this)
                            }
                        }.key("login-fields").fixed().fillWidth().css(if (compact) "max-width:400px" else "max-width:344px")
                    }.fixed().fillWidth().css("align-items:center;justify-content:center;min-height:100%")
                        .css(formPadding)
                }.expanded().css("min-height:0").id("login-scroll")
                    .configureElement { it.OnFocusIn = { revealLoginField() } }
            }.expanded().fillHeight().css("min-width:0")
            if (viewport.splitLogin) VStack {
                VStack {
                    Image(artwork).fillWidth().fillHeight().css("object-fit:cover")
                        .opacity(if (appearance.dark) 0.67 else 1.0).configureElement { it.Role = Role.Presentation }
                }.fillWidth().fillHeight().css("border-radius:13px;overflow:hidden;background-color:#101010")
            }.fillHeight().fixed().css("width:50%;padding:12px 12px 12px 0")
        }.screen(appearance, viewport)
    }

    private fun refresh() {
        if (busy.isNotEmpty()) return
        busy = "正在刷新书架"
        message = ""
        session?.Shelf({ shelf = it; busy = "" }, { fail(it) })
    }

    private fun open(book: Book) {
        if (busy.isNotEmpty()) return
        val connection = session ?: return
        message = ""
        busy = "正在打开《${book.Name}》"
        connection.Open(book.Id, { detail, page ->
            busy = ""
            // Keep the mounted instance for native requests, independent of focus.
            reader = Reading(appearance, viewport, connection, detail, page, readingSettings) { updated ->
                shelf = shelf.map { if (it.Id == updated.Id) updated else it }.toTypedArray()
                reader = null
                screen = "shelf"
            }
            screen = "reading"
        }, { fail(it) })
    }

    private fun menus() {
        val root = Root ?: return
        if (updateVisible) {
            root.installMenus(appearance, "AwALegado", {}, {})
            return
        }
        if (screen == "connect") {
            root.installMenus(appearance, "AwALegado", {}) {
                group("书架") {
                    item("本地书架", enabled = !storageBusy && busy.isEmpty()) { localShelf() }
                    item(actionLabel, enabled = !storageBusy && busy.isEmpty()) { connect(false) }
                    item("打开试读书架", enabled = !storageBusy && busy.isEmpty()) { connect(true) }
                }
            }
        } else if (screen == "website") {
            root.installMenus(appearance, "网页登录", {}) {
                group("网页登录") {
                    item("返回登录方式") { leaveWebsite() }
                    item("重新加载", "Meta+R", busy.isEmpty()) { siteView?.Reload() }
                    item("连接书架", enabled = busy.isEmpty()) { siteView?.let { importLogin(it) } }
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
                    if (session?.IsLocal == true) {
                        item("导入图书…", "Meta+O", busy.isEmpty()) { importBook() }
                        item("返回") { disconnect() }
                    } else {
                        item("本地书架") { localShelf() }
                        item(if (session?.IsSample == true) "连接服务器…" else "断开连接") { disconnect() }
                    }
                }
            }
        }
    }

    override fun body() = ui {
        effect(screen, appearance.dark, appearance.mode) {
            if (screen != "reading") appearance.systemBars(appearance.dark)
        }
        effect(screen, appearance.mode, screen == "shelf" && model.sidebar, model.listing, busy, account, webMode, fieldsReady, storageBusy, updateVisible) { menus() }
        // A software keyboard may reduce the viewport after focus has moved.
        effect(if (screen == "connect") viewport.width else 0, if (screen == "connect") viewport.height else 0) {
            if (screen == "connect") revealLoginField()
        }
        if (screen == "website") website(checkNotNull(siteView))
        else if (screen == "reading") node(checkNotNull(reader))
        else VStack {
            VStack {
                if (screen == "connect") connectForm()
                else library(appearance, model, checkNotNull(session), shelf, busy, message,
                    { refresh() }, { cancel() }, { disconnect() }, { open(it) }, { localShelf() }, { importBook() }, { removeLocal(it) })
            }.fillWidth().fillHeight().covered(updateVisible, keepVisible = true)
            if (updateVisible) updates?.panel(this, appearance, viewport)
        }.fillWidth().fillHeight().css("overflow:clip")
    }
}
