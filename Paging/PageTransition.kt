package Legado.Paging

import AwAUI.Color
import AwAUI.Point
import AwAUI.Rect
import AwAUI.Graphics.*
import AwAUI.UI.Element
import AwAUI.UI.UIHost
import System.Numerics.Matrix3x2
import System.MathF
import kotlin.clr.byref
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.max

// Record vector commands once per gesture so glyphs stay sharp at the device scale.
internal class PageTransition(
    host: UIHost, article: Element, source: Leaf, target: Leaf,
    private val mode: String, private val paper: Color, private val dark: Boolean, originY: Float
) {
    private class Sheet(val list: DisplayList, val x: Float, val y: Float, val height: Float)

    private fun record(host: UIHost, article: Element, leaf: Leaf, cached: DisplayList?): Sheet {
        var rect = article.BoundingRect
        val list = cached ?: host.Pipeline.TryRecordSubtreeDisplayList(leaf.chapter, null, byref(rect))
        return Sheet(list ?: DisplayList.Empty, leaf.chapter.BoundingRect.Left - article.BoundingRect.Left,
            (leaf.chapterTop - leaf.top).toFloat(), leaf.height)
    }

    private val from = record(host, article, source, null)
    private val to = record(host, article, target, if (source.chapter === target.chapter) from.list else null)
    private val forward = target.top > source.top
    private val tilt = (2f * originY - 1f).coerceIn(-1f, 1f).let { if (abs(it) < .3f) .45f else it }
    val ready get() = !from.list.IsEmpty && !to.list.IsEmpty

    private fun gradient(a: Point, b: Point, vararg stops: GradientStop): Paint {
        val colors = System.Collections.Generic.List<GradientStop>()
        for (stop in stops) colors.Add(stop)
        return Paint(LinearGradientBrush(a, b, colors, SpreadMode.Pad, null))
    }

    fun paint(dc: DrawingContext, box: Rect, progress: Float) {
        val w = box.Width
        val h = box.Height
        val bounds = Rect(0f, 0f, w, h)
        dc.Save()
        dc.Translate(box.X, box.Y)
        dc.ClipRect(bounds, false)
        dc.FillRect(bounds, paper)

        fun draw(sheet: Sheet, x: Float) {
            dc.Save()
            dc.ClipRect(Rect(x, 0f, w, sheet.height), false)
            dc.Translate(x + sheet.x, sheet.y)
            dc.DrawDisplayList(sheet.list)
            dc.Restore()
        }

        val t = if (forward) progress else 1f - progress
        val front = if (forward) from else to
        val back = if (forward) to else from
        val edge = w * (1f - t)
        when (mode) {
            "slide" -> {
                draw(front, edge - w)
                draw(back, edge)
            }
            "cover" -> {
                draw(back, 0f)
                dc.FillRect(Rect(0f, 0f, edge, h), paper)
                draw(front, edge - w)
                val shade = min(22f, min(edge, w - edge))
                if (shade > 0f) dc.FillRect(Rect(edge, 0f, shade, h),
                    gradient(Point(edge, 0f), Point(edge + shade, 0f),
                        GradientStop(0f, Color.Black.WithAlpha(.22f)), GradientStop(1f, Color.Black.WithAlpha(0f))))
            }
            else -> {
                draw(back, 0f)
                // Reflect the reverse face about x = a + k*y, then shade both sides.
                val lift = MathF.Sin(t * MathF.PI)
                val skew = lift * min(w * .23f, h * .32f) * tilt
                val a = edge + skew * .5f
                val b = edge - skew * .5f
                val k = -skew / h
                val q = 2f / (1f + k * k)
                var mirror = Matrix3x2(1f - q, k * q, k * q, 1f - k * k * q, a * q, -a * k * q)
                val radius = max(1f, lift * min(58f, w * .12f))
                val seam = Point(a, 0f)
                val shadeEnd = Point(a + radius, -k * radius)
                dc.Save()
                dc.ClipPath(PathBuilder().MoveTo(a, 0f).LineTo(w, 0f).LineTo(w, h).LineTo(b, h).Close().ToPath())
                dc.FillRect(bounds, gradient(seam, shadeEnd,
                    GradientStop(0f, Color.Black.WithAlpha(lift * .34f)), GradientStop(1f, Color.Black.WithAlpha(0f))))
                dc.Restore()

                dc.Save()
                dc.ClipPath(PathBuilder().MoveTo(0f, 0f).LineTo(a, 0f).LineTo(b, h).LineTo(0f, h).Close().ToPath())
                dc.FillRect(bounds, paper)
                draw(front, 0f)
                dc.Save()
                dc.Transform(byref(mirror))
                dc.FillRect(bounds, paper)
                draw(front, 0f)
                dc.FillRect(bounds, paper.WithAlpha(.87f))
                val light = Color.White.WithAlpha(if (dark) .15f else .68f)
                dc.FillRect(bounds, gradient(seam, shadeEnd,
                    GradientStop(0f, Color.Black.WithAlpha(.24f)), GradientStop(.17f, light),
                    GradientStop(.55f, Color.Black.WithAlpha(.11f)), GradientStop(1f, Color.Black.WithAlpha(.045f))))
                dc.Restore()
                dc.Restore()
            }
        }
        dc.Restore()
    }
}
