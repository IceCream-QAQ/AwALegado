package awalegado

import AwAUI.Platform.KeyModifiers
import AwAUI.Platform.PhysicalKey
import AwAUI.Platform.PointerButtons
import AwAUI.Platform.FilePickerOptions
import AwAUI.Platform.FilePickerFileType
import AwAUI.UI.KeyEvent
import AwAUI.UI.Role
import System.OperatingSystem
import System.Exception
import Legado.*
import Legado.Paging.ReadingSettings
import Legado.Paging.ReviewSheet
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
    private var vaultError by state(false)
    private var confirmRemoval by state(false)
    private var libraryName by state("")
    private var canRemember by state(true)
    private var storageBusy by state(false)
    private var saving by state(false)
    private var busy by state("")
    private var message by state("")
    private var reader: Reading? = null
    private val readingSettings = ReadingSettings()
    fun readingOptions(): ReadingSettings = readingSettings
    private var screen by state("shelf")
    private var candidate: Session? = null
    private var foreground: Session? = null
    private var editing: LibraryProvider? = null
    private var remoteNumber = 0
    private var notesRequest = 0
    var LibraryStorage: ReaderStorage? = null
    private val viewport = Viewport()
    private val model = ShelfModel(viewport)
    private val updates get() = model.updates
    private val updateVisible get() = updates?.visible == true && (screen == "settings" || screen == "shelf") &&
        !storageBusy && busy.isEmpty() && verification == null

    private val appearance = Appearance()
    private val keyField = ref()
    private val formScroll = scrollController()
    private val librarySheet = ReviewSheet(0) { dismissSheet() }
    private var presentingSheet = false
    private var storage: LoginStore? = null

    fun enableUpdates(destination: UpdateDestination? = null, client: ReleaseClient? = null) {
        val target = UpdateTarget.Current() ?: return
        model.updates = UpdateDialog(client ?: ReleaseClient(target)).also { it.destination = destination }
    }

    private var releaseListeners: () -> Unit = {}
    override fun onDisappear() {
        librarySheet.Dispose()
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
                for (source in model.providers) if (source.error.isEmpty()) source.session?.Notes?.Resume(source.books)
        }
        val images = root.Images.Loaded.subscribe { source, error ->
            if (source is ReaderImage) {
                source.failed = error != null
                source.ready = error == null
            }
        }
        val layout = root.LayoutCompleted.subscribe {
            if (viewport.width < 600 && !saving) {
                // Rotating or resizing an already open dialog must not slide
                // the focused field out from under the on-screen keyboard.
                librarySheet.Layout(presentingSheet)
                if (librarySheet.Panel.Current != null) presentingSheet = false
            } else librarySheet.Dispose()
            for (source in model.providers) {
                val connection = source.session
                if (connection != null && screen != "reading" && screen != "website")
                    source.covers.layout(connection, model.bookList.Current)
                else source.covers.clear()
            }
        }
        releaseListeners = {
            stopMeasuring(); keys.close(); pointer.close(); lifecycle.close()
            images.close(); layout.close()
        }
        val vault = deviceStore ?: PlatformLoginStore(root.Platform.SecureStorage)
        storage = vault
        canRemember = vault.IsSupported
        val dispatcher = checkNotNull(root.Host?.Dispatcher)
        try {
            attach(model.local, Session.Local(libraryStorage()) { dispatcher.Post(it) })
            reload(model.local)
        } catch (_: Exception) { model.local.error = "无法打开本地书架，请检查存储空间。" }
        if (canRemember && (!isolated || deviceStore != null)) loadConnections()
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
        if (saving) return true
        when (screen) {
            "reading" -> reader?.navigateBack()
            "website" -> {
                if (busy.isNotEmpty() || siteView?.TryGoBack() != true) leaveWebsite()
            }
            "shelf" -> when {
                model.overlay && model.sidebar -> model.sidebar = false
                busy.isNotEmpty() || message.isNotEmpty() -> cancel()
                model.navigateBack() -> return true
                model.category != 0 -> select(model.selected)
                model.selected != null -> select(null)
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
                else -> dismissSheet()
            }
            else -> dismissSheet()
        }
        return true
    }

    private fun loadConnections() {
        val vault = storage ?: return
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        storageBusy = true
        vault.Load({ dispatcher.Post(it) }, { saved, ok ->
            if (IsMounted && storage === vault) {
                storageBusy = false
                vaultError = !ok
                if (!ok) message = "无法读取保存的连接。可在设置中重试，本地图书仍可阅读。"
                else for (value in saved) {
                    val source = LibraryProvider("remote-${++remoteNumber}", value.Address, value)
                    model.providers = model.providers + source
                    restore(source)
                }
            }
        })
    }

    private fun store(items: List<SavedConnection>, done: (Boolean) -> Unit) {
        val vault = checkNotNull(storage)
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        storageBusy = true
        saving = true
        vault.Save(items, { dispatcher.Post(it) }, { ok ->
            if (IsMounted && storage === vault) {
                storageBusy = false
                saving = false
                done(ok)
            }
        })
    }

    private fun attach(source: LibraryProvider, connection: Session) {
        connection.Attach(libraryStorage())
        source.attach(connection, readingSettings.Store)
    }

    // A restored provider has its own request and error state. It never
    // changes the user's current selection or blocks local file operations.
    private fun restore(source: LibraryProvider) {
        val saved = source.saved ?: return
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        source.loading = true
        source.error = ""
        fun failed(reason: String) {
            source.restoring?.Dispose()
            source.restoring = null
            source.loading = false
            source.error = reason
        }
        fun restored(connection: Session) {
            source.restoring?.Dispose()
            source.restoring = null
            if (!IsMounted || source !in model.providers) { connection.Dispose(); return }
            try {
                attach(source, connection)
                reload(source)
            } catch (ex: Exception) {
                connection.Dispose()
                failed(Session.Explain(ex))
            }
        }
        try {
            if (!saved.IsAccount) restored(Session(saved.Address, saved.Credential, false) { dispatcher.Post(it) })
            else {
                val attempt = SignIn(saved.Address) { dispatcher.Post(it) }
                source.restoring = attempt
                attempt.Restore(saved.Credential, { connection, _ -> restored(connection) }, { failed(it) })
            }
        } catch (ex: Exception) { failed(Session.Explain(ex)) }
    }

    private fun endLogin() {
        login?.Dispose()
        login = null
        verification = null
    }

    fun close() {
        notesRequest++
        reader?.stopVoice()
        endLogin()
        candidate?.Dispose()
        candidate = null
        foreground = null
        for (source in model.providers) source.close()
        model.providers = emptyList()
        model.notes = emptyList()
        editing = null
    }

    internal fun cancel() {
        message = ""
        endLogin()
        candidate?.Dispose()
        candidate = null
        foreground?.Cancel()
        foreground = null
        busy = ""
    }

    private fun fail(reason: String) {
        cancel()
        message = reason
    }

    private fun finishLogin(connection: Session, credential: String, books: Array<Book>) {
        val duplicate = model.providers.firstOrNull { it.remote && it.session?.Scope == connection.Scope }
        val original = editing ?: duplicate
        if (duplicate != null && duplicate !== original) {
            fail("此书架已连接，请选择对应的书架。")
            return
        }
        val saved = if (remember && canRemember && !vaultError) SavedConnection.Create(address, credential)
            else if (editing == null) duplicate?.saved else null
        val source = LibraryProvider(original?.key ?: "remote-${++remoteNumber}", address.trim(), saved)
        source.books = books
        fun install(ok: Boolean) {
            if (!ok && original?.saved != null) {
                fail("未能更新已保存的连接，原有书架已保留。")
                return
            }
            if (!ok) source.saved = null
            candidate = null
            attach(source, connection)
            original?.close()
            model.providers = if (original == null) model.providers + source
                else model.providers.map { if (it === original) source else it }
            connection.Notes?.Shelf(books)
            dismissSheet()
            select(source)
            if (!ok) message = "登录未保存，重启后需重新登录。"
        }
        if (saved == null && original?.saved == null) install(true)
        else {
            val records = model.providers.filter { it !== original }.mapNotNull { it.saved }.toMutableList()
            if (saved != null) records.add(saved)
            store(records) { install(it) }
        }
    }

    private fun enter(connection: Session, credential: String) {
        candidate = connection
        busy = "正在同步书架"
        connection.Shelf({ books ->
            if (candidate === connection && IsMounted) {
                try { finishLogin(connection, credential, books) }
                catch (ex: Exception) { fail(Session.Explain(ex)) }
            }
        }, { if (candidate === connection) fail(it) })
    }

    private fun signedIn(connection: Session, ticket: String) {
        endLogin()
        password = ""
        enter(connection, "jwt:$ticket")
    }

    private fun submit(attempt: SignIn, proof: String) {
        if (login !== attempt) return
        verification = null
        busy = "正在登录"
        attempt.Submit(username, password, proof, { client, ticket -> signedIn(client, ticket) }, { fail(it) })
    }

    private fun connect() {
        if (storageBusy || busy.isNotEmpty()) return
        if (webMode) { openWebsite(); return }
        message = ""
        endLogin()
        exposed = false
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        try {
            if (!account) {
                val key = apiKey.trim()
                enter(Session(address, key, false) { dispatcher.Post(it) }, key)
                return
            }
            val attempt = SignIn(address) { dispatcher.Post(it) }
            login = attempt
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
                .onSubmit { if (webMode || account && !fieldsReady) connect() else if (account) userField.Current?.Focus() else keyField.Current?.Focus() }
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
                .disabled { waiting }.onSubmit { connect() }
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

    private fun reload(source: LibraryProvider) {
        val connection = source.session ?: return
        source.loading = true
        source.error = ""
        connection.Shelf({ books ->
            if (IsMounted && source.session === connection) {
                source.books = books
                source.loading = false
                if (model.category == 4) loadNotes()
            }
        }, { reason ->
            if (source.session === connection) {
                source.loading = false
                source.error = reason
            }
        })
    }

    internal fun retry(source: LibraryProvider) {
        if (source.loading || busy.isNotEmpty()) return
        if (source.session == null && source.local) {
            val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
            try { attach(source, Session.Local(libraryStorage()) { dispatcher.Post(it) }) }
            catch (_: Exception) { source.error = "无法打开本地书架，请检查存储空间。"; return }
        }
        if (source.session != null) reload(source) else restore(source)
    }

    internal fun select(source: LibraryProvider?, group: Int = 0) {
        if (busy.isNotEmpty()) return
        message = ""
        notesRequest++
        model.notes = emptyList()
        model.selected = source
        model.choose(group)
        if (group == 4) loadNotes()
    }

    private fun loadNotes() {
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        val serial = ++notesRequest
        val requests = model.sources().mapNotNull { source ->
            source.session?.Notes?.Local?.let { ShelfNotebooks(source, source.books, it) }
        }
        model.readingNotes = true
        backgroundTask {
            val results = mutableListOf<ShelfEntry>()
            var failed = false
            for (request in requests) {
                for (book in request.books) {
                    if (serial != notesRequest) return@backgroundTask
                    try {
                        for (item in request.store.Read(book.Id).Items) {
                            if (!item.Deleted) results.add(ShelfEntry(request.source, book, item))
                        }
                    } catch (_: Exception) { failed = true }
                }
            }
            dispatcher.Post {
                if (IsMounted && serial == notesRequest && model.category == 4) {
                    model.notes = results.toList()
                    model.readingNotes = false
                    if (failed) message = "部分笔记未能读取，请稍后刷新。"
                }
            }
        }
    }

    internal fun showPanel(name: String, source: LibraryProvider? = null) {
        if (busy.isNotEmpty() || updateVisible) return
        presentingSheet = screen == "shelf" && viewport.width < 600
        if (model.overlay) model.sidebar = false
        Root?.FocusManager?.ClearFocus()
        message = ""
        editing = source
        confirmRemoval = false
        libraryName = source?.alias.orEmpty()
        if (name == "connect") {
            address = source?.address.orEmpty()
            username = ""
            apiKey = ""
            password = ""
            val saved = source?.saved
            account = if (saved == null) source?.session?.IsAccount != false else saved.IsAccount
            webMode = false
            remember = saved != null
            fieldsReady = false
            embedded = false
            help = false
            exposed = false
        }
        screen = name
        formScroll.JumpTo(0.0, 0.0)
    }

    private fun dismissSheet() {
        if (saving) return
        cancel()
        editing = null
        confirmRemoval = false
        address = ""
        username = ""
        apiKey = ""
        password = ""
        remember = false
        fieldsReady = false
        help = false
        exposed = false
        screen = "shelf"
        Root?.FocusManager?.ClearFocus()
    }

    private fun sample() {
        if (storageBusy || busy.isNotEmpty()) return
        val dispatcher = checkNotNull(Root?.Host?.Dispatcher)
        val existing = model.providers.firstOrNull { it.sample }
        val source = existing ?: LibraryProvider("sample")
        if (existing == null) {
            attach(source, Session("", "", true) { dispatcher.Post(it) })
            model.providers = model.providers + source
            reload(source)
        }
        dismissSheet()
        select(source)
    }

    private fun disconnect(source: LibraryProvider) {
        if (storageBusy || !source.remote) return
        fun remove() {
            source.close()
            model.providers = model.providers.filter { it !== source }
            dismissSheet()
            select(model.local)
        }
        if (source.saved == null) remove()
        else store(model.providers.filter { it !== source }.mapNotNull { it.saved }) { ok ->
            if (ok) remove() else message = "无法移除已保存的连接，请重试。"
        }
    }

    internal fun importBook() {
        if (busy.isNotEmpty() || model.local.loading) return
        if (screen == "add") dismissSheet()
        val local = model.local.session ?: return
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
        foreground = local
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
                foreground = null
                if (added != null) {
                    val shelf = model.local.books
                    select(if (model.selected == null) null else model.local)
                    val duplicate = shelf.any { it.Id == added.Id }
                    if (duplicate) message = "《${added.Name}》已在本地书架。"
                    else model.local.books = (listOf(added) + shelf.toList()).toTypedArray()
                }
            }, { fail(it) })
        } catch (_: Exception) { fail("无法打开系统文件选择器。") }
    }

    internal fun removeLocal(book: Book) {
        if (busy.isNotEmpty() || model.local.loading || model.selected !== model.local) return
        val local = model.local.session ?: return
        foreground = local
        busy = "正在移除图书"
        local.RemoveLocal(book.Id, {
            busy = ""
            foreground = null
            model.local.books = model.local.books.filter { it.Id != book.Id }.toTypedArray()
            model.local.rememberEnd(book, false)
            model.removing = 0
            if (model.local.books.isEmpty()) model.managing = false
        }, { fail("移除未完成，请刷新本地书架。") })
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
        val cap = verification
        if (cap != null) { verify(cap); return }
        credentials(waiting, 4)
        HStack {
            val text = if (account) "记住登录状态" else "记住 API Key"
            if (canRemember && !vaultError) Button(action = { remember = !remember }) {
                HStack(8) {
                    VStack { if (remember) Icon("check").size(12) }
                        .classes(if (remember) "check checked" else "check")
                    Text(text).fontSize(13)
                }
            }.classes("link").id("remember").disabled { waiting }
                .accessibilityLabel(text).configureElement {
                    it.Role = Role.CheckBox
                    it.Attributes["aria-checked"] = if (remember) "true" else "false"
                }
            else Text("此设备暂时无法保存登录状态。").classes("hint")
            Spacer()
        }.fixed().css("margin-top:10px")
        if (remember && OperatingSystem.IsLinux() && !OperatingSystem.IsAndroid())
            Text("凭据保存在当前用户的本地文件中，未加密。").classes("hint").fixed()
        if (message.isNotEmpty()) HStack(8) {
            Icon("circle-alert").size(15)
            Text(message).expanded().id("error")
        }.classes("notice").padding(10).cornerRadius(7).css("margin-top:8px").fixed()
            .configureElement { it.Role = Role.Alert }
        Button(action = { if (waiting) cancel() else connect() }) {
            HStack(8) {
                Text(if (waiting && !storageBusy) "$busy，点击取消" else actionLabel)
                Icon(if (storageBusy) "clock" else if (waiting) "x" else "arrow-right").size(15)
            }
        }.classes("primary").id("connect").fillWidth().disabled { storageBusy }.css("margin-top:12px")
    }

    private fun UiScope.option(id: String, icon: String, name: String, detail: String, action: () -> Unit) {
        Button(action = action) {
            HStack(12) {
                VStack { Icon(icon).size(19) }.size(38).classes("plate")
                VStack(3) {
                    Text(name).bold().single()
                    Text(detail).classes("hint").single()
                }.expanded().css("min-width:0")
                Icon("chevron-right").classes("muted").size(16)
            }.fillWidth()
        }.classes("libraryOption").fillWidth().id(id).accessibilityLabel(name).disabled { storageBusy }
    }

    private fun UiScope.preferences() {
        HStack {
            Text("外观").classes("label")
            Spacer()
            appearancePicker(appearance)
        }.fixed().fillWidth().padding(vertical=8)
        option("sample", "book-open", "体验示例", "试读内置图书，不加入个人书架") { sample() }
        if (vaultError) {
            Text("保存的连接暂时不可用，重试前仍可使用本地书架。").classes("note").fixed()
            Button("重新读取连接") { message = ""; loadConnections() }.classes("outline").fillWidth().id("retry-vault")
                .disabled { storageBusy }
            Button(if (confirmRemoval) "确认清除所有已保存的连接" else "清除无法读取的连接") {
                if (!confirmRemoval) confirmRemoval = true
                else store(emptyList()) { ok ->
                    if (ok) { vaultError = false; message = "" } else message = "无法清除连接，请稍后重试。"
                    confirmRemoval = false
                }
            }.classes("link").id("forget").disabled { storageBusy }
        }
        updates?.entry(this)
    }

    private fun UiScope.manage(source: LibraryProvider) {
        Text(source.session?.Label ?: source.title).classes("heading").single()
        Text(source.address).classes("note").fixed()
        Text(if (source.saved == null) "仅在本次打开应用期间连接" else "下次启动时自动连接")
            .classes("hint").fixed().css("margin-top:6px;margin-bottom:10px")
        if (confirmRemoval) {
            Text("断开后将移除这份连接信息。本地笔记和服务器上的图书会保留。").classes("note").fixed()
        } else {
            if (source.session != null) {
                Text("书架名称").classes("label").css("margin:6px 0")
                HStack(8) {
                    HStack {
                        TextField("留空使用默认名称", libraryName) { libraryName = it; message = "" }
                            .id("library-name").expanded().accessibilityLabel("书架名称")
                    }.classes("field").expanded().css("min-width:0")
                    Button("保存") {
                        if (libraryName.trim().length > 40) message = "书架名称最长 40 个字符。"
                        else if (source.rename(libraryName)) dismissSheet()
                        else message = "无法保存书架名称。"
                    }.classes("outline").id("rename-library")
                }.fixed().fillWidth().css("margin-bottom:8px")
            }
            option("reauth", "refresh-cw", "重新登录", "更新这个书架的连接信息") { showPanel("connect", source) }
        }
        Button(if (confirmRemoval) "确认断开" else "断开连接") {
            if (confirmRemoval) disconnect(source) else confirmRemoval = true
        }.classes("outline").id("leave").fillWidth().css("margin-top:10px").disabled { storageBusy }
    }

    private fun UiScope.sheet() {
        val mobile = viewport.width < 600
        val tight = viewport.height < 460
        val head = when (screen) {
            "add" -> "添加书架"
            "settings" -> "设置"
            "manage" -> "管理书架"
            else -> if (editing == null) "连接 Legado Web" else "重新登录"
        }
        val height = when (screen) {
            "connect" -> when {
                verification != null -> 540
                webMode -> 365
                account && fieldsReady -> 500
                account -> 330
                else -> if (help) 430 else 370
            } + (if (viewport.compact) 78 else 0) + (if (message.isNotEmpty()) 64 else 0)
            "settings" -> (if (vaultError) 435 else if (updates == null) 217 else 268)
            "manage" -> if (!confirmRemoval && editing?.session != null) 407 else 315
            else -> 227
        }
        val inset = if (mobile) 18 else 24
        val bottom = if (mobile) viewport.bottomInset else 0
        VStack {
            Button("") { if (mobile && !saving) librarySheet.Dismiss() else dismissSheet() }
                .id("dismiss-library-sheet").ref(librarySheet.Scrim).accessibilityLabel("关闭")
                .css("position:absolute;left:0;top:0;width:100%;height:100%;background-color:#00000050;border-radius:0")
            VStack {
                VStack {
                    if (mobile && !tight) VStack {}.width(36).height(4).classes("rule").fixed()
                        .css("border-radius:2px;align-self:center;margin-top:9px")
                    HStack {
                        Text(head).classes("heading").single().expanded().id("sheet-title")
                        symbol("x", "关闭") { dismissSheet() }.id("close-library-sheet").disabled { saving }
                    }.fillWidth().fixed().height(if (tight) 48 else 60).padding(horizontal=inset)
                }.fixed().fillWidth().ref(librarySheet.DragHandle).id("sheet-header")
                ScrollView(formScroll) {
                    VStack {
                        when (screen) {
                            "connect" -> connectForm()
                            "settings" -> preferences()
                            "manage" -> manage(checkNotNull(editing))
                            else -> {
                                option("provider-legado", "server", "Legado Web", "通过账号、网页或 API Key 连接") { showPanel("connect") }
                                option("provider-local", "file-plus", "导入本地图书", "TXT、EPUB、Markdown") { importBook() }
                            }
                        }
                        if (screen != "connect" && message.isNotEmpty()) Text(message).classes("note").fixed()
                    }.fixed().fillWidth().css("padding:0 ${inset}px 18px")
                }.key(screen).expanded().fillWidth().id("login-scroll").css("min-height:0;overscroll-behavior:contain")
                    .configureElement { it.OnFocusIn = { revealLoginField() } }
            }.fixed().classes("settingsPanel").id("library-sheet").ref(librarySheet.Panel)
                .width(if (mobile) viewport.width else 448)
                .height((viewport.height - 12).coerceIn(1, height) + bottom)
                .css(if (mobile) "border-radius:20px 20px 0 0;overflow:clip;padding-bottom:${bottom}px" else "overflow:clip")
                .configureElement { it.Role = Role.Dialog; it.AriaLabel = head; it.Attributes["aria-modal"] = "true" }
        }.screen(appearance, viewport).key("library-sheet-layer")
            .css("position:fixed;left:0;top:0;align-items:center;z-index:12;overflow:clip;background-color:transparent")
            .css(if (mobile) "padding-bottom:0;justify-content:flex-end" else "justify-content:center")
    }

    internal fun refresh() {
        if (busy.isNotEmpty()) return
        message = ""
        for (source in model.sources()) retry(source)
        if (model.category == 4) loadNotes()
    }

    internal fun open(entry: ShelfEntry) {
        val provider = entry.provider
        if (busy.isNotEmpty() || provider !in model.providers) return
        val connection = provider.session ?: return
        val book = entry.book
        if (model.overlay) model.sidebar = false
        Root?.FocusManager?.ClearFocus()
        message = ""
        busy = "正在打开《${book.Name}》"
        foreground = connection
        connection.Open(book.Id, { detail, page ->
            foreground = null
            busy = ""
            reader = Reading(appearance, viewport, connection, detail, page, readingSettings, entry.mark) { updated ->
                if (reader?.atEnd == true) provider.rememberEnd(updated, true)
                provider.books = provider.books.map { if (it.Id == updated.Id) updated else it }.toTypedArray()
                reader = null
                screen = "shelf"
                if (model.category == 4) loadNotes()
            }
            screen = "reading"
        }, { reason ->
            foreground = null
            busy = ""
            if (reason == AccountLibrary.Expired || reason == WebLibrary.KeyRejected) {
                select(provider)
                provider.error = reason
            }
            else message = reason
        }, entry.mark?.Value?.ChapterIndex)
    }

    private fun menus() {
        val root = Root ?: return
        if (updateVisible) {
            root.installMenus(appearance, appDisplayName(), {}, {})
            return
        }
        if (screen == "connect") {
            root.installMenus(appearance, appDisplayName(), {}) {
                group("书架") {
                    item(actionLabel, enabled = !storageBusy && busy.isEmpty()) { connect() }
                    item("取消", enabled = !storageBusy) { dismissSheet() }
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
            root.installMenus(appearance, appDisplayName(), {
                item(if (model.sidebar) "隐藏侧栏" else "显示侧栏", "Meta+Control+S") { model.sidebar = !model.sidebar }
                item("网格视图", "Meta+1") { model.listing = false }.IsChecked = !model.listing
                item("列表视图", "Meta+2") { model.listing = true }.IsChecked = model.listing
            }) {
                group("书架") {
                    item("搜索图书", "Meta+F") { model.focus() }
                    item("刷新书架", "Meta+R", busy.isEmpty()) { refresh() }
                    item("导入图书…", "Meta+O", busy.isEmpty()) { importBook() }
                    item("添加书架…", enabled = busy.isEmpty()) { showPanel("add") }
                    item("全部图书") { select(null) }
                    item("本地书架") { select(model.local) }
                    item("书签与笔记") { select(null, 4) }
                    item("设置…") { showPanel("settings") }
                }
            }
        } else if (screen != "reading") root.installMenus(appearance, appDisplayName(), {}, {})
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
                library(appearance, model, this@Home, busy, if (screen == "shelf") message else "")
            }.fillWidth().fillHeight().covered(updateVisible || screen != "shelf", keepVisible = true)
            if (screen != "shelf" && !updateVisible) sheet()
            if (updateVisible) updates?.panel(this, appearance, viewport)
        }.fillWidth().fillHeight().css("overflow:clip")
    }
}
