using System.Text.Json.Serialization;

namespace Legado;

public sealed record ReviewSummary(Dictionary<int, int> Counts, Dictionary<int, string> Keys)
{
    public int Count(int para) => Math.Max(0, Counts.GetValueOrDefault(para));
    public string Key(int para) => Keys.GetValueOrDefault(para) ?? "";
    public bool Has(int para) => Count(para) > 0 || Keys.ContainsKey(para);
}

public sealed class ReviewItem
{
    public string? Id { get; init; }
    public string? Name { get; init; }
    public string? ReplyToName { get; init; }
    public string? Content { get; init; }
    public string? Time { get; init; }
    public string? ImageUrl { get; init; }
    public string? AudioUrl { get; init; }
    public int? ReplyCount { get; init; }
    public int? LikeCount { get; init; }
    public ReviewItem[] Replies { get; init => field = value ?? []; } = [];

    [JsonIgnore] public int Likes => LikeCount ?? 0;
    [JsonIgnore] public int TotalReplies => Math.Max(ReplyCount ?? 0, Replies.Length);
    [JsonIgnore] public string Author => string.IsNullOrWhiteSpace(Name) ? "读者" : Name;
    [JsonIgnore] public string Body
    {
        get
        {
            string text = InlineMarkup.Tags().Replace(Content ?? "", m =>
                m.Value.StartsWith("<img", StringComparison.OrdinalIgnoreCase) ? "〔图片〕" :
                m.Value.StartsWith("<br", StringComparison.OrdinalIgnoreCase) ? "\n" : "").Trim();
            if (!string.IsNullOrEmpty(ImageUrl)) text += " 〔图片〕";
            if (!string.IsNullOrEmpty(AudioUrl)) text += " 〔语音〕";
            return (string.IsNullOrEmpty(ReplyToName) ? "" : $"回复 {ReplyToName}  ") +
                (text.Length > 0 ? text : "暂无文字内容");
        }
    }
}
public sealed record ReviewPage(ReviewItem[] Items, string? NextCursor, bool HasMore);

public sealed record ReviewQuery(long BookId, int Index, int Para, string ParaData, int Page, string Cursor, string ReviewId)
{
    public string Path()
    {
        if (BookId <= 0 || Index < 0 || Para is 0 or < -3 || Page <= 0)
            throw new ReaderError("评论位置无效。");
        var path = $"shelf/{BookId}/review/{Index}/" + (ReviewId.Length == 0 ? "detail" : "replies") +
            $"?para={Para}&page={Page}";
        if (ParaData.Length > 0) path += "&paraData=" + Uri.EscapeDataString(ParaData);
        if (ReviewId.Length > 0) path += "&reviewId=" + Uri.EscapeDataString(ReviewId);
        else if (Cursor.Length > 0) path += "&cursor=" + Uri.EscapeDataString(Cursor);
        return path;
    }
}

public interface IReviewSource
{
    Task<ReviewSummary> Summary(long id, int index, CancellationToken ct);
    Task<ReviewPage> Comments(ReviewQuery query, CancellationToken ct);
}

// Owned by one chapter. Comment requests cannot cancel a book download or a
// progress write. A late response is discarded even after it reached the UI queue.
public sealed class ChapterReviews : IDisposable
{
    private readonly IReviewSource source;
    private readonly Action<Action> dispatch;
    private readonly long bookId;
    private readonly int index;
    private CancellationTokenSource? summaryRequest, detailRequest;
    private bool closed;
    private ReviewSummary summary = new([], []);

    internal ChapterReviews(IReviewSource source, Page page, Action<Action> dispatch)
    {
        this.source = source;
        this.dispatch = dispatch;
        bookId = page.BookId;
        index = page.Index;
    }

    private void Fetch<T>(ref CancellationTokenSource? slot, Func<CancellationToken, Task<T>> work, Action<T> done, Action<string> fail)
    {
        if (closed) return;
        slot?.Cancel();
        slot?.Dispose();
        slot = new();
        var ct = slot.Token;
        _ = Task.Run(async () =>
        {
            try
            {
                var value = await work(ct).ConfigureAwait(false);
                if (!ct.IsCancellationRequested) dispatch(() => { if (!ct.IsCancellationRequested) done(value); });
            }
            catch (Exception e)
            {
                if (!ct.IsCancellationRequested) dispatch(() => { if (!ct.IsCancellationRequested) fail(Session.Explain(e)); });
            }
        }, ct);
    }

    public void Load(Action<ReviewSummary> done, Action<string> fail) =>
        Fetch(ref summaryRequest, ct => source.Summary(bookId, index, ct), value => { summary = value; done(value); }, fail);

    public void Read(int para, string reviewId, int page, string cursor, Action<ReviewPage> done, Action<string> fail)
    {
        var query = new ReviewQuery(bookId, index, para, summary.Key(para), page, cursor, reviewId);
        Fetch(ref detailRequest, ct => source.Comments(query, ct), done, fail);
    }

    public void CancelThread()
    {
        detailRequest?.Cancel();
        detailRequest?.Dispose();
        detailRequest = null;
    }

    public void Dispose()
    {
        closed = true;
        CancelThread();
        summaryRequest?.Cancel();
        summaryRequest?.Dispose();
        summaryRequest = null;
    }
}

// A new feed is allocated for each target and reply thread. Replies returned
// inline can overlap the first page of the separate replies endpoint.
public sealed class ReviewFeed
{
    private readonly HashSet<string> seen = new(StringComparer.Ordinal);
    private readonly List<ReviewItem> entries = new();
    private readonly ReviewItem? parent;
    public int NextPage { get; private set; } = 1;
    public string Cursor { get; private set; } = "";
    public string ParentId => parent?.Id ?? "";
    public ReviewItem[] Items => entries.ToArray();
    public bool More { get; private set; } = true;

    public ReviewFeed() { }
    public ReviewFeed(ReviewItem item)
    {
        parent = item;
        Append(item.Replies);
        More = ParentId.Length > 0 && entries.Count < item.TotalReplies;
    }

    private void Append(ReviewItem[] items)
    {
        foreach (var row in items)
            if (row != null && (string.IsNullOrEmpty(row.Id) || seen.Add(row.Id))) entries.Add(row);
    }

    public void AppendPage(ReviewPage page)
    {
        int before = entries.Count;
        Append(page.Items);
        Cursor = page.NextCursor ?? "";
        More = page.HasMore && entries.Count > before && (parent == null || entries.Count < parent.TotalReplies);
        NextPage++;
    }
}
