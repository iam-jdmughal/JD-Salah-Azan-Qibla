package com.jdsalah.azanqibla.azan

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Realtime file logging, the JDCut pattern: every major operation appends one
 * timestamped line to `jdsalah_log.txt` in the public Download folder, so any
 * issue can be traced afterwards from the shared log alone.
 *
 * Writes go through MediaStore (Android 10+, no permission needed for the
 * app's own file); older systems fall back to the app-specific Download dir.
 * Logging must never break the feature it observes, so nothing here throws.
 */
object AzanLog {
    private const val TAG = "AzanLog"
    private const val FILE_NAME = "jdsalah_log.txt"
    private const val MAX_BYTES = 2_000_000L

    private val lock = Any()

    @Volatile private var mediaUri: Uri? = null
    @Volatile private var fallbackFile: File? = null
    @Volatile private var resolved = false

    fun log(context: Context, tag: String, message: String) {
        Log.d(tag, message)
        synchronized(lock) {
            try {
                val line = "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} [$tag] $message\n"
                val appContext = context.applicationContext
                resolve(appContext)
                val uri = mediaUri
                if (uri != null) {
                    appContext.contentResolver.openOutputStream(uri, "wa")?.use { out ->
                        out.write(line.toByteArray(Charsets.UTF_8))
                    }
                } else {
                    fallbackFile?.appendText(line)
                }
            } catch (e: Exception) {
                Log.e(TAG, "log write failed", e)
            }
        }
    }

    private fun resolve(context: Context) {
        if (resolved) return
        resolved = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                mediaUri = findOrCreateMediaFile(context)
            } catch (e: Exception) {
                Log.e(TAG, "MediaStore resolve failed", e)
            }
        }
        if (mediaUri == null) {
            try {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                if (dir != null) {
                    if (!dir.exists()) dir.mkdirs()
                    fallbackFile = File(dir, FILE_NAME)
                }
            } catch (e: Exception) {
                Log.e(TAG, "fallback resolve failed", e)
            }
        }
    }

    private fun findOrCreateMediaFile(context: Context): Uri? {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val relativePath = Environment.DIRECTORY_DOWNLOADS + "/"
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        resolver.query(collection, projection, selection, arrayOf(FILE_NAME, relativePath), null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val existing = ContentUris.withAppendedId(collection, cursor.getLong(0))
                if (cursor.getLong(1) <= MAX_BYTES) return existing
                // Too big to stay readable: start a fresh file
                resolver.delete(existing, null, null)
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
        }
        return resolver.insert(collection, values)
    }
}
