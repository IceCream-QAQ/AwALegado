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

private suspend fun Vault.load(expected: Boolean = true): List<SavedConnection> {
    val result = TaskCompletionSource1<Boolean>(TaskCreationOptions.RunContinuationsAsynchronously)
    var saved = emptyList<SavedConnection>()
    Load({ it() }, { value, ok -> saved = value; result.SetResult(ok) })
    check(result.Task.WaitAsync(TimeSpan.FromSeconds(3.0)).await() == expected)
    return saved
}

private suspend fun Vault.store(values: List<SavedConnection>, expected: Boolean = true) {
    val result = TaskCompletionSource1<Boolean>(TaskCreationOptions.RunContinuationsAsynchronously)
    Save(values, { it() }, { result.SetResult(it) })
    check(result.Task.WaitAsync(TimeSpan.FromSeconds(3.0)).await() == expected)
}

internal suspend fun logins() {
    val vault = Vault()
    check(vault.load().isEmpty())
    vault.data = address + "\nlgd_test"
    val legacy = vault.load().single()
    check(legacy.Address == address && !legacy.IsAccount && legacy.Credential == "lgd_test")
    val other = SavedConnection.Create("https://other.invalid/", "jwt:session")
    vault.store(listOf(legacy, other))
    val pair = vault.load()
    check(pair.size == 2 && pair[0].Credential == "lgd_test" && pair[1].IsAccount &&
        pair[1].Address == other.Address && pair[1].Credential == "session")
    vault.store(listOf(pair[1]))
    check(vault.data == "https://other.invalid/\njwt:session")
    check(vault.load().single().IsAccount)
    for (bad in listOf("password", "jwt:", "lgd_invalid\nextra")) {
        try { SavedConnection.Create(address, bad); error("Invalid credential accepted") }
        catch (_: System.IO.InvalidDataException) { }
    }
    vault.locked = true
    check(vault.load(false).isEmpty())
    vault.locked = false
    vault.dropChanges = true
    vault.store(listOf(legacy), false)
    vault.store(emptyList(), false)
    check(vault.load().single().Credential == "session")
    vault.dropChanges = false
    vault.store(emptyList())
    check(vault.load().isEmpty())
    vault.data = "malformed"
    check(vault.load(false).isEmpty())
    vault.store(emptyList())
    println("PASS multiple remembered shelves, legacy credentials, selective removal and failed storage")
}
