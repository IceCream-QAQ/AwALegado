using System;
using AVFoundation;
using Foundation;
using Legado.Paging;
using UIKit;

namespace AwALegado.Mobile;

// iOS exposes the output volume, not general-purpose volume key events.
// Observe changes without hiding the HUD, resetting volume or starting capture.
internal sealed class IosVolumeButtons : IVolumeButtons
{
    private IDisposable? observer, foreground, background;
    private Func<bool, bool>? turn;
    private int generation;

    public void Listen(Func<bool, bool>? page)
    {
        Stop();
        foreground?.Dispose();
        background?.Dispose();
        foreground = background = null;
        turn = page;
        if (page == null) return;
        foreground = UIApplication.Notifications.ObserveDidBecomeActive((_, _) => Start());
        background = UIApplication.Notifications.ObserveWillResignActive((_, _) => Stop());
        if (UIApplication.SharedApplication.ApplicationState == UIApplicationState.Active) Start();
    }

    private void Start()
    {
        if (observer != null || turn == null) return;
        var session = AVAudioSession.SharedInstance();
        // Ambient mixes with music already playing in another app.
        if (session.SetCategory(AVAudioSessionCategory.Ambient) != null ||
            !session.SetActive(true, out _)) return;

        int current = ++generation;
        observer = session.AddObserver("outputVolume",
            NSKeyValueObservingOptions.Old | NSKeyValueObservingOptions.New, change =>
            {
                if (change.OldValue is not NSNumber old || change.NewValue is not NSNumber value) return;
                float delta = value.FloatValue - old.FloatValue;
                if (Math.Abs(delta) < .001f) return;
                NSRunLoop.Main.BeginInvokeOnMainThread(() =>
                {
                    if (generation == current && UIApplication.SharedApplication.ApplicationState == UIApplicationState.Active)
                        turn?.Invoke(delta < 0);
                });
            });
    }

    private void Stop()
    {
        ++generation;
        if (observer == null) return;
        observer.Dispose();
        observer = null;
        AVAudioSession.SharedInstance().SetActive(false, out _);
    }
}
