package com.aphrodite.core.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Metadata queried from a Storage Access Framework content URI. */
data class ImportedFileMeta(
    val displayName: String?,
    val mimeType: String?,
    val sizeBytes: Long?,
)

/** Shared Android ContentResolver utilities for importing user files into app-private storage. */
object MediaImportHelper {

    fun inspect(context: Context, uri: Uri): ImportedFileMeta {
        var name: String? = null
        var size: Long? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        return ImportedFileMeta(displayName = name, mimeType = mime, sizeBytes = size)
    }

    /** Copies [uri] into a subdirectory of [Context.getFilesDir] and returns the local file. */
    suspend fun copyToStorage(
        context: Context,
        uri: Uri,
        subdir: String = "imports",
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val meta = inspect(context, uri)
            val safeName = (meta.displayName ?: "file-${UUID.randomUUID()}")
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val dir = File(context.filesDir, subdir).apply { mkdirs() }
            val target = File(dir, "${System.currentTimeMillis()}_$safeName")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            } ?: error("Could not open the selected file.")
            target
        }
    }
}
