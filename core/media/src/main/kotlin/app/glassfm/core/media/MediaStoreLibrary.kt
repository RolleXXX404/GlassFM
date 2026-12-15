package app.glassfm.core.media

import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import app.glassfm.core.fs.MediaLibrary
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * «Недавние» и подборки по типу — из индекса MediaStore: мгновенно, без обхода хранилища.
 * Скрытые папки (с точкой: корзина, .thumbnails) не попадают.
 */
class MediaStoreLibrary(private val context: Context) : MediaLibrary {
    private val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    @Suppress("DEPRECATION")
    private val dataColumn = MediaStore.MediaColumns.DATA

    override suspend fun recent(limit: Int): List<FileItem> =
        query("${MediaStore.MediaColumns.MIME_TYPE} IS NOT NULL AND $dataColumn NOT LIKE '%/.%'", emptyArray(), limit)

    override suspend fun category(category: FileCategory, limit: Int): List<FileItem> {
        if (category.extensions.isEmpty()) return emptyList()
        val byName = category.extensions.joinToString(" OR ") { "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?" }
        return query("($byName) AND $dataColumn NOT LIKE '%/.%'", category.extensions.map { "%.$it" }.toTypedArray(), limit)
    }

    private suspend fun query(selection: String, args: Array<String>, limit: Int): List<FileItem> = withContext(Dispatchers.IO) {
        val projection = arrayOf(dataColumn, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        val queryArgs = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val out = ArrayList<FileItem>()
        context.contentResolver.query(uri, projection, queryArgs, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0) ?: continue
                val name = c.getString(1) ?: path.substringAfterLast('/')
                // Индекс бывает старше диска: удалённое не показываем.
                if (!File(path).exists()) continue
                out += FileItem(path, name, isDirectory = false, sizeBytes = c.getLong(2), modifiedMs = c.getLong(3) * 1000)
            }
        }
        out
    }
}
