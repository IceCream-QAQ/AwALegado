package awalegado.mobile

import Android.App.Activity
import Android.App.DownloadManager
import Android.Content.ContentValues
import Android.Content.Intent
import Android.Provider.MediaStore
import AwAUI.Platform.FilePickerFileType
import AwAUI.Platform.FilePickerOptions
import AwAUI.Platform.StorageProvider
import System.IO.*
import System.OperatingSystem
import System.Threading.CancellationToken
import System.Threading.Tasks.*
import awalegado.UpdateDestination

private const val apkType = "application/vnd.android.package-archive"

// The app only exports a verified APK. It does not request permission to
// install packages or to read the user's entire shared storage.
internal class AndroidUpdateDestination(private val activity: Activity) : UpdateDestination {
    override val StagingFolder get() = activity.CacheDir?.AbsolutePath ?: throw IOException()

    override suspend fun Publish(file: String, files: StorageProvider, token: CancellationToken): String? {
        token.ThrowIfCancellationRequested()
        val name = checkNotNull(Path.GetFileName(file))
        if (OperatingSystem.IsAndroidVersionAtLeast(29)) {
            val resolver = activity.ContentResolver ?: throw IOException()
            val collection = MediaStore.Downloads.GetContentUri("external_primary")
            val values = ContentValues()
            try {
                values.Put("_display_name", name)
                values.Put("mime_type", apkType)
                values.Put("is_pending", 1)
                val uri = resolver.Insert(collection, values) ?: throw IOException()
                var done = false
                try {
                    copy(file, resolver.OpenOutputStream(uri) ?: throw IOException(), token)
                    values.Clear()
                    values.Put("is_pending", 0)
                    if (resolver.Update(uri, values, null, null) != 1) throw IOException()
                    done = true
                } finally {
                    if (!done) resolver.Delete(uri, null, null)
                }
            } finally { values.Dispose() }
            return name
        }

        // API 24–28 have no scoped Downloads collection. Use the system
        // document picker and the temporary write grant for that one file.
        val options = FilePickerOptions()
        options.Title = "保存更新安装包"
        options.SuggestedFileName = name
        val type = FilePickerFileType("Android 安装包")
        type.Patterns.Add("*.apk")
        type.MimeTypes.Add(apkType)
        options.FileTypes.Add(type)
        val selected = files.SaveFileAsync(options).await() ?: return null
        token.ThrowIfCancellationRequested()
        copy(file, selected.OpenWriteAsync().await(), token)
        return selected.Name
    }

    private suspend fun copy(file: String, output: Stream, token: CancellationToken) {
        try {
            val input = File.OpenRead(file)
            try { input.CopyToAsync(output, 65536, token).await() } finally { input.Dispose() }
        } finally { output.Dispose() }
    }

    override fun Reveal(): Boolean = try {
        activity.StartActivity(Intent(DownloadManager.ActionViewDownloads))
        true
    } catch (_: System.Exception) { false }
}
