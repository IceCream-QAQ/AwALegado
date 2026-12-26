using AwAUI.iOS;
using AwAUI.UI;
using AwAUI.WebView;
using AwAUI.WebView.iOS;

namespace AwALegado.Mobile;

internal static class Program
{
    public static void Main(string[] args)
    {
        AppTheme.Use(AppTheme.None);
        WebViewRegistry.RegisterDefault(new IosWebViewBackend());
        IosAppBuilder.Create()
            .UseStyleSheet(awalegado.StyleKt.styles)
            .Run(args, _ => new awalegado.Home(false));
    }
}
