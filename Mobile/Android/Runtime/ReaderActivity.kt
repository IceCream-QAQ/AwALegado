package awalegado.mobile

import Android.Views.KeyEvent
import Android.Views.KeyEventActions
import Android.Views.Keycode
import Android.Views.Surface
import AwAUI.Android.*
import AwAUI.AppHostContext
import AwAUI.Media.MediaRegistry
import AwAUI.Media.Android.AndroidMediaBackend
import AwAUI.Platform.*
import AwAUI.UI.*
import AwAUI.WebView.WebViewRegistry
import AwAUI.WebView.Android.AndroidWebViewBackend
import Legado.Paging.IVolumeButtons
import System.Func2
import System.IO.Path
import awalegado.Home
import awalegado.styles

abstract class ReaderActivity : AwAUIActivity(), IVolumeButtons {
    private var turn: Func2<Boolean, Boolean>? = null
    private var up = false
    private var down = false
    private var home: Home? = null
    private var stopBack: (() -> Unit)? = null
    private var renderingSurface: Surface? = null

    override fun Configure(builder: AndroidAppBuilder) {
        MediaRegistry.RegisterDefault(AndroidMediaBackend(ApplicationContext ?: this))
        AppTheme.Use(AppTheme.None)
        WebViewRegistry.RegisterDefault(AndroidWebViewBackend())
        builder.UseStyleSheet(styles)
        builder.ConfigureHost { host ->
            // Gboard sometimes emits digits as key events instead of CommitText.
            val input = host.Root.Input
            input.PreviewKeyDown.subscribe { e ->
                val field = input.ActiveTextInputElement as? InputElement
                if (!e.DefaultPrevented && !e.IsComposing && e.Modifiers == KeyModifiers.None &&
                    e.Key.length == 1 && e.Key[0] in '0'..'9' &&
                    field != null && field.IsPassword && !field.IsComposing && !field.ReadOnly) {
                    e.PreventDefault()
                    e.StopPropagation()
                    input.DispatchTextInput(e.Key)
                }
            }
        }
    }

    override fun CreateMainView(context: AppHostContext): Node {
        // Keep the peer alive while AwAUI borrows the surface's JNI handle.
        renderingSurface = (context.Platform as? AndroidPlatform)?.CurrentWindow?.View?.Holder?.Surface
        val app = Home(false, AndroidLoginStore(ApplicationContext ?: this))
        home = app
        val settings = app.readingOptions()
        settings.Buttons = this
        FilesDir?.AbsolutePath?.let {
            settings.Store = JsonFilePreferencesStore(Path.Combine(it, "reader.json"))
            app.LibraryStorage = AndroidLibraryStorage(it)
        }
        val back = context.Platform.GetService<IBackButtonService>()
        if (back != null) {
            val link = back.BackRequested.subscribe {
                if (!IsFinishing && home?.navigateBack() == false && !MoveTaskToBack(true))
                    Finish()
            }
            stopBack = { link.close() }
        }
        return app
    }

    override fun Listen(page: Func2<Boolean, Boolean>?) { turn = page }

    override fun DispatchKeyEvent(e: KeyEvent?): Boolean =
        consumeVolume(e) || super.DispatchKeyEvent(e)

    private fun consumeVolume(e: KeyEvent?): Boolean {
        if (e == null || (e.KeyCode != Keycode.VolumeUp && e.KeyCode != Keycode.VolumeDown)) return false
        val next = e.KeyCode == Keycode.VolumeDown
        if (e.Action == KeyEventActions.Down && e.RepeatCount == 0) {
            val consumed = HasWindowFocus && turn?.invoke(next) == true
            if (next) down = consumed else up = consumed
        }
        // Consume the release even if the reader closed during the press.
        val handled = if (next) down else up
        if (handled && e.Action == KeyEventActions.Up) {
            if (next) down = false else up = false
        }
        return handled
    }

    override fun OnDestroy() {
        turn = null
        stopBack?.invoke()
        stopBack = null
        home = null
        try { super.OnDestroy() }
        finally {
            System.GC.KeepAlive(renderingSurface)
            renderingSurface = null
        }
    }
}
