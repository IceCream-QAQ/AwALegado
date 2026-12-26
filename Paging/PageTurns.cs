using System.Diagnostics;
using System.Numerics;
using AwAUI;
using AwAUI.Graphics;
using AwAUI.Platform;
using AwAUI.UI;

namespace Legado.Paging;

public sealed class PageTurns : IDisposable
{
    private readonly ScrollController scroll;
    private readonly ReadingSettings settings;
    private readonly Action<bool> atBoundary;
    private readonly Ref<Element> layer = new();
    private readonly PanGestureRecognizer pan = new() { Axis = PanAxis.X, MaxDistance = 10 };
    private readonly LockedScroll locked = new();
    private Element? gestures;
    private bool active, dark, listening;
    private int lineHeight = 36;
    private Color paper = Color.White;
    private float visibleHeight = float.MaxValue;

    public PageTurns(ScrollController scroll, ReadingSettings settings, Action<bool> atBoundary)
    {
        this.scroll = scroll;
        this.settings = settings;
        this.atBoundary = atBoundary;
        pan.Started += BeginPan;
        pan.Changed += ContinuePan;
        pan.Ended += EndPan;
        pan.Cancelled += _ => Cancel();
    }

    public PaintSurface Layer() => new(Draw)
    {
        Id = "turn-layer", Ref = layer,
        Style = "position:absolute;left:0;top:0;width:100%;height:100%;pointer-events:none;z-index:1"
    };

    public void Configure(ElementNode article)
    {
        article.OnPointerDownCapture = Down;
        article.OnPointerMoveCapture = Move;
        article.OnPointerCancel = _ => { tap = false; drag = false; Cancel(); };
        article.OnClickCapture = Click;
        article.OnWheel = Wheel;
    }

    public void Sync(bool enabled, bool night, Color background, int line)
    {
        active = enabled;
        // Recorded sheets contain the previous ink and paper colors.
        if (!active || paper != background) Cancel();
        paper = background;
        dark = night;
        lineHeight = line;
        var next = settings.Paged && active ? scroll.Element : null;
        if (next != gestures)
        {
            gestures?.RemoveGestureRecognizer(pan);
            gestures = next;
            gestures?.AddGestureRecognizer(pan);
        }
        scroll.NestedConnection = settings.Paged ? locked : null;
        scroll.ScrollbarWidth = settings.Paged ? ScrollbarWidth.None : ScrollbarWidth.Auto;
        bool listen = active && settings.Volume && settings.HasButtons;
        if (listen != listening)
        {
            listening = listen;
            settings.Buttons?.Listen(listen ? Volume : null);
        }
        Repaint();
    }

    private bool Volume(bool forward)
    {
        if (!listening || !CanTurn()) return false;
        Turn(forward);
        return true;
    }

    private bool CanTurn() => active && scroll.Element is { IsAttached: true, IsInert: false } article &&
        article.Root?.Input.ActiveTextInputElement == null && scroll.ViewportSize.Height > 0;

    // Keep the live scroll element and its selectable text. Only the fractional
    // line below the last complete row needs masking between animations.
    public double Align(double wanted, bool lastPage)
    {
        Cancel();
        visibleHeight = float.MaxValue;
        Repaint();
        if (!settings.Paged) return wanted;
        var pages = Leaf.Measure(scroll, lineHeight);
        if (pages.Count == 0) return wanted;
        var leaf = pages[lastPage ? pages.Count - 1 : Leaf.Find(pages, wanted)];
        visibleHeight = leaf.Height;
        return leaf.Top;
    }

    public void Turn(bool forward)
    {
        if (!CanTurn()) return;
        Cancel();
        scroll.Stop();
        if (!settings.Paged)
        {
            double step = Math.Max(1, scroll.ViewportSize.Height - lineHeight);
            double target = Math.Clamp(scroll.OffsetY + (forward ? step : -step), 0, scroll.MaxOffset.Y);
            if (Math.Abs(target - scroll.OffsetY) < .5) atBoundary(forward);
            else if (ReducedMotion) scroll.JumpTo(0, target);
            else _ = scroll.ScrollTo(0, target, ScrollAnimation.Default);
            return;
        }
        if (!Prepare(forward, .85f)) { atBoundary(forward); return; }
        Settle(true);
    }

    private bool ReducedMotion =>
        scroll.Element?.Root?.Platform.Get<IReducedMotionPreference>()?.PrefersReducedMotion == true;

    private long pointer;
    private TimeSpan pressedAt;
    private Point start;
    private bool tap, drag;
    private long lastWheel;
    private float wheelDelta;

    private void Down(PointerEvent e)
    {
        tap = drag = false;
        if (!active || e.Button != PointerButtons.Left || e.Modifiers != KeyModifiers.None ||
            e.CurrentTarget is not { } article || article.Root?.Selection.HasSelection == true) return;
        if (settings.Paged && e.Position.Y - article.BoundingRect.Top >= visibleHeight)
        {
            // The unoccupied end of a page is still tappable. Do not focus or
            // select a paragraph or a review button hidden beneath that space.
            e.PreventDefault();
            e.StopPropagation();
        }
        else
        {
            for (var element = e.Target; element != null && element != article; element = element.Parent)
                if (element.IsFocusable || element.Tag == "button") return;
        }
        start = e.Position;
        pressedAt = e.Timestamp;
        pointer = e.PointerId;
        tap = settings.Tap;
        drag = settings.Paged;
    }

    private void Move(PointerEvent e)
    {
        if (e.PointerId != pointer || Math.Abs(e.Position.X - start.X) > 8 || Math.Abs(e.Position.Y - start.Y) > 8)
            tap = false;
    }

