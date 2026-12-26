using Android.App;
using Android.Content.PM;
using Android.Views;
using AwAUI;
using AwAUI.Android;
using AwAUI.Platform;
using AwAUI.UI;
using AwAUI.WebView;
using AwAUI.WebView.Android;

namespace AwALegado.Mobile;

// A launcher intent after MoveTaskToBack must resume the existing AwAUI
// application instead of trying to attach a second one in the same process.
[Activity(MainLauncher = true, Exported = true, LaunchMode = LaunchMode.SingleTask,
    WindowSoftInputMode = SoftInput.AdjustResize,
    ConfigurationChanges = ConfigChanges.Orientation | ConfigChanges.ScreenSize |
        ConfigChanges.KeyboardHidden | ConfigChanges.SmallestScreenSize |
        ConfigChanges.ScreenLayout | ConfigChanges.UiMode | ConfigChanges.FontScale)]
public sealed class MainActivity : AwAUIActivity
{
    private IBackButtonService? back;
    private awalegado.Home? home;

    protected override void Configure(AndroidAppBuilder builder)
    {
        AppTheme.Use(AppTheme.None);
        WebViewRegistry.RegisterDefault(new AndroidWebViewBackend());
        builder.UseStyleSheet(awalegado.StyleKt.styles);
    }

    protected override Node CreateMainView(AppHostContext context)
    {
        home = new awalegado.Home(false, new AndroidLoginStore(ApplicationContext ?? this));
        // AwAUI routes both the legacy button and Android 13+ committed
        // back gestures here. A second dispatcher would pop two levels.
        back = context.Platform.GetService<IBackButtonService>();
        if (back != null) back.BackRequested += OnSystemBack;
        return home;
    }

    private void OnSystemBack()
    {
        if (IsFinishing || home == null || home.navigateBack()) return;
        // Keep an in-memory connection alive when leaving the root screen.
        if (!MoveTaskToBack(true)) Finish();
    }

    protected override void OnDestroy()
    {
        if (back != null) back.BackRequested -= OnSystemBack;
        back = null;
        home = null;
        base.OnDestroy();
    }
}
