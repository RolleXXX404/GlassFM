package app.glassfm.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Миниатюры: снимки (с учётом поворота EXIF — его делает ThumbnailUtils), кадр видео,
 * обложка аудио, значок APK, первая страница PDF. Кэш в памяти — восьмая часть кучи;
 * неудачи тоже запоминаются, чтобы прокрутка не дёргала одни и те же файлы.
 */
class ThumbnailLoader(private val context: Context) : Thumbnails {
    private val cache = ThumbnailCache<Bitmap>(Runtime.getRuntime().maxMemory() / 8) { it.allocationByteCount.toLong() }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(4)

    fun onChange(folder: String, name: String?) {
        if (name == null) cache.invalidateTree(folder) else cache.invalidate(Paths.join(folder, name))
    }

    override fun observe(item: FileItem, sizePx: Int): Flow<ImageBitmap?> {
        if (sizePx <= 0 || item.isDirectory || Paths.isRemote(item.path) || ArchivePaths.split(item.path) != null) return flowOf(null)
        // Android/data и obb java.io не читает — миниатюры там не строим.
        if ("/Android/data/" in item.path || "/Android/obb/" in item.path || !hasThumbnail(item)) return flowOf(null)
        val key = ThumbnailKey(item.path, item.modifiedMs, item.sizeBytes, sizePx)
        return cache.observe(key) {
            withContext(io) {
                val signal = CancellationSignal()
                try {
                    cancellableRead(signal::cancel) { create(item, sizePx, signal) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: OutOfMemoryError) {
                    cache.trim()
                    null
                } catch (_: Exception) {
                    null
                }
            }
        }.map { it?.asImageBitmap() }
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
