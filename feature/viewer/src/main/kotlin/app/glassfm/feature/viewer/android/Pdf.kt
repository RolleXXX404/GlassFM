package app.glassfm.feature.viewer.android

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.glassfm.feature.viewer.PdfContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * PDF через системный PdfRenderer: одна открытая страница за раз (он не потокобезопасен),
 * готовые картинки страниц — в небольшом кэше, чтобы прокрутка туда-обратно не перерисовывала.
 */
internal class PdfDocument private constructor(private val fd: ParcelFileDescriptor, private val renderer: PdfRenderer, private val sizes: List<Size>) : Closeable {
    private val lock = Mutex()
    private val cache = LruCache<Pair<Int, Int>, ImageBitmap>(6)
    @Volatile private var closed = false

    val content = PdfContent(sizes.size, { sizes.getOrElse(it) { Size(595f, 842f) } }) { index, width -> render(index, width) }

    private suspend fun render(index: Int, widthPx: Int): ImageBitmap? = lock.withLock {
        // Шире 2400 пикселей не рисуем: страница A4 такой ширины — уже 24 МБ памяти.
        val w = widthPx.coerceIn(64, 2400)
        cache.get(index to w)?.let { return@withLock it }
        withContext(Dispatchers.IO) {
            if (closed) return@withContext null
            runCatching {
                renderer.openPage(index).use { page ->
                    val h = (w * page.height.toFloat() / page.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE) // у страниц бывает прозрачный фон
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap.asImageBitmap()
                }
            }.getOrNull()?.also { cache.put(index to w, it) }
        }
    }

    override fun close() {
        closed = true
        // PdfRenderer нельзя закрыть посреди страницы — после текущей отрисовки, не задерживая экран.
        CLOSER.launch {
            lock.withLock {
                runCatching { renderer.close() }
                runCatching { fd.close() }
            }
        }
    }

    companion object {
        private val CLOSER = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        suspend fun open(path: String): PdfDocument = withContext(Dispatchers.IO) {
            val fd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(fd)
            } catch (e: SecurityException) {
                fd.close()
                throw IOException("PDF защищён паролем — откройте его в другом приложении", e)
            } catch (e: IOException) {
                fd.close()
                throw IOException("Не удалось открыть PDF — файл повреждён", e)
            }
            // Размеры всех страниц — сразу: по ним строится прокрутка (открыть страницу — доли миллисекунды).
            val sizes = (0 until renderer.pageCount).map { i -> renderer.openPage(i).use { Size(it.width.toFloat(), it.height.toFloat()) } }
            PdfDocument(fd, renderer, sizes)
        }
    }
}
