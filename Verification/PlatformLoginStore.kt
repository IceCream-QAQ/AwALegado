package Legado.Verification

import AwAUI.Platform.SecureStorage
import Legado.LoginStore
import System.Threading.CancellationToken

// Called by LoginStore on a worker. Keep the desktop provider and slot unchanged.
class PlatformLoginStore(private val storage: SecureStorage) : LoginStore() {
    override val IsSupported get() = storage.IsSupported
    override fun Read(): String? = storage.GetAsync(Slot, CancellationToken.None).GetAwaiter().GetResult()
    override fun Write(data: String) {
        storage.SetAsync(Slot, data, CancellationToken.None).GetAwaiter().GetResult()
    }
    override fun Delete() {
        storage.RemoveAsync(Slot, CancellationToken.None).GetAwaiter().GetResult()
    }
}
