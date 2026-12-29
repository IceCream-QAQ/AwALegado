package awalegado.mobile

import AwAUI.iOS.*
import AwAUI.Media.MediaRegistry
import AwAUI.Media.iOS.IosMediaBackend
import AwAUI.Platform.JsonFilePreferencesStore
import AwAUI.UI.AppTheme
import AwAUI.WebView.WebViewRegistry
import AwAUI.WebView.iOS.IosWebViewBackend
import Foundation.*
import System.IO.Path
import System.WeakReference
import UIKit.*
import awalegado.Home
import awalegado.styles
import kotlin.math.min

class IosHost {
    fun run(args: Array<String>) {
        MediaRegistry.RegisterDefault(IosMediaBackend())
        AppTheme.Use(AppTheme.None)
        WebViewRegistry.RegisterDefault(IosWebViewBackend())
        IosAppBuilder.Create().UseStyleSheet(styles).Run(args) { context ->
            val home = Home(false, KeychainLoginStore())
            val settings = home.readingOptions()
            settings.Buttons = IosVolumeButtons()
            val dir = NSFileManager.DefaultManager.GetUrls(NSSearchPathDirectory.ApplicationSupportDirectory,
                NSSearchPathDomain.User).firstOrNull()?.Path
            if (dir != null) {
                settings.Store = JsonFilePreferencesStore(Path.Combine(dir, "reader.json"))
                home.LibraryStorage = Legado.NativeStorage(Path.Combine(dir, "AwALegado"))
            }
            val window = (context.Platform as? IosPlatform)?.CurrentWindow
            if (window != null) {
                if (UIDevice.CurrentDevice.UserInterfaceIdiom == UIUserInterfaceIdiom.Phone &&
                    !NSProcessInfo.ProcessInfo.IsiOSApplicationOnMac) {
                    settings.Orientation = PhoneController().install(window.NativeWindow)
                }
                attachBackGesture(window.View, home)
            }
            home
        }
    }

    private fun attachBackGesture(surface: UIView, home: Home) {
        val target = WeakReference(home)
        val back = UIScreenEdgePanGestureRecognizer { gesture ->
            val view: UIView? = gesture.View
            if (gesture.State == UIGestureRecognizerState.Ended && view != null) {
                val distance = gesture.TranslationInView(view).X.Value
                val completed = distance >= min(96.0, view.Bounds.Width.Value * .25) ||
                    distance >= 24 && gesture.VelocityInView(view).X.Value >= 600
                if (completed) (target.Target as? Home)?.edgeBack()
            }
        }
        back.Edges = UIRectEdge.Left
        surface.AddGestureRecognizer(back)
    }
}
