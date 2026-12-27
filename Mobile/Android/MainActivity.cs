using Android.App;
using Android.Content.PM;
using Android.Views;
using awalegado.mobile;

namespace AwALegado.Mobile;

// Keep the existing Java peer and flag mask. DotKt 0.9.37 cannot fold the
// imported enum's bitwise OR in a Kotlin annotation argument.
[Activity(MainLauncher = true, Exported = true, LaunchMode = LaunchMode.SingleTask,
    WindowSoftInputMode = SoftInput.AdjustResize,
    ConfigurationChanges = ConfigChanges.Orientation | ConfigChanges.ScreenSize |
        ConfigChanges.KeyboardHidden | ConfigChanges.SmallestScreenSize |
        ConfigChanges.ScreenLayout | ConfigChanges.UiMode | ConfigChanges.FontScale)]
public sealed class MainActivity : ReaderActivity { }
