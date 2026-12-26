using AwAUI.Platform;

namespace Legado.Verification;

// Keep the existing desktop providers and their application namespaces.
public sealed class PlatformLoginStore(SecureStorage storage) : LoginStore
{
    public override bool IsSupported => storage.IsSupported;
    protected override string? Read() => storage.GetAsync(Slot).GetAwaiter().GetResult();
    protected override void Write(string data) => storage.SetAsync(Slot, data).GetAwaiter().GetResult();
    protected override void Delete() => storage.RemoveAsync(Slot).GetAwaiter().GetResult();
}
