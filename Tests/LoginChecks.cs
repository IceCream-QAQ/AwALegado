using Legado;

internal static class LoginChecks
{
    private sealed class Vault : LoginStore
    {
        public string? Data;
        public bool DropChanges;
        public bool Locked;
        protected override string? Read() => Locked ? throw new IOException() : Data;
        protected override void Write(string data) { if (!DropChanges) Data = data; }
        protected override void Delete() { if (!DropChanges) Data = null; }
    }

    public static async Task Run()
    {
        const string address = "https://example.invalid/books/";
        var vault = new Vault();
        static void Check(bool condition)
        {
            if (!condition) throw new InvalidOperationException("Login storage check failed");
        }
        async Task<SavedConnection?> Load(bool expected = true)
        {
            var result = new TaskCompletionSource<(SavedConnection? Saved, bool Ok)>(TaskCreationOptions.RunContinuationsAsynchronously);
            vault.Load(action => action(), (saved, ok) => result.SetResult((saved, ok)));
            var got = await result.Task.WaitAsync(TimeSpan.FromSeconds(3));
            Check(got.Ok == expected);
            return got.Saved;
        }
        async Task Change(string? value, bool expected = true)
        {
            var result = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            vault.Change(address, value, action => action(), result.SetResult);
            Check(await result.Task.WaitAsync(TimeSpan.FromSeconds(3)) == expected);
        }

        Check(await Load() == null);
        vault.Data = address + "\nlgd_test";
        Check(await Load() is { Address: address, IsAccount: false, Credential: "lgd_test" });
        await Change("jwt:session");
        Check(vault.Data == address + "\njwt:session");
        Check(await Load() is { Address: address, IsAccount: true, Credential: "session" });
        await Change("lgd_replacement");
        Check(await Load() is { IsAccount: false, Credential: "lgd_replacement" });
        await Change("password", false);
        await Change("jwt:", false);
        await Change("lgd_invalid\nextra", false);
        vault.Locked = true;
        Check(await Load(false) == null);
        vault.Locked = false;
        vault.DropChanges = true;
        await Change("jwt:ignored", false);
        await Change(null, false);
        Check(await Load() is { Credential: "lgd_replacement" });
        vault.DropChanges = false;
        await Change(null);
        Check(await Load() == null);
        vault.Data = "malformed";
        Check(await Load(false) == null);
        await Change(null);
        Console.WriteLine("PASS remembered connections, legacy keys, replacement, failed reads/writes and removal");
    }
}
