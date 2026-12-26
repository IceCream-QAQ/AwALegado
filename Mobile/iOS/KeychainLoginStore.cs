using System;
using System.Text;
using Foundation;
using Legado;
using Security;

namespace AwALegado.Mobile;

internal sealed class KeychainLoginStore : LoginStore
{
    private static SecRecord Query() => new(SecKind.GenericPassword)
    {
        Service = "io.github.icecream-qaq.awalegado",
        Account = Slot
    };

    private static void Check(SecStatusCode status)
    {
        if (status != SecStatusCode.Success) throw new InvalidOperationException("Keychain operation failed.");
    }

    protected override string? Read()
    {
        using var query = Query();
        using var value = SecKeyChain.QueryAsData(query, false, out var status);
        if (status == SecStatusCode.ItemNotFound) return null;
        Check(status);
        return Encoding.UTF8.GetString(value?.ToArray() ?? throw new InvalidOperationException());
    }

    protected override void Write(string data)
    {
        using var query = Query();
        using var value = NSData.FromString(data, NSStringEncoding.UTF8);
        using var attributes = new SecRecord
        {
            ValueData = value,
            Accessible = SecAccessible.WhenUnlockedThisDeviceOnly
        };
        var status = SecKeyChain.Update(query, attributes);
        if (status == SecStatusCode.ItemNotFound)
        {
            query.ValueData = value;
            query.Accessible = SecAccessible.WhenUnlockedThisDeviceOnly;
            status = SecKeyChain.Add(query);
        }
        Check(status);
    }

    protected override void Delete()
    {
        using var query = Query();
        var status = SecKeyChain.Remove(query);
        if (status != SecStatusCode.ItemNotFound) Check(status);
    }
}
