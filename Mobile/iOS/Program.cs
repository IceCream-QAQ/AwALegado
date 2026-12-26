using System;
using AwAUI.iOS;
using AwAUI.UI;
using AwAUI.WebView;
using AwAUI.WebView.iOS;
using UIKit;

namespace AwALegado.Mobile;

internal static class Program
{
    public static void Main(string[] args)
    {
        AppTheme.Use(AppTheme.None);
        WebViewRegistry.RegisterDefault(new IosWebViewBackend());
        IosAppBuilder.Create()
            .UseStyleSheet(awalegado.StyleKt.styles)
            .Run(args, context =>
            {
                var home = new awalegado.Home(false, new KeychainLoginStore());
                if (context.Platform is IosPlatform { CurrentWindow: { } window })
                    AttachBackGesture(window.View, home);
                return home;
            });
    }

    private static void AttachBackGesture(UIView surface, awalegado.Home home)
    {
        var target = new WeakReference<awalegado.Home>(home);
        var back = new UIScreenEdgePanGestureRecognizer(gesture =>
        {
            if (gesture.State != UIGestureRecognizerState.Ended || gesture.View is not { } view) return;
            double distance = gesture.TranslationInView(view).X;
            bool completed = distance >= Math.Min(96, view.Bounds.Width * 0.25)
                || (distance >= 24 && gesture.VelocityInView(view).X >= 600);
            if (completed && target.TryGetTarget(out var current)) current.navigateBack();
        }) { Edges = UIRectEdge.Left };
        surface.AddGestureRecognizer(back);
    }
}
