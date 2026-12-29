package awalegado.mobile

import Android.Database.Sqlite.SQLiteDatabase
import Android.Database.Sqlite.SQLiteDoneException
import Legado.ReaderStorage
import System.IO.IOException
import System.IO.Path

// Android exposes SQLite through the framework. Its private libsqlite.so is
// not an NDK API, so use the managed platform bindings here.
internal class AndroidLibraryStorage(folder: String) : ReaderStorage(folder) {
    private fun open(): SQLiteDatabase {
        val database = SQLiteDatabase.OpenOrCreateDatabase(Path.Combine(Folder, "library.sqlite3"), null)
            ?: throw IOException()
        try { database.ExecSQL(ReaderStorage.Create) }
        catch (ex: System.Exception) { database.Close(); throw ex }
        return database
    }

    override fun Read(key: String): String? {
        val db = open()
        try {
            // Avoid the CursorWindow row-size limit for large notebooks.
            val stmt = db.CompileStatement(ReaderStorage.Select) ?: throw IOException()
            try {
                stmt.BindString(1, key)
                return stmt.SimpleQueryForString()
            } catch (_: SQLiteDoneException) { return null }
            finally { stmt.Close() }
        } finally { db.Close() }
    }

    override fun Write(key: String, data: String) {
        val db = open()
        try {
            val stmt = db.CompileStatement(ReaderStorage.Replace) ?: throw IOException()
            try {
                stmt.BindString(1, key)
                stmt.BindString(2, data)
                stmt.Execute()
            } finally { stmt.Close() }
        } finally { db.Close() }
    }
}
