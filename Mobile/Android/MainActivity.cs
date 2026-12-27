using Android.App;
using Android.Content.PM;
using Android.Views;
using AwAUI;
using AwAUI.Android;
using AwAUI.Platform;
using AwAUI.UI;
using AwAUI.WebView;
using AwAUI.WebView.Android;
using Legado.Paging;
using System;
using System.IO;

namespace AwALegado.Mobile;

// A launcher intent after MoveTaskToBack must resume the existing AwAUI
// application instead of trying to attach a second one in the same process.
[Activity(MainLauncher = true, Exported = true, LaunchMode = LaunchMode.SingleTask,
    WindowSoftInputMode = SoftInput.AdjustResize,
    ConfigurationChanges = ConfigChanges.Orientation | ConfigChanges.ScreenSize |
        ConfigChanges.KeyboardHidden | ConfigChanges.SmallestScreenSize |
        ConfigChanges.ScreenLayout | ConfigChanges.UiMode | ConfigChanges.FontScale)]
public sealed class MainActivity : AwAUIActivity, IVolumeButtons
{
    private Func<bool, bool>? page;
    private bool volumeUp, volumeDown;
    private IBackButtonService? back;
    private awalegado.Home? home;
    private Surface? renderingSurface;

    protected override void Configure(AndroidAppBuilder builder)
    {
        AppTheme.Use(AppTheme.None);
        WebViewRegistry.RegisterDefault(new AndroidWebViewBackend());
        builder.UseStyleSheet(awalegado.StyleKt.styles);
        builder.ConfigureHost(host =>
        {
            // Gboard can send password-row digits as key events rather than
            // CommitText. AwAUI 0.3.8 omits text for these with an active IME.
            var input = host.Root.Input;
            input.PreviewKeyDown += e =>
            {
                if (e.DefaultPrevented || e.IsComposing || e.Modifiers != KeyModifiers.None ||
                    e.Key is not [>= '0' and <= '9'] ||
                    input.ActiveTextInputElement is not InputElement { IsPassword: true, IsComposing: false, ReadOnly: false })
                    return;
                e.PreventDefault();
                e.StopPropagation();
                input.DispatchTextInput(e.Key);
            };
        });
    }

    protected override Node CreateMainView(AppHostContext context)
    {
        // AndroidWindow passes a borrowed JNI handle to ANativeWindow_fromSurface.
        // Retain its managed peer across collections during cold-start login.
        renderingSurface = (context.Platform as AndroidPlatform)?.CurrentWindow?.View.Holder?.Surface;
        home = new awalegado.Home(false, new AndroidLoginStore(ApplicationContext ?? this));
        var settings = home.readingOptions();
        settings.Buttons = this;
        if (FilesDir?.AbsolutePath is { } dir)
            settings.Store = new JsonFilePreferencesStore(Path.Combine(dir, "reader.json"));
        // AwAUI routes both the legacy button and Android 13+ committed
        // back gestures here. A second dispatcher would pop two levels.
        back = context.Platform.GetService<IBackButtonService>();
        if (back != null) back.BackRequested += OnSystemBack;
        return home;
    }

    void IVolumeButtons.Listen(Func<bool, bool>? handler) => page = handler;

    public override bool DispatchKeyEvent(global::Android.Views.KeyEvent? e)
    {
        if (e is { KeyCode: Keycode.VolumeUp or Keycode.VolumeDown })
        {
            bool next = e.KeyCode == Keycode.VolumeDown;
            ref bool handled = ref (next ? ref volumeDown : ref volumeUp);
            if (e.Action == KeyEventActions.Down && e.RepeatCount == 0)
                handled = HasWindowFocus && page?.Invoke(next) == true;
            // Consume both halves of the same press, even if the reader closed
            // between them. Do not turn a second page for a key repeat.
            if (handled)
            {
                if (e.Action == KeyEventActions.Up) handled = false;
                return true;
            }
        }
        return base.DispatchKeyEvent(e);
    }

    private void OnSystemBack()
    {
        if (IsFinishing || home == null || home.navigateBack()) return;
        // Keep an in-memory connection alive when leaving the root screen.
        if (!MoveTaskToBack(true)) Finish();
    }

    protected override void OnDestroy()
    {
        page = null;
        if (back != null) back.BackRequested -= OnSystemBack;
        back = null;
        home = null;
        base.OnDestroy();
        GC.KeepAlive(renderingSurface);
        renderingSurface = null;
    }
}
