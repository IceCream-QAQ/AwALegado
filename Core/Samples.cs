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
internal sealed class Samples : ILibrary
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
            var book = new Book { Id = id, Name = meta[0], Author = meta[1], OriginName = "试读",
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
}
