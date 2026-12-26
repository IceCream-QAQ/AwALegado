using System.Numerics;
using AwAUI;
using AwAUI.Graphics;
using AwAUI.UI;

namespace Legado.Paging;

// Record the laid-out text once per gesture. Replaying vector commands avoids
// GPU readback and keeps glyphs sharp at the host's scale, including Retina.
internal sealed class PageTransition
{
    private readonly record struct Sheet(DisplayList List, float X, float Y, float Height);
    private readonly Sheet from, to;
    private readonly string mode;
    private readonly Color paper;
    private readonly bool dark;
    private readonly bool forward;
    private readonly float tilt;

    public PageTransition(UIHost host, Element article, Leaf source, Leaf target,
        string mode, Color paper, bool dark, float originY)
    {
        this.mode = mode;
        this.paper = paper;
        this.dark = dark;
        forward = target.Top > source.Top;
        tilt = Math.Clamp(2 * originY - 1, -1, 1);
        if (Math.Abs(tilt) < .3f) tilt = .45f;
        Sheet Record(Leaf leaf, DisplayList? cached)
        {
            var list = cached ?? host.Pipeline.TryRecordSubtreeDisplayList(leaf.Chapter, null, out _);
            return new Sheet(list ?? DisplayList.Empty,
                leaf.Chapter.BoundingRect.Left - article.BoundingRect.Left,
                (float)(leaf.ChapterTop - leaf.Top), leaf.Height);
        }
        from = Record(source, null);
        to = Record(target, source.Chapter == target.Chapter ? from.List : null);
    }

    public bool Ready => !from.List.IsEmpty && !to.List.IsEmpty;

    public void Paint(DrawingContext dc, Rect box, float progress)
    {
        dc.Save();
        dc.Translate(box.X, box.Y);
        float w = box.Width, h = box.Height;
        var bounds = new Rect(0, 0, w, h);
        dc.ClipRect(bounds, false);
        dc.FillRect(bounds, paper);
        void Draw(Sheet sheet, float x)
        {
            dc.Save();
            dc.ClipRect(new Rect(x, 0, w, sheet.Height), false);
            dc.Translate(x + sheet.X, sheet.Y);
            dc.DrawDisplayList(sheet.List);
            dc.Restore();
        }

        // Reversing the same geometry brings back the sheet just turned.
        float t = forward ? progress : 1 - progress;
        Sheet front = forward ? from : to;
        Sheet back = forward ? to : from;
        float edge = w * (1 - t);
        if (mode == "slide")
        {
            Draw(front, edge - w);
            Draw(back, edge);
        }
        else if (mode == "cover")
        {
            Draw(back, 0);
            dc.FillRect(new Rect(0, 0, edge, h), paper);
            Draw(front, edge - w);
            float shade = Math.Min(22, Math.Min(edge, w - edge));
            if (shade > 0)
                dc.FillRect(new Rect(edge, 0, shade, h), Gradient(new Point(edge, 0), new Point(edge + shade, 0),
                    new(0, Color.Black.WithAlpha(.22f)), new(1, Color.Black.WithAlpha(0))));
        }
        else
        {
            Draw(back, 0);
            // Fold about x = a + k*y. The reverse face is the reflection of
            // the lifted part of the page, with a shadow on the sheet below.
            float lift = MathF.Sin(t * MathF.PI);
            float skew = lift * Math.Min(w * .23f, h * .32f) * tilt;
            float a = edge + skew * .5f, b = edge - skew * .5f;
            float k = -skew / h;
            float q = 2 / (1 + k * k);
            var mirror = new Matrix3x2(1 - q, k * q, k * q, 1 - k * k * q, a * q, -a * k * q);
            float radius = Math.Max(1, lift * Math.Min(58, w * .12f));
            var seam = new Point(a, 0);
            var shadeEnd = new Point(a + radius, -k * radius);
            dc.Save();
            dc.ClipPath(new PathBuilder().MoveTo(a, 0).LineTo(w, 0).LineTo(w, h).LineTo(b, h).Close().ToPath());
            dc.FillRect(bounds, Gradient(seam, shadeEnd,
                new(0, Color.Black.WithAlpha(lift * .34f)), new(1, Color.Black.WithAlpha(0))));
            dc.Restore();

            dc.Save();
            dc.ClipPath(new PathBuilder().MoveTo(0, 0).LineTo(a, 0).LineTo(b, h).LineTo(0, h).Close().ToPath());
            dc.FillRect(bounds, paper);
            Draw(front, 0);
            dc.Save();
            dc.Transform(mirror);
            dc.FillRect(bounds, paper);
            Draw(front, 0);
            dc.FillRect(bounds, paper.WithAlpha(.87f));
            var light = Color.White.WithAlpha(dark ? .15f : .68f);
            dc.FillRect(bounds, Gradient(seam, shadeEnd,
                new(0, Color.Black.WithAlpha(.24f)), new(.17f, light),
                new(.55f, Color.Black.WithAlpha(.11f)), new(1, Color.Black.WithAlpha(.045f))));
            dc.Restore();
            dc.Restore();
        }
        dc.Restore();
    }

    private static Paint Gradient(Point a, Point b, params GradientStop[] stops) =>
        new LinearGradientBrush(a, b, stops.AsSpan());
}
