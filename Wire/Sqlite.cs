using System.Runtime.InteropServices;

namespace Legado;

// Only the native signatures live here. Android uses its platform SQLiteDatabase.
public static partial class Sqlite
{
    static Sqlite()
    {
        NativeLibrary.SetDllImportResolver(typeof(Sqlite).Assembly, (name, assembly, search) =>
            name != "sqlite3" ? 0 :
            OperatingSystem.IsWindows() ? NativeLibrary.Load("winsqlite3.dll", assembly, DllImportSearchPath.System32) :
            OperatingSystem.IsLinux() ? NativeLibrary.Load("libsqlite3.so.0") : 0);
    }

    [LibraryImport("sqlite3", StringMarshalling = StringMarshalling.Utf8)]
    public static partial int sqlite3_open(string file, out nint db);
    [LibraryImport("sqlite3")]
    public static partial int sqlite3_busy_timeout(nint db, int milliseconds);
    [LibraryImport("sqlite3", StringMarshalling = StringMarshalling.Utf8)]
    public static partial int sqlite3_prepare_v2(nint db, string sql, int bytes, out nint statement, nint tail);
    [LibraryImport("sqlite3", StringMarshalling = StringMarshalling.Utf8)]
    public static partial int sqlite3_bind_text(nint statement, int index, string text, int bytes, nint destructor);
    [LibraryImport("sqlite3")]
    public static partial int sqlite3_step(nint statement);
    [LibraryImport("sqlite3")]
    public static partial nint sqlite3_column_text(nint statement, int index);
    [LibraryImport("sqlite3")]
    public static partial int sqlite3_finalize(nint statement);
    [LibraryImport("sqlite3")]
    public static partial int sqlite3_close(nint db);
}
