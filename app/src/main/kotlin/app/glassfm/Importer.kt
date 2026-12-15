package app.glassfm

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpRun
import app.glassfm.core.fs.OpSummary
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.fs.partName
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** «Поделиться → Glass FM»: присланные файлы сохраняются в выбранную папку. */
class Importer(private val context: Context, private val resolver: VfsResolver) {
    fun names(uris: List<Uri>): List<String> = uris.map { nameOf(it) }

    private fun nameOf(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "файл"

    private fun sizeOf(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull() ?: 0L

    /**
     * Принимаем только content:// чужих приложений. file:// и content:// нашего же FileProvider
     * (он раздаёт любой путь) открывались бы с правами Glass FM: чужое приложение «поделилось» бы
     * нашими же закрытыми файлами (ключи серверов, настройки) — и человек сам сохранил бы их в общую папку.
     */
    private fun foreignContent(uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        val authority = uri.authority ?: return false
        val owner = runCatching { context.packageManager.resolveContentProvider(authority, 0)?.packageName }.getOrNull()
        return owner != context.packageName && !authority.startsWith(context.packageName)
    }

    suspend fun import(uris: List<Uri>, destDir: String, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val accepted = uris.filter { uri -> foreignContent(uri).also { ok -> if (!ok) run.error("${nameOf(uri)}: принимаются только файлы, присланные другим приложением") } }
        run.start(accepted.size.toLong(), accepted.sumOf { sizeOf(it) })
        val v = resolver.vfsFor(destDir)
        for (uri in accepted) {
            currentCoroutineContext().ensureActive()
            val raw = nameOf(uri).replace(Regex("[/\\\\:*?\"<>|\u0000]"), "_").trim().takeIf { Names.isSafeEntryName(it) } ?: "файл"
            val name = Names.unique(raw, false) { v.stat(Paths.join(destDir, it)) != null }
            val target = Paths.join(destDir, name)
            // Под скрытым именем, пока не записано целиком (как в движке).
            val part = partName(target)
            run.current(name)
            try {
                val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Не открывается")
                input.use { i ->
                    v.openWrite(part).use { o ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            run.checkpoint()
                            val n = i.read(buffer)
                            if (n < 0) break
                            o.write(buffer, 0, n)
                            run.bytes(n.toLong())
                        }
                    }
                }
                v.rename(part, target)
                run.created += target
            } catch (e: kotlinx.coroutines.CancellationException) {
                runCatching { v.delete(part) }
                throw e
            } catch (e: Exception) {
                runCatching { v.delete(part) }
                run.error("$name: ${e.humanMessage()}")
            }
            run.item()
        }
        run.summary()
    }
}
