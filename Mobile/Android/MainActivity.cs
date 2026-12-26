using Android.App;
using Android.Content.PM;
using Android.Views;
using AwAUI;
using AwAUI.Android;
using AwAUI.UI;
using AwAUI.WebView;
using AwAUI.WebView.Android;

namespace AwALegado.Mobile;

[Activity(MainLauncher = true, Exported = true, WindowSoftInputMode = SoftInput.AdjustResize,
    ConfigurationChanges = ConfigChanges.Orientation | ConfigChanges.ScreenSize |
        ConfigChanges.KeyboardHidden | ConfigChanges.SmallestScreenSize |
        ConfigChanges.ScreenLayout | ConfigChanges.UiMode | ConfigChanges.FontScale)]
public sealed class MainActivity : AwAUIActivity
{
    protected override void Configure(AndroidAppBuilder builder)
    {
        AppTheme.Use(AppTheme.None);
        WebViewRegistry.RegisterDefault(new AndroidWebViewBackend());
        builder.UseStyleSheet(awalegado.StyleKt.styles);
    }

    protected override Node CreateMainView(AppHostContext context) => new awalegado.Home(false);
}
