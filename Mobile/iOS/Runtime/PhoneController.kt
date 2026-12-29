package awalegado.mobile

import Foundation.NSRunLoop
import Foundation.RegisterAttribute
import Legado.Paging.ReadingOrientation
import System.OperatingSystem
import UIKit.*

// UIKit asks only the root controller for the supported orientation mask.
// Keep AwAUI's controller and its live view as the child so its status bar,
// safe area, gestures and layout callbacks continue to work.
@RegisterAttribute(Name = "AwALegadoPhoneController")
class PhoneController : UIViewController() {
    private var content: UIViewController? = null
    private var portrait = false
    private var generation = 0
    private val orientation = ReadingOrientation { locked ->
        portrait = locked
        val request = ++generation
        NSRunLoop.Main.BeginInvokeOnMainThread {
            if (request == generation) refreshOrientation()
        }
    }

    fun install(window: UIWindow): ReadingOrientation? {
        val child = window.RootViewController ?: return null
        content = child
        window.RootViewController = this
        AddChildViewController(child)
        val container = checkNotNull(View)
        val surface = checkNotNull(child.View)
        surface.Frame = container.Bounds
        surface.AutoresizingMask = UIViewAutoresizing.FlexibleDimensions
        container.AddSubview(surface)
        child.DidMoveToParentViewController(this)
        measure(window)
        return orientation
    }

    override fun ChildViewControllerForStatusBarStyle(): UIViewController? = content

    override fun GetSupportedInterfaceOrientations(): UIInterfaceOrientationMask =
        if (portrait) UIInterfaceOrientationMask.Portrait
        else content?.GetSupportedInterfaceOrientations() ?: UIInterfaceOrientationMask.AllButUpsideDown

    override fun ViewDidLayoutSubviews() {
        super.ViewDidLayoutSubviews()
        ViewIfLoaded?.Window?.let { measure(it) }
    }

    private fun measure(window: UIWindow) {
        val bounds = window.WindowScene?.Screen?.Bounds ?: window.Bounds
        orientation.UpdateScreen(bounds.Width.Value, bounds.Height.Value, true)
    }

    private fun refreshOrientation() {
        val scene = ViewIfLoaded?.Window?.WindowScene ?: return
        if (OperatingSystem.IsIOSVersionAtLeast(16)) {
            SetNeedsUpdateOfSupportedInterfaceOrientations()
            if (portrait) {
                val geometry = UIWindowSceneGeometryPreferencesIOS(UIInterfaceOrientationMask.Portrait)
                scene.RequestGeometryUpdate(geometry) { _ -> /* UIKit can decline a geometry request. */ }
            }
        } else {
            UIViewController.AttemptRotationToDeviceOrientation()
        }
    }
}
