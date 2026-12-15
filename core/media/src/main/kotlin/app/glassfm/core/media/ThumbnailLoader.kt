package app.glassfm.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import app.glassfm.core.designsystem.Thumbnails
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Миниатюры: снимки (с учётом поворота EXIF — его делает ThumbnailUtils), кадр видео,
 * обложка аудио, значок APK, первая страница PDF. Кэш в памяти — восьмая часть кучи;
 * неудачи тоже запоминаются, чтобы прокрутка не дёргала одни и те же файлы.
 */
class ThumbnailLoader(private val context: Context) : Thumbnails {
    private val cache = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024
    }
    private val misses = LruCache<String, Boolean>(2000)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(4)

    override suspend fun load(item: FileItem, sizePx: Int): ImageBitmap? {
        if (item.isDirectory || Paths.isRemote(item.path) || ArchivePaths.split(item.path) != null) return null
        // Android/data и obb java.io не читает — миниатюры там не строим.
        if ("/Android/data/" in item.path || "/Android/obb/" in item.path) return null
        if (!hasThumbnail(item)) return null
        val key = "${item.path}|${item.modifiedMs}|${item.sizeBytes}|$sizePx"
        cache.get(key)?.let { return it }
        if (misses.get(key) != null) return null
        return withContext(io) {
            val signal = CancellationSignal()
            coroutineContext.job.invokeOnCompletion { if (it != null) signal.cancel() }
            val bitmap = runCatching { create(item, sizePx, signal) }.getOrNull()
            if (bitmap == null) {
                misses.put(key, true)
                null
            } else {
                bitmap.asImageBitmap().also { cache.put(key, it) }
            }
        }
    }

    private fun hasThumbnail(item: FileItem) = when (item.category) {
        FileCategory.IMAGES -> item.extension != "svg" && item.extension != "ico"
        FileCategory.VIDEO, FileCategory.AUDIO -> true
        FileCategory.APPS -> item.extension == "apk"
        FileCategory.DOCUMENTS -> item.extension == "pdf"
        else -> false
    }

    private fun create(item: FileItem, px: Int, signal: CancellationSignal): Bitmap? {
        val file = File(item.path)
        val size = Size(px, px)
        return when (item.category) {
            FileCategory.IMAGES -> ThumbnailUtils.createImageThumbnail(file, size, signal)
            FileCategory.VIDEO -> ThumbnailUtils.createVideoThumbnail(file, size, signal)
            FileCategory.AUDIO -> ThumbnailUtils.createAudioThumbnail(file, size, signal)
            FileCategory.APPS -> apkIcon(item.path, px)
            else -> pdfPage(file, px)
        }
    }

    private fun apkIcon(path: String, px: Int): Bitmap? {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(path, 0) ?: return null
        val app = info.applicationInfo ?: return null
        app.sourceDir = path
        app.publicSourceDir = path
        return app.loadIcon(pm).toBitmap(px, px)
    }

    private fun pdfPage(file: File, px: Int): Bitmap? =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                if (renderer.pageCount == 0) return null
                renderer.openPage(0).use { page ->
                    val scale = px.toFloat() / maxOf(page.width, page.height)
                    val bmp = createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1))
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
}
