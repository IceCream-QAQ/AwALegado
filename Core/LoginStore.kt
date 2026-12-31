package Legado

import System.Action
import System.Exception
import System.IO.IOException
import System.IO.InvalidDataException

// Deliberately not a data class: toString must not expose credentials.
class SavedConnection internal constructor(data: String) {
    companion object {
        fun Create(address: String, credential: String) = SavedConnection(address.trim() + "\n" + credential)
    }

    internal fun encoded() = Address + "\n" + (if (IsAccount) "jwt:" else "") + Credential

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

    // One validated record remains byte-for-byte compatible with v1. A
    // credential and its address cannot contain LF, including in legacy data.
    private fun parse(value: String?): List<SavedConnection> {
        if (value == null) return emptyList()
        val parts = value.split('\n')
        if (parts.size % 2 != 0) throw InvalidDataException()
        val result = mutableListOf<SavedConnection>()
        for (i in parts.indices step 2) result.add(SavedConnection(parts[i] + "\n" + parts[i + 1]))
        return result
    }

    fun Load(post: (Action) -> Unit, done: (List<SavedConnection>, Boolean) -> Unit) {
        backgroundTask {
            try {
                val saved = parse(Read())
                post { done(saved, true) }
            } catch (_: Exception) { post { done(emptyList(), false) } }
        }
    }

    fun Save(items: List<SavedConnection>, post: (Action) -> Unit, done: (Boolean) -> Unit) {
        backgroundTask {
            val ok = try {
                val value = if (items.isEmpty()) null else items.joinToString("\n") { it.encoded() }
                if (value == null) Delete() else Write(value)
                if (Read() != value) throw IOException()
                true
            } catch (_: Exception) { false }
            post { done(ok) }
        }
    }
}
