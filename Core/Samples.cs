using System.Text;

namespace Legado;

internal static class Resources
{
    public static byte[] Read(string name)
    {
        using var stream = typeof(Resources).Assembly.GetManifestResourceStream(name)
            ?? throw new InvalidOperationException(name);
        using var buffer = new MemoryStream();
        stream.CopyTo(buffer);
        return buffer.ToArray();
    }
}

// The sample shelf uses the same asynchronous reader as the remote library.
// Its contents and progress never cross the network.
internal sealed class Samples : ILibrary, IReviewSource
{
    private readonly Dictionary<long, (Detail Detail, Page[] Pages)> books = new();

    public Samples()
    {
        var text = Encoding.UTF8.GetString(Resources.Read("Samples.txt")).ReplaceLineEndings("\n");
        foreach (var block in text.Split("@@ ", StringSplitOptions.RemoveEmptyEntries))
        {
            var parts = block.Trim().Split("\n## ");
            var meta = parts[0].Split('|');
            var id = books.Count + 1L;
            var book = new Book { Id = id, HasReview = id == 1, Name = meta[0], Author = meta[1], OriginName = "试读",
                TotalChapterNum = parts.Length - 1 };
            var pages = parts.Skip(1).Select((section, i) =>
            {
                var pair = section.Split('\n', 2);
                return new Page(id, i, pair[0].Trim(), pair[1].Trim(),
                    i > 0 ? i - 1 : null, i + 1 < book.TotalChapterNum ? i + 1 : null);
            }).ToArray();
            var detail = new Detail(book, pages.Select(p => new Chapter(p.Index, p.Title, false)).ToArray());
            books.Add(id, (detail, pages));
        }
    }

    public Task<Book[]> Shelf(CancellationToken ct) =>
        Task.FromResult(books.Values.Select(b => b.Detail.Book).ToArray());
    public Task<Detail> Details(long bookId, CancellationToken ct) =>
        Task.FromResult(books[bookId].Detail);
    public Task<Page> Read(long bookId, int index, CancellationToken ct) =>
        Task.FromResult(books[bookId].Pages[index]);
    public Task Save(long bookId, Progress progress, CancellationToken ct) => Task.CompletedTask;

    public Task<ReviewSummary> Summary(long id, int index, CancellationToken ct) =>
        Task.FromResult(new ReviewSummary(new() { [-1] = 3, [2] = 3, [4] = 1, [-2] = 1 }, new()));

    public Task<ReviewPage> Comments(ReviewQuery q, CancellationToken ct)
    {
        if (q.ReviewId != "") return Task.FromResult(new ReviewPage([
            new() { Name = "迟夏", Content = "我也这样想。", Id = "a" },
            new() { Name = "岛屿", Content = "再读一遍，原来前面已经埋了伏笔。", Id = "b", ReplyToName = "小满" }
        ], null, false));
        var notes = new ReviewItem[] {
            new() { Id = "1", Name = "小满", Time = "昨天", Content = q.Index == 0 && q.Para == 2
                ? "猫把人领到邮局，再把票还给他。看来它才是这里最熟悉航班的邮差。"
                : "读到这里，已经能听见木船靠岸的声音了。", LikeCount = 12, ReplyCount = 2,
                Replies = [new() { Id = "a", Name = "迟夏", Content = "我也这样想。" }] },
            new() { Id = "2", Name = "泊舟", Time = "周一", Content = "喜欢这样的叙述，像从一个很慢的梦里醒来。", LikeCount = 5 },
            new() { Id = "3", Name = "安禾", Time = "周日", Content = "读完我也想给远方的朋友寄封手写信了。" }
        };
        var many = q.Para is -1 or 2;
        return Task.FromResult(new ReviewPage(q.Page > 1 ? notes[2..] : notes[..(many ? 2 : 1)], null, many && q.Page == 1));
    }
}
