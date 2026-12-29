package app.opentune.studio.export

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Copies an exported file into the public Music library.
 * API 29+ uses MediaStore (no storage permission). API 28 writes the public
 * Music directory and scans it; that path needs WRITE_EXTERNAL_STORAGE.
 */
object MediaStoreSaver {
    fun save(
        context: Context,
        file: File,
        displayName: String,
        mime: String,
        subdir: String = "OpenTune",
    ): Uri {
        require(file.isFile) { "Nothing to save: ${file.name}" }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, file, displayName, mime, subdir)
        } else {
            saveLegacy(context, file, displayName, mime, subdir)
        }
    }

    private fun saveViaMediaStore(
        context: Context,
        file: File,
        displayName: String,
        mime: String,
        subdir: String,
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$subdir")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore insert failed")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: throw IOException("MediaStore openOutputStream failed")
            val done = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
            return uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw if (e is IOException) e else IOException(e.message ?: "MediaStore save failed", e)
        }
    }

    private fun saveLegacy(
        context: Context,
        file: File,
        displayName: String,
        mime: String,
        subdir: String,
    ): Uri {
        if (context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            throw IOException("Storage permission required on Android 9")
        }
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            subdir,
        )
        if (!dir.mkdirs() && !dir.isDirectory) {
            throw IOException("Could not create ${dir.absolutePath}")
        }
        val dest = File(dir, displayName)
        file.inputStream().use { input ->
            dest.outputStream().use { input.copyTo(it) }
        }
        val latch = CountDownLatch(1)
        var scanned: Uri? = null
        MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime)) { _, uri ->
            scanned = uri
            latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        return scanned ?: Uri.fromFile(dest)
    }
}
