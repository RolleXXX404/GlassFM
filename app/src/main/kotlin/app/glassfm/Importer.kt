package app.glassfm

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.IncomingFile
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

/** «Поделиться → Glass FM»: обращаемся к провайдеру только после выбора места сохранения. */
class Importer(private val context: Context, private val ops: FileOperations) {
    private fun source(uri: Uri): IncomingFile? {
        val authority = IncomingFile.externalProvider(uri.scheme, uri.authority, context.packageName) ?: return null
        // Наш FileProvider не должен читать наши же закрытые данные по поручению другого приложения.
        val owner = context.packageManager.resolveContentProvider(authority, 0)?.packageName
        if (owner == context.packageName) return null
        val resolver = context.contentResolver
        var name: String? = null
        var size: Long? = null
        try {
            val projection = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val n = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0 && !cursor.isNull(n)) name = cursor.getString(n)
                    if (s >= 0 && !cursor.isNull(s)) size = cursor.getLong(s)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Некоторые приложения предоставляют поток без метаданных.
        }
        val label = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "файл"
        return IncomingFile(label, size) {
            resolver.openInputStream(uri) ?: throw IOException("Не удалось открыть присланный файл")
        }
    }

    suspend fun import(uris: List<Uri>, destDir: String, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val accepted = ArrayList<IncomingFile>(uris.size)
        val errors = ArrayList<String>()
        for ((index, uri) in uris.withIndex()) {
            ensureActive()
            try {
                val file = source(uri)
                if (file == null) errors += "Файл ${index + 1} нельзя принять из этого источника" else accepted += file
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                errors += "Не удалось проверить источник файла ${index + 1}"
            }
        }
        if (accepted.isEmpty()) return@withContext OpSummary(errors = errors)
        val result = ops.importFiles(accepted, destDir, ctl)
        if (errors.isEmpty()) result else result.copy(errors = errors + result.errors)
    }
}
