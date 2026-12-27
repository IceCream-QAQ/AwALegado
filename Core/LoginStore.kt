package Legado

import System.Action
import System.Exception
import System.IO.IOException
import System.IO.InvalidDataException

// Deliberately not a data class: toString must not expose credentials.
class SavedConnection internal constructor(data: String) {
    val Address: String
    val Credential: String
    val IsAccount: Boolean

    init {
        val split = data.indexOf('\n')
        if (split <= 0) throw InvalidDataException()
        Address = data.substring(0, split)
        WebLibrary.Normalize(Address)
        val value = data.substring(split + 1)
        IsAccount = value.startsWith("jwt:")
        Credential = if (IsAccount) value.substring(4) else value
        if (Credential.isEmpty() || !printable(Credential) ||
            (if (IsAccount) Credential.length > 16384 else !Credential.startsWith("lgd_") || Credential.length <= 4))
            throw InvalidDataException()
    }
}

abstract class LoginStore {
    companion object { const val Slot = "AwALegado.OpenAPI.v1" }
    open val IsSupported get() = true
    protected abstract fun Read(): String?
    protected abstract fun Write(data: String)
    protected abstract fun Delete()

    fun Load(post: (Action) -> Unit, done: (SavedConnection?, Boolean) -> Unit) {
        backgroundTask {
            try {
                val saved = Read()?.let { SavedConnection(it) }
                post { done(saved, true) }
            } catch (_: Exception) { post { done(null, false) } }
        }
    }

    fun Change(address: String, credential: String?, post: (Action) -> Unit, done: (Boolean) -> Unit) {
        backgroundTask {
            val ok = try {
                if (credential == null) {
                    Delete()
                    if (Read() != null) throw IOException()
                } else {
                    val value = address.trim() + "\n" + credential
                    SavedConnection(value)
                    Write(value)
                    if (Read() != value) throw IOException()
                }
                true
            } catch (_: Exception) { false }
            post { done(ok) }
        }
    }
}
