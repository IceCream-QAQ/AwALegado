using AwAUI.UI;

namespace Legado.Paging;

// Offsets reference the same mounted chapter elements as continuous reading.
// Keep the first line of each page on a real line boundary, even in a single
// paragraph longer than the viewport. Badges stay with their last line.
internal readonly record struct Leaf(Element Chapter, double ChapterTop, double Top, float Height)
{
    public static List<Leaf> Measure(ScrollController scroll, int lineHeight)
    {
        var pages = new List<Leaf>();
        if (scroll.Element is not { } article || scroll.ViewportSize.Height < 1) return pages;
        double? origin = null;
        double view = scroll.ViewportSize.Height;
        double available = Math.Max(1, view - Math.Min(12, view * .04));
        foreach (var chapter in article.Children)
        {
            if (chapter.Id?.StartsWith("section-", StringComparison.Ordinal) != true) continue;
            var bounds = chapter.BoundingRect;
            if (bounds.Height <= 0) continue;
            origin ??= bounds.Top;
            double top = bounds.Top - origin.Value;
            int rowIndex = 0;
            for (double y = 0; y < bounds.Height;)
            {
                double end = Math.Min(bounds.Height, y + available);
                if (bounds.Height - y <= view) end = bounds.Height;
                else
                {
                    while (rowIndex < chapter.ChildCount)
                    {
                        Element row = chapter.Children[rowIndex];
                        var rect = row.BoundingRect;
                        double rowTop = rect.Top - bounds.Top;
                        if (rowTop >= end) break;
                        if (rect.Bottom - bounds.Top <= end) { rowIndex++; continue; }

                        double cut = rowTop;
                        if (row.HasClass("paragraph-row") && row.FirstChild is { } text)
                        {
                            double first = text.BoundingRect.Top - bounds.Top;
                            double lines = Math.Floor((end - first) / lineHeight);
                            if (lines > 0)
                            {
                                cut = first + lines * lineHeight;
                                if (row.ChildCount > 1 && cut > row.LastChild!.BoundingRect.Top - bounds.Top)
                                    cut -= lineHeight;
                            }
                        }
                        // Extremely short windows must still make forward progress.
                        if (cut > y + 1) end = cut;
                        break;
                    }
                    // A chapter's trailing padding must never create a blank page.
                    if (rowIndex == chapter.ChildCount)
                    {
                        pages.Add(new Leaf(chapter, top, top + y, (float)(end - y)));
                        break;
                    }
                }
                pages.Add(new Leaf(chapter, top, top + y, (float)(end - y)));
                y = end;
            }
        }
        return pages;
    }

    public static int Find(List<Leaf> pages, double y)
    {
        // Saved progress is rounded to 1/10000 of a chapter.
        for (int i = pages.Count - 1; i >= 0; i--)
        {
            var leaf = pages[i];
            if (leaf.Top <= y + Math.Max(1, leaf.Chapter.BoundingRect.Height / 20000d)) return i;
        }
        return 0;
    }
}
