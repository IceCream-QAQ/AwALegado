using Android.App;
using Android.Content.PM;
using Android.Views;
using AwAUI;
using AwAUI.Android;
using AwAUI.UI;
using awalegado.mobile;

namespace AwALegado.Mobile;

// Let the Android SDK generate the Java peer and manifest entry in the app project.
// SingleTask resumes the existing AwAUI instance after MoveTaskToBack.
[Activity(MainLauncher = true, Exported = true, LaunchMode = LaunchMode.SingleTask,
    WindowSoftInputMode = SoftInput.AdjustResize,
    ConfigurationChanges = ConfigChanges.Orientation | ConfigChanges.ScreenSize |
        ConfigChanges.KeyboardHidden | ConfigChanges.SmallestScreenSize |
        ConfigChanges.ScreenLayout | ConfigChanges.UiMode | ConfigChanges.FontScale)]
public sealed class MainActivity : AwAUIActivity
{
    private readonly AndroidHost host = new();

    protected override void Configure(AndroidAppBuilder builder) => host.configure(builder);
    protected override Node CreateMainView(AppHostContext context) => host.create(this, context);
    public override bool DispatchKeyEvent(global::Android.Views.KeyEvent? e) =>
        host.dispatch(e, HasWindowFocus) || base.DispatchKeyEvent(e);

    protected override void OnDestroy()
    {
        host.detach();
        try { base.OnDestroy(); }
        finally { host.releaseSurface(); }
    }
}
