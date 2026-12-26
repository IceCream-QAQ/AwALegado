using AwAUI.Platform;

namespace Legado.Paging;

// Owned by the mobile host. Null removes the reader's handler.
public interface IVolumeButtons
{
    void Listen(Func<bool, bool>? page);
}

public sealed class ReadingSettings
{
    public IVolumeButtons? Buttons { get; set; }
    public PreferencesStore? Store { get; set; }
    public string Mode { get; private set; } = "vertical";
    public bool Tap { get; private set; } = true;
    public bool Volume { get; private set; }
    public bool Paged => Mode != "vertical";
    public bool HasButtons => Buttons != null;

    public void Load(PreferencesStore preferences, bool isolated)
    {
        Store ??= isolated ? new MemoryPreferencesStore() : preferences;
        try
        {
            Mode = Normalize(Store.GetString("AwALegado.pageTurn"));
            Tap = Store.GetBool("AwALegado.tapTurn", true);
            Volume = Store.GetBool("AwALegado.volumeTurn");
        }
        catch (Exception) { /* Retain the session defaults if the store is unavailable. */ }
    }

    private static string Normalize(string? mode) =>
        mode is "curl" or "cover" or "slide" ? mode : "vertical";

    public bool Save(string mode, bool tap, bool volume)
    {
        Mode = Normalize(mode);
        Tap = tap;
        Volume = volume;
        if (Store is not { IsSupported: true }) return false;
        try
        {
            Store.SetString("AwALegado.pageTurn", Mode);
            Store.SetBool("AwALegado.tapTurn", Tap);
            Store.SetBool("AwALegado.volumeTurn", Volume);
            Store.Flush();
            return true;
        }
        catch (Exception) { return false; }
    }
}
