using System.Diagnostics;
using AwAUI.Platform;
using AwAUI.UI;

namespace Legado.Paging;

// Only the floating presentation has a scrim. Keep the same panel and scroll
// controller when the window grows into a docked desktop layout.
public sealed class ReviewSheet : IDisposable
{
    private const int BottomGap = 6;
    public Ref<Element> Panel { get; } = new();
    public Ref<Element> Scrim { get; } = new();
    private readonly Action close;
    private readonly PanGestureRecognizer pan = new() { MaxDistance = 12, LockAxis = true };
    private Element? panel, scrim;
    private UIHost? clock;
    private bool dragging, horizontal, closing;
    private long start;
    private float travel, offset, initial, target, duration;

    public ReviewSheet(Action close)
    {
        this.close = close;
        pan.Started += Begin;
        pan.Changed += Move;
        pan.Ended += End;
        pan.Cancelled += _ => { if (dragging) Settle(false); };
    }

    // Called after layout, before the panel's first paint. New replies and
    // pagination update the list without replaying the entrance.
    public void Layout()
    {
        if (Panel.Current is not { IsAttached: true } view || Scrim.Current is not { IsAttached: true } shade)
        {
            if (panel != null) Reset();
            return;
        }
        if (view.BoundingRect.Height <= 0) return;
        float distance = view.BoundingRect.Height + BottomGap + (float)view.Root!.Host!.Window.SafeAreaInsets.Bottom;
        if (panel == view && scrim == shade)
        {
            if (Math.Abs(travel - distance) > 1)
            {
                travel = distance;
                if (!closing) Settle(false);
            }
            return;
        }
        Reset();
        panel = view;
        scrim = shade;
        travel = distance;
        panel.AddGestureRecognizer(pan);
        Apply(1);
        Settle(false);
    }

    // A downward touch over a scrolled list belongs to its ScrollView. At
    // offset zero overscroll-behavior-y:none lets the panel take the pull.
    private void Begin(PanEvent e)
    {
        if (closing || panel == null) return;
        horizontal = Math.Abs(e.Total.X) > Math.Abs(e.Total.Y);
        if ((horizontal ? e.Total.X : e.Total.Y) <= 0) return;
        Stop();
        dragging = true;
        initial = offset;
        Move(e);
    }

    private void Move(PanEvent e)
    {
        if (!dragging || panel == null) return;
        float progress = horizontal ? e.Total.X / panel.BoundingRect.Width : e.Total.Y / travel;
        Apply(initial + Math.Max(0, progress));
    }

    private void End(PanEvent e)
    {
        if (!dragging || panel == null) return;
        Move(e);
        float distance = horizontal ? e.Total.X : e.Total.Y;
        float speed = horizontal ? e.Velocity.X : e.Velocity.Y;
        float threshold = Math.Min(112, (horizontal ? panel.BoundingRect.Width : panel.BoundingRect.Height) * .24f);
        Settle(distance >= threshold || (distance >= 24 && speed >= 650));
    }

    public void Dismiss()
    {
        if (closing) return;
        if (panel == null) close();
        else Settle(true);
    }

    private void Settle(bool dismiss)
    {
        Stop();
        dragging = false;
        closing = dismiss;
        target = dismiss ? 1 : 0;
        initial = offset;
        var root = panel?.Root;
        if (root?.Host is not { } host || root.Platform.Get<IReducedMotionPreference>()?.PrefersReducedMotion == true ||
            Math.Abs(target - initial) < .001f)
        {
            Finish();
            return;
        }
        duration = Math.Max(100, (dismiss ? 185 : 245) * MathF.Sqrt(Math.Abs(target - initial)));
        start = Stopwatch.GetTimestamp();
        clock = host;
        clock.FrameCompleted += Tick;
        host.RequestFrame();
    }

    private void Tick(UIHost host)
    {
        if (host != clock) return;
        float t = (float)Stopwatch.GetElapsedTime(start).TotalMilliseconds / duration;
        if (t >= 1) { Finish(); return; }
        float eased = closing ? t * t : 1 - (1 - t) * (1 - t) * (1 - t);
        Apply(initial + (target - initial) * eased);
        host.RequestFrame();
    }

    private void Apply(float value)
    {
        offset = Math.Clamp(value, 0, 1);
        // Move the absolute panel itself so clipping and hit testing of
        // its nested ScrollView follow the visible part of the sheet.
        int bottom = BottomGap - (int)Math.Round(offset * travel);
        panel?.SetStyleOverride("bottom", FormattableString.Invariant($"{bottom}px"));
        scrim?.SetVisualOverride(new VisualProps { Opacity = 1 - offset });
    }

    private void Finish()
    {
        Stop();
        Apply(target);
        if (closing) close();
    }

    private void Stop()
    {
        if (clock != null) clock.FrameCompleted -= Tick;
        clock = null;
    }

    private void Reset()
    {
        Stop();
        dragging = closing = false;
        panel?.RemoveGestureRecognizer(pan);
        panel?.SetStyleOverride("bottom", null);
        scrim?.ClearVisualOverride();
        panel = scrim = null;
    }

    public void Dispose() => Reset();
}
