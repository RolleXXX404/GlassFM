package app.glassfm

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import app.glassfm.core.archive.ArchiveOperations
import app.glassfm.core.fs.ReadCache
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.media.Mime
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Всё, что уходит в другие приложения: открыть, поделиться, установить APK, ярлык,
 * буфер обмена. Файлы, которых java.io не видит (Android/data, архивы), сначала
 * копируются во временную папку — иначе FileProvider их не отдаст.
 */
class FileOpener(private val context: Context, private val resolver: VfsResolver, private val archives: ArchiveOperations) {
    private val cache = ReadCache(File(context.cacheDir, "open"))
    private val authority = "${context.packageName}.fileprovider"

    /** Файл, доступный java.io: сам или копия; [progress] — доля скопированного (для сети). */
    suspend fun localFile(path: String, progress: (Float) -> Unit = {}): File = resolve(path, progress).file

    /** Что отдаём: [original] — сам файл, иначе копия, и правки в ней до оригинала не дойдут. */
    private class Handout(val file: File, val original: Boolean)

    private suspend fun resolve(path: String, progress: (Float) -> Unit = {}): Handout = withContext(Dispatchers.IO) {
        ArchivePaths.split(path)?.let { (archive, inner) -> return@withContext Handout(archives.extractForOpen(archive, inner), original = false) }
        val v = resolver.vfsFor(path)
        v.localFile(path)?.takeIf { it.canRead() }?.let { return@withContext Handout(it, original = true) }
        val copy = cache.get(v, path, progress) { ensureActive() }
        Handout(copy, original = false)
    }

    suspend fun uriFor(path: String): Uri = withContext(Dispatchers.IO) {
        FileProvider.getUriForFile(context, authority, localFile(path))
    }

    suspend fun open(path: String, mime: String? = null, chooser: Boolean = false, readOnly: Boolean = false) {
        val (uri, writable) = try {
            withContext(Dispatchers.IO) {
                val handout = resolve(path)
                val uri = FileProvider.getUriForFile(context, authority, handout.file)
                uri to (handout.original && !readOnly && handout.file.canWrite())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast(e.message ?: "Не удалось открыть")
            return
        }
        val type = mime ?: Mime.of(Paths.name(path))
        // Записи архива могут прийти уже распакованными. Такую копию, как и файл
        // из корзины, открываем только для чтения, даже если локальный путь доступен.
        val grant = if (writable) Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION else Intent.FLAG_GRANT_READ_URI_PERMISSION
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(grant)
        start(if (chooser) Intent.createChooser(intent, Paths.name(path)) else intent, "Нет приложения для этого файла — попробуйте «Открыть с помощью…»")
    }

    suspend fun share(paths: List<String>) {
        if (paths.isEmpty()) return
        val uris = try {
            paths.map { uriFor(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast(e.message ?: "Не удалось отправить")
            return
        }
        val mimes = paths.map { Mime.of(Paths.name(it)) }.distinct()
        val type = mimes.singleOrNull() ?: mimes.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.clipData = ClipData.newRawUri("", uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(intent, "Отправить"), "Некому отправить")
    }

    /** Установка APK: без разрешения «Установка неизвестных приложений» — сначала в настройки. */
    suspend fun installApk(path: String) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            toast("Разрешите Glass FM устанавливать приложения и откройте APK снова")
            start(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()), "Настройка недоступна")
            return
        }
        open(path, "application/vnd.android.package-archive", readOnly = true)
    }

    fun copyText(text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Путь", text))
    }

    /** Ярлык папки на рабочем столе: открывает её в новой вкладке. */
    fun pinShortcut(path: String, label: String) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            toast("Рабочий стол не поддерживает ярлыки")
            return
        }
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(MainActivity.EXTRA_PATH, path)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val info = ShortcutInfoCompat.Builder(context, "folder:$path")
            .setShortLabel(label.take(24))
            .setLongLabel(label)
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_folder))
            .setIntent(intent)
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, info, null)
    }

    private fun start(intent: Intent, failure: String) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            toast(failure)
        } catch (e: SecurityException) {
            toast(e.message ?: failure)
        }
    }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}
