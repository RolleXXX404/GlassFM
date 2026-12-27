package app.glassfm.feature.viewer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class RasterSize(val width: Int, val height: Int)

/** Общий бюджет на кэш PDF. Даже длинная узкая страница занимает не более половины кэша. */
internal class RasterBudget(heapBytes: Long) {
    val pdfBytes = (heapBytes / 8).coerceIn(2L shl 20, 64L shl 20).toInt()
    private val photoPixels = (heapBytes / 32).coerceIn(512L * 1024, 12L shl 20)

    fun pdf(pageWidth: Int, pageHeight: Int, requested: Int): RasterSize {
        require(pageWidth > 0 && pageHeight > 0)
        val aspect = pageHeight.toDouble() / pageWidth
        val pixels = pdfBytes / 8
        val limit = min(sqrt(pixels / aspect), 4096.0 / aspect)
        val w = min(requested.coerceIn(64, 2400), limit.toInt()).coerceAtLeast(1)
        val h = (w * aspect).roundToInt().coerceIn(1, min(4096, pixels / w))
        return RasterSize(w, h)
    }

    /** Степень двойки без переполнения при удвоении и деления на ноль. */
    fun sample(width: Int, height: Int, sourceSide: Int, targetSide: Int): Int {
        val scale = sourceSide.coerceAtLeast(1) / targetSide.coerceAtLeast(1)
        var sample = Integer.highestOneBit(scale.coerceAtLeast(1))
        while (sample < (1 shl 30)) {
            val w = (width.coerceAtLeast(1).toLong() + sample - 1) / sample
            val h = (height.coerceAtLeast(1).toLong() + sample - 1) / sample
            if (w * h <= photoPixels && w <= 8192 && h <= 8192) break
            sample *= 2
        }
        return sample
    }
}

/** При отмене на обратном переходе с IO вызывающий код не получит ресурс.
 * До успешной передачи закрываем его здесь. */
internal suspend fun <T : Closeable> openForRendering(create: suspend CoroutineScope.() -> T): T {
    var pending: T? = null
    try {
        val result = withContext(Dispatchers.IO) { create().also { pending = it } }
        currentCoroutineContext().ensureActive()
        pending = null
        return result
    } catch (e: Throwable) {
        try {
            pending?.close()
        } catch (closeFailure: Exception) {
            e.addSuppressed(closeFailure)
        }
        throw e
    }
}
