package awalegado.mobile

import Foundation.NSData
import Foundation.NSStringEncoding
import Legado.LoginStore
import Security.*
import System.IDisposable
import System.Text.Encoding
import kotlin.clr.byref

private inline fun <T : IDisposable, R> T.scoped(block: (T) -> R): R {
    try { return block(this) } finally { Dispose() }
}

internal class KeychainLoginStore : LoginStore() {
    private fun query() = SecRecord(SecKind.GenericPassword).apply {
        Service = "io.github.icecream-qaq.awalegado"
        Account = Slot
    }

    private fun checkStatus(status: SecStatusCode) {
        check(status == SecStatusCode.Success) { "Keychain operation failed." }
    }

    override fun Read(): String? = query().scoped { record ->
        var status = SecStatusCode.Success
        val value = SecKeyChain.QueryAsData(record, false, byref(status))
        try {
            if (status == SecStatusCode.ItemNotFound) null
            else {
                checkStatus(status)
                Encoding.UTF8.GetString(checkNotNull(value?.ToArray()))
            }
        } finally { value?.Dispose() }
    }

    override fun Write(data: String) {
        query().scoped { record ->
            checkNotNull(NSData.FromString(data, NSStringEncoding.UTF8)).scoped { value ->
                SecRecord().scoped { attributes ->
                    attributes.ValueData = value
                    attributes.Accessible = SecAccessible.WhenUnlockedThisDeviceOnly
                    var status = SecKeyChain.Update(record, attributes)
                    if (status == SecStatusCode.ItemNotFound) {
                        record.ValueData = value
                        record.Accessible = SecAccessible.WhenUnlockedThisDeviceOnly
                        status = SecKeyChain.Add(record)
                    }
                    checkStatus(status)
                }
            }
        }
    }

    override fun Delete() {
        query().scoped {
            val status = SecKeyChain.Remove(it)
            if (status != SecStatusCode.ItemNotFound) checkStatus(status)
        }
    }
}
