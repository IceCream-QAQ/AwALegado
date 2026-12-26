namespace Legado;

// One opt-in connection. Keep the original desktop key and two-line format.
// Never put a credential in a record's generated ToString or an error message.
public sealed class SavedConnection
{
    public string Address { get; }
    public string Credential { get; }
    public bool IsAccount { get; }

    internal SavedConnection(string data)
    {
        int split = data.IndexOf('\n');
        if (split <= 0) throw new InvalidDataException();
        Address = data[..split];
        _ = WebLibrary.Normalize(Address);
        var value = data[(split + 1)..];
        IsAccount = value.StartsWith("jwt:", StringComparison.Ordinal);
        Credential = IsAccount ? value[4..] : value;
        if (Credential.Length == 0 || Credential.Any(c => c < 33 || c > 126) ||
            (IsAccount ? Credential.Length > 16384 : !Credential.StartsWith("lgd_", StringComparison.Ordinal) || Credential.Length <= 4))
            throw new InvalidDataException();
    }
}

public abstract class LoginStore
{
    public const string Slot = "AwALegado.OpenAPI.v1";
    public virtual bool IsSupported => true;
    protected abstract string? Read();
    protected abstract void Write(string data);
    protected abstract void Delete();

    // Android Keystore, Keychain and desktop credential stores can all block.
    // The caller serializes access and waits for completion before showing the shelf.
    public void Load(Action<Action> post, Action<SavedConnection?, bool> done) => _ = Task.Run(() =>
    {
        SavedConnection? saved;
        try
        {
            var value = Read();
            saved = value == null ? null : new SavedConnection(value);
        }
        catch (Exception) { post(() => done(null, false)); return; }
        post(() => done(saved, true));
    });

    public void Change(string address, string? credential, Action<Action> post, Action<bool> done) => _ = Task.Run(() =>
    {
        try
        {
            if (credential == null)
            {
                Delete();
                if (Read() != null) throw new IOException();
            }
            else
            {
                string value = address.Trim() + "\n" + credential;
                _ = new SavedConnection(value);
                Write(value);
                if (Read() != value) throw new IOException();
            }
        }
        catch (Exception) { post(() => done(false)); return; }
        post(() => done(true));
    });
}