    private void Click(PointerEvent e)
    {
        if (e.CurrentTarget is not { } article) return;
        var r = article.BoundingRect;
        if (settings.Paged && !e.IsSynthetic && e.Position.Y - r.Top >= visibleHeight)
        {
            e.StopPropagation();
        }
        if (!tap || !CanTurn() || e.IsSynthetic || e.PointerId != pointer || e.DefaultPrevented ||
            article.Root?.Selection.HasSelection == true || (e.Timestamp - pressedAt).TotalMilliseconds > 450) return;
        tap = false;
        float x = (e.Position.X - r.Left) / r.Width;
        if (x <= .35f || x >= .65f) Turn(x >= .65f);
    }

    private void Wheel(WheelEvent e)
    {
        if (!settings.Paged || !CanTurn() || e.Modifiers != KeyModifiers.None) return;
        e.PreventDefault();
        e.StopPropagation();
        float delta = Math.Abs(e.DeltaX) > Math.Abs(e.DeltaY) ? e.DeltaX : e.DeltaY;
        long now = Environment.TickCount64;
        if (delta == 0 || now - lastWheel < 270 || e.MomentumPhase != ScrollPhase.None) return;
        if (Math.Sign(wheelDelta) != Math.Sign(delta)) wheelDelta = 0;
        wheelDelta += delta;
        if (e.IsPrecise && Math.Abs(wheelDelta) < 32) return;
        lastWheel = now;
        wheelDelta = 0;
        Turn(delta > 0);
    }

    private void BeginPan(PanEvent e)
    {
        tap = false;
        if (!drag || !CanTurn()) { drag = false; return; }
        Cancel();
        scroll.Stop();
        var box = scroll.Element!.BoundingRect;
        bool next = e.Total.X < 0;
        Prepare(next, (start.Y - box.Top) / box.Height);
        ContinuePan(e);
    }

    private void ContinuePan(PanEvent e)
    {
        if (!drag || !prepared) return;
        progress = Math.Clamp(e.Total.X * direction / scroll.ViewportSize.Width, 0, 1);
        Repaint();
    }

    private void EndPan(PanEvent e)
    {
        if (!drag || !CanTurn()) return;
        ContinuePan(e);
        drag = false;
        float distance = e.Total.X * direction / scroll.ViewportSize.Width;
        bool commit = distance >= .22f || distance > .04f && e.Velocity.X * direction > 480;
        if (prepared) Settle(commit);
        else if (commit) atBoundary(direction < 0);
    }

    private PageTransition? transition;
    private float progress, initial, goal;
    private int direction;
    private Leaf destination;
    private bool prepared;
    private UIHost? animating;
    private long started;
    private float duration;

    private bool Prepare(bool forward, float origin)
    {
        direction = forward ? -1 : 1;
        var pages = Leaf.Measure(scroll, lineHeight);
        int i = Leaf.Find(pages, scroll.OffsetY);
        int j = i + (forward ? 1 : -1);
        if (j < 0 || j >= pages.Count) return false;
        destination = pages[j];
        prepared = true;
        progress = 0;
        if (!ReducedMotion && scroll.Element is { Root.Host: { } host } article)
        {
            var effect = new PageTransition(host, article, pages[i], destination, settings.Mode, paper, dark, origin);
            if (effect.Ready) transition = effect;
        }
        return true;
    }

    private void Settle(bool commit)
    {
        if (commit)
        {
            visibleHeight = destination.Height;
            scroll.JumpTo(0, destination.Top);
        }
        initial = progress;
        goal = commit ? 1 : 0;
        if (transition == null || Math.Abs(goal - initial) < .01f || scroll.Element?.Root?.Host is not { } host)
        {
            Cancel();
            return;
        }
        duration = (settings.Mode == "curl" ? 315 : 230) * MathF.Sqrt(Math.Abs(goal - initial));
        started = Stopwatch.GetTimestamp();
        animating = host;
        host.FrameCompleted += Animate;
        Repaint();
    }

    private void Animate(UIHost host)
    {
        if (host != animating) return;
        float t = (float)Stopwatch.GetElapsedTime(started).TotalMilliseconds / duration;
        if (t >= 1 || layer.Current is not { IsAttached: true }) { Cancel(); return; }
        progress = initial + (goal - initial) * (1 - (1 - t) * (1 - t) * (1 - t));
        Repaint();
    }

    private void Repaint()
    {
        layer.Current?.MarkDirty(ElementDirtyFlags.Paint);
        layer.Current?.Root?.Host?.RequestFrame();
    }

    private void Draw(DrawingContext dc, Rect box)
    {
        if (!settings.Paged) return;
        if (transition != null) transition.Paint(dc, box, progress);
        else if (visibleHeight < box.Height)
            dc.FillRect(new Rect(box.X, box.Y + visibleHeight, box.Width, box.Height - visibleHeight), paper);
    }

    public void Cancel()
    {
        if (animating != null) animating.FrameCompleted -= Animate;
        animating = null;
        prepared = false;
        destination = default;
        transition = null;
        Repaint();
    }

    public void Dispose()
    {
        active = false;
        if (listening) settings.Buttons?.Listen(null);
        listening = false;
        gestures?.RemoveGestureRecognizer(pan);
        gestures = null;
        scroll.NestedConnection = null;
        Cancel();
    }

    // Only explicit JumpTo calls change a paged viewport. A vertical touch,
    // inertia or a default keyboard scroll cannot leave a half-page offset.
    private sealed class LockedScroll : NestedScrollConnection
    {
        public override Vector2 OnPreScroll(Vector2 available, ScrollSource source) => available;
        public override Vector2 OnPreFling(Vector2 velocity) => velocity;
    }
}
