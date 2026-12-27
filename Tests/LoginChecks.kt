package tests

import Legado.*
import System.IO.IOException
import System.TimeSpan
import System.Threading.Tasks.*

private class Vault : LoginStore() {
    var data: String? = null
    var dropChanges = false
    var locked = false
    override fun Read(): String? = if (locked) throw IOException() else data
    override fun Write(data: String) { if (!dropChanges) this.data = data }
    override fun Delete() { if (!dropChanges) data = null }
}

private const val address = "https://example.invalid/books/"

private suspend fun Vault.load(expected: Boolean = true): SavedConnection? {
    val result = TaskCompletionSource1<Boolean>(TaskCreationOptions.RunContinuationsAsynchronously)
    var saved: SavedConnection? = null
    Load({ it() }, { value, ok -> saved = value; result.SetResult(ok) })
    check(result.Task.WaitAsync(TimeSpan.FromSeconds(3.0)).await() == expected)
    return saved
}

private suspend fun Vault.change(value: String?, expected: Boolean = true) {
    val result = TaskCompletionSource1<Boolean>(TaskCreationOptions.RunContinuationsAsynchronously)
    Change(address, value, { it() }, { result.SetResult(it) })
    check(result.Task.WaitAsync(TimeSpan.FromSeconds(3.0)).await() == expected)
}

internal suspend fun logins() {
    val vault = Vault()
    check(vault.load() == null)
    vault.data = address + "\nlgd_test"
    val legacy = checkNotNull(vault.load())
    check(legacy.Address == address && !legacy.IsAccount && legacy.Credential == "lgd_test")
    vault.change("jwt:session")
    check(vault.data == address + "\njwt:session")
    val session = checkNotNull(vault.load())
    check(session.Address == address && session.IsAccount && session.Credential == "session")
    vault.change("lgd_replacement")
    val replaced = checkNotNull(vault.load())
    check(!replaced.IsAccount && replaced.Credential == "lgd_replacement")
    vault.change("password", false)
    vault.change("jwt:", false)
    vault.change("lgd_invalid\nextra", false)
    vault.locked = true
    check(vault.load(false) == null)
    vault.locked = false
    vault.dropChanges = true
    vault.change("jwt:ignored", false)
    vault.change(null, false)
    check(vault.load()?.Credential == "lgd_replacement")
    vault.dropChanges = false
    vault.change(null)
    check(vault.load() == null)
    vault.data = "malformed"
    check(vault.load(false) == null)
    vault.change(null)
    println("PASS remembered connections, legacy keys, replacement, failed reads/writes and removal")
}
