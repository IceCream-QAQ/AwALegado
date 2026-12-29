package Legado

import System.Convert
import System.Environment
import System.IntPtr
import System.IO.*
import System.Runtime.InteropServices.Marshal
import System.Security.Cryptography.SHA256
import System.Text.Encoding
import System.Threading.Monitor
import kotlin.clr.byref

fun fingerprint(value: String) = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(value)))

// One atomic SQLite row per notebook, including the pending changes and
// deletion markers. No database connection or transaction spans an HTTP call.
abstract class ReaderStorage(val Folder: String) {
    companion object {
        const val Create = "CREATE TABLE IF NOT EXISTS records (id TEXT PRIMARY KEY, data TEXT NOT NULL)"
        const val Select = "SELECT data FROM records WHERE id=?"
        const val Replace = "INSERT OR REPLACE INTO records(id,data) VALUES(?,?)"
        private val gate = Any()
    }
    abstract fun Read(key: String): String?
    abstract fun Write(key: String, data: String)

    fun <T> locked(block: () -> T): T {
        Monitor.Enter(gate)
        try { return block() } finally { Monitor.Exit(gate) }
    }
}

class NativeStorage(folder: String) : ReaderStorage(folder) {
    companion object {
        fun desktop(): NativeStorage {
            val root = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData, Environment.SpecialFolderOption.Create)
            if (root.isBlank()) throw IOException()
            return NativeStorage(Path.Combine(root, "AwALegado"))
        }
    }
    private val file = Path.Combine(folder, "library.sqlite3")
    private var ready = false
    private fun ok(rc: Int) { if (rc != 0) throw IOException("SQLite $rc") }

    private fun execute(db: IntPtr, sql: String, key: String?, data: String?): String? {
        var stmt = IntPtr.Zero
        ok(Sqlite.sqlite3_prepare_v2(db, sql, -1, byref(stmt), IntPtr.Zero))
        try {
            if (key != null) ok(Sqlite.sqlite3_bind_text(stmt, 1, key, -1, IntPtr(-1)))
            if (data != null) ok(Sqlite.sqlite3_bind_text(stmt, 2, data, -1, IntPtr(-1)))
            return when (val rc = Sqlite.sqlite3_step(stmt)) {
                100 -> Marshal.PtrToStringUTF8(Sqlite.sqlite3_column_text(stmt, 0)) ?: throw IOException()
                101 -> null
                else -> throw IOException("SQLite $rc")
            }
        } finally { Sqlite.sqlite3_finalize(stmt) }
    }

    private fun query(sql: String, key: String, data: String?): String? = locked {
        var db = IntPtr.Zero
        if (!ready) Directory.CreateDirectory(Folder)
        try {
            ok(Sqlite.sqlite3_open(file, byref(db)))
            ok(Sqlite.sqlite3_busy_timeout(db, 2500))
            if (!ready) {
                execute(db, Create, null, null)
                ready = true
            }
            execute(db, sql, key, data)
        } finally { if (db != IntPtr.Zero) Sqlite.sqlite3_close(db) }
    }

    override fun Read(key: String) = query(Select, key, null)
    override fun Write(key: String, data: String) { query(Replace, key, data) }
}
