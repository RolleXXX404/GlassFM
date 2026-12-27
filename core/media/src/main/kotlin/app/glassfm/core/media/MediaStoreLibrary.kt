package app.glassfm.core.media

import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import app.glassfm.core.fs.MediaLibrary
import app.glassfm.core.fs.Vfs
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.ReviewKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** «Недавние», категории и подборки используют индекс Android без обхода хранилища. */
class MediaStoreLibrary(private val context: Context, private val local: Vfs) : MediaLibrary {
    private val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    @Suppress("DEPRECATION")
    private val dataColumn = MediaStore.MediaColumns.DATA

    override suspend fun recent(limit: Int): List<FileItem> =
        query("${MediaStore.MediaColumns.MIME_TYPE} IS NOT NULL", emptyList(), limit)

    override suspend fun category(category: FileCategory, limit: Int): List<FileItem> {
        if (category.extensions.isEmpty()) return emptyList()
        val byName = category.extensions.joinToString(" OR ") { "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?" }
        return query(byName, category.extensions.map { "%.$it" }, limit) { item, _ -> item.category == category }
    }

    override suspend fun review(kind: ReviewKind, limit: Int): List<FileItem> {
        val now = System.currentTimeMillis()
        val date = MediaStore.MediaColumns.DATE_MODIFIED
        val size = MediaStore.MediaColumns.SIZE
        val before = kind.beforeMs(now)
        if (before == null) {
            return query("$size >= ?", listOf(ReviewKind.LARGE_BYTES.toString()), limit, "$size DESC") { item, folder ->
                kind.matches(item, folder, now)
            }
        }
        val roots = if (kind == ReviewKind.DOWNLOADS) listOf("Download", "Downloads") else ReviewKind.screenshotFolders
        val locations = roots.joinToString(" OR ") { "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" }
        val args = listOf(((before - 1) / 1000).toString()) + roots.map { "$it/%" }
        return query("$date > 0 AND $date <= ? AND ($locations)", args, limit, "$date ASC") { item, folder ->
            kind.matches(item, folder, now)
        }
    }

    private suspend fun query(
        selection: String,
        args: List<String>,
        limit: Int,
        order: String = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        accept: (FileItem, String) -> Boolean = { _, _ -> true },
    ): List<FileItem> = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()
        val projection = arrayOf(dataColumn, MediaStore.MediaColumns.RELATIVE_PATH)
        val queryArgs = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "($selection) AND $dataColumn NOT LIKE '%/.%'")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args.toTypedArray())
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "$order, ${android.provider.BaseColumns._ID} ASC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val signal = CancellationSignal()
        val job = currentCoroutineContext()
        cancellableRead(signal::cancel) {
            val out = ArrayList<FileItem>()
            val paths = HashSet<String>()
            context.contentResolver.query(uri, projection, queryArgs, signal)?.use { c ->
                while (out.size < limit && c.moveToNext()) {
                    job.ensureActive()
                    val path = c.getString(0) ?: continue
                    if (!path.startsWith('/') || "/." in path || path in paths) continue
                    // Одно чтение метаданных вместо exists. В индексе могут остаться
                    // удалённые файлы или прежний размер и дата после перезаписи.
                    val item = try {
                        local.stat(path)
                    } catch (_: SecurityException) {
                        null
                    } ?: continue
                    if (item.isDirectory || item.isSymlink || !accept(item, c.getString(1).orEmpty())) continue
                    paths += path
                    out += item
                }
            }
            out
        }
    }
}
