using System;
using System.IO;
using System.Text;
using Android.Content;
using Android.Security.Keystore;
using Java.Security;
using Javax.Crypto;
using Javax.Crypto.Spec;
using Legado;

namespace AwALegado.Mobile;

// The AES key stays in AndroidKeyStore. Only the authenticated envelope is on disk.
internal sealed class AndroidLoginStore(Context context) : LoginStore
{
    private const string Provider = "AndroidKeyStore";
    private const string Alias = Slot + ".aes";
    private const string Algorithm = "AES/GCM/NoPadding";
    private const int NonceLength = 12;
    private const int TagBits = 128;
    private static readonly byte[] Purpose = Encoding.UTF8.GetBytes(Slot);
    private string FilePath => Path.Combine(context.NoBackupFilesDir?.AbsolutePath ?? throw new IOException(), "login.v1");

    private static KeyStore OpenStore()
    {
        var store = KeyStore.GetInstance(Provider) ?? throw new InvalidOperationException();
        store.Load(null);
        return store;
    }

    private static IKey GenerateKey()
    {
        using var builder = new KeyGenParameterSpec.Builder(Alias, KeyStorePurpose.Encrypt | KeyStorePurpose.Decrypt);
        builder.SetKeySize(256);
        builder.SetBlockModes("GCM");
        builder.SetEncryptionPaddings("NoPadding");
        using var spec = builder.Build();
        using var generator = KeyGenerator.GetInstance("AES", Provider) ?? throw new InvalidOperationException();
        generator.Init(spec);
        return generator.GenerateKey() ?? throw new InvalidOperationException();
    }

    protected override string? Read()
    {
        byte[] envelope;
        try { envelope = File.ReadAllBytes(FilePath); }
        catch (FileNotFoundException) { return null; }
        if (envelope.Length <= NonceLength + TagBits / 8) throw new InvalidDataException();
        using var store = OpenStore();
        using var key = store.GetKey(Alias, null) ?? throw new InvalidDataException();
        using var parameters = new GCMParameterSpec(TagBits, envelope, 0, NonceLength);
        using var cipher = Cipher.GetInstance(Algorithm) ?? throw new InvalidOperationException();
        cipher.Init(CipherMode.DecryptMode, key, parameters);
        cipher.UpdateAAD(Purpose);
        var clear = cipher.DoFinal(envelope, NonceLength, envelope.Length - NonceLength) ?? throw new InvalidDataException();
        try { return Encoding.UTF8.GetString(clear); }
        finally { Array.Clear(clear); }
    }

    protected override void Write(string data)
    {
        using var store = OpenStore();
        using var key = store.GetKey(Alias, null) ?? GenerateKey();
        using var cipher = Cipher.GetInstance(Algorithm) ?? throw new InvalidOperationException();
        cipher.Init(CipherMode.EncryptMode, key);
        cipher.UpdateAAD(Purpose);
        var iv = cipher.GetIV();
        if (iv?.Length != NonceLength) throw new InvalidDataException();
        var clear = Encoding.UTF8.GetBytes(data);
        var path = FilePath;
        var temp = path + ".tmp";
        try
        {
            var encrypted = cipher.DoFinal(clear) ?? throw new InvalidOperationException();
            using (var file = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None))
            {
                file.Write(iv);
                file.Write(encrypted);
                file.Flush(flushToDisk: true);
            }
            File.Move(temp, path, overwrite: true);
        }
        finally
        {
            Array.Clear(clear);
            File.Delete(temp);
        }
    }

    protected override void Delete()
    {
        var path = FilePath;
        File.Delete(path);
        File.Delete(path + ".tmp");
        using var store = OpenStore();
        if (store.ContainsAlias(Alias)) store.DeleteEntry(Alias);
    }
}
