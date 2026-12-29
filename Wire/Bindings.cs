using System.Text.Json.Serialization;
using System.Text.RegularExpressions;

namespace Legado;

[JsonSourceGenerationOptions(PropertyNamingPolicy = JsonKnownNamingPolicy.CamelCase)]
[JsonSerializable(typeof(Book[])), JsonSerializable(typeof(Detail)), JsonSerializable(typeof(Page))]
[JsonSerializable(typeof(Progress)), JsonSerializable(typeof(Acknowledgement)), JsonSerializable(typeof(Problem))]
[JsonSerializable(typeof(PublicConfig)), JsonSerializable(typeof(Credentials)), JsonSerializable(typeof(AuthResult))]
[JsonSerializable(typeof(Me)), JsonSerializable(typeof(ChapterContent)), JsonSerializable(typeof(Chapter[]))]
[JsonSerializable(typeof(Book)), JsonSerializable(typeof(ReviewSummary)), JsonSerializable(typeof(ReviewPage))]
[JsonSerializable(typeof(PendingJob))]
[JsonSerializable(typeof(Notebook)), JsonSerializable(typeof(WebMark[])), JsonSerializable(typeof(WebMark))]
[JsonSerializable(typeof(BookmarkBody)), JsonSerializable(typeof(HighlightBody)), JsonSerializable(typeof(DeleteMarks))]
[JsonSerializable(typeof(BookmarkEdit)), JsonSerializable(typeof(HighlightEdit))]
public partial class Wire : JsonSerializerContext
{
    public static Stream OpenResource(string name) =>
        typeof(Wire).Assembly.GetManifestResourceStream(name) ?? throw new InvalidOperationException(name);
}

public static partial class InlineMarkup
{
    [GeneratedRegex(@"</?[a-zA-Z][^>]*>", RegexOptions.CultureInvariant, 1000)]
    public static partial Regex Tags();
}
