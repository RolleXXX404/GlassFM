package app.glassfm.feature.viewer.android

import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import app.glassfm.feature.viewer.PdfContent
import app.glassfm.feature.viewer.PdfImage
import app.glassfm.feature.viewer.RasterBudget
import app.glassfm.feature.viewer.openForRendering
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException

/** Один PdfRenderer может держать только одну открытую страницу. */
internal class PdfDocument private constructor(
    private val renderer: PdfRenderer,
    firstSize: Size,
) : Closeable {
    private val lock = Mutex()
    private val budget = RasterBudget(Runtime.getRuntime().maxMemory())
    private val cache = object : LruCache<Pair<Int, Int>, PdfImage>(budget.pdfBytes) {
        override fun sizeOf(key: Pair<Int, Int>, value: PdfImage): Int =
            (value.bitmap.width * value.bitmap.height * 4).coerceAtLeast(4096)
    }
    @Volatile private var closed = false

    val content = PdfContent(renderer.pageCount, firstSize, ::render)

    private suspend fun render(index: Int, widthPx: Int): PdfImage? = lock.withLock {
        if (closed) return@withLock null
        val key = index to widthPx.coerceIn(64, 2400)
        cache.get(key)?.let { return@withLock it }
        withContext(Dispatchers.IO) {
            if (closed) return@withContext null
            val rendered = try {
                renderer.openPage(index).use { page ->
                    val size = budget.pdf(page.width, page.height, key.second)
                    val bitmap = createBitmap(size.width, size.height)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    PdfImage(bitmap.asImageBitmap(), Size(page.width.toFloat(), page.height.toFloat()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                cache.evictAll()
                return@withContext null
            } catch (_: Exception) {
                return@withContext null
            }
            ensureActive()
            if (closed) return@withContext null
            cache.put(key, rendered)
            rendered
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        // Рендерер владеет дескриптором и закрывает его вместе с собой.
        decoderCleanup.launch {
            lock.withLock {
                cache.evictAll()
                runCatching { renderer.close() }
            }
        }
    }

    companion object {
        suspend fun open(path: String): PdfDocument = openForRendering {
            val fd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(fd)
            } catch (e: Throwable) {
                runCatching { fd.close() }
                when (e) {
                    is SecurityException -> throw IOException("PDF защищён паролем — откройте его в другом приложении", e)
                    is IOException -> throw IOException("Не удалось открыть PDF — файл повреждён", e)
                    else -> throw e
                }
            }
            try {
                ensureActive()
                if (renderer.pageCount == 0) throw IOException("В документе нет страниц")
                // Чтобы начать просмотр, нужна только пропорция первой страницы.
                // Остальные размеры придут вместе с картинками при прокрутке.
                val first = renderer.openPage(0).use { Size(it.width.toFloat(), it.height.toFloat()) }
                PdfDocument(renderer, first)
            } catch (e: Throwable) {
                runCatching { renderer.close() }
                throw e
            }
        }
    }
}
