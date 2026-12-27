package app.glassfm.feature.viewer.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.exifinterface.media.ExifInterface
import app.glassfm.feature.viewer.AnimatedPainter
import app.glassfm.feature.viewer.ImageContent
import app.glassfm.feature.viewer.RasterBudget
import app.glassfm.feature.viewer.openForRendering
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
import kotlin.math.max
import kotlin.math.roundToInt

/** Закрытие декодера не задерживает переход на следующий файл. */
internal val decoderCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Снимок на странице и то, что надо закрыть, уходя с неё (декодер областей). */
internal class LoadedImage(val content: ImageContent, private val onClose: () -> Unit) : Closeable {
    override fun close() = onClose()
}

/**
 * Загрузка снимка для показа: основа — ImageDecoder с прореживанием до размера экрана
 * (поворот по EXIF он делает сам; HEIF, AVIF, анимированные GIF и WebP — тоже), детали при
 * масштабе — BitmapRegionDecoder из оригинала в полном разрешении.
 */
internal object Images {
    private val budget = RasterBudget(Runtime.getRuntime().maxMemory())

    /** [screenLong] — длинная сторона экрана в пикселях: основа не крупнее, чем нужно для показа целиком. */
    suspend fun load(path: String, screenLong: Int): LoadedImage = openForRendering {
        val file = File(path)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val orientation = runCatching { ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val transposed = orientation in TRANSPOSED
        var rawW = bounds.outWidth
        var rawH = bounds.outHeight

        val drawable = try {
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                if (rawW <= 0 || rawH <= 0) {
                    // BitmapFactory не знает формат (AVIF на старых, HEIF без поддержки) — размер от ImageDecoder.
                    rawW = if (transposed) info.size.height else info.size.width
                    rawH = if (transposed) info.size.width else info.size.height
                }
                // Прореживание степенью двойки — одинаково по обеим осям, как бы ни был повёрнут снимок.
                val long = max(rawW, rawH)
                val sample = budget.sample(rawW, rawH, long, screenLong.coerceIn(1, 8192) * 3 / 4)
                if (sample > 1) decoder.setTargetSampleSize(sample)
                decoder.setOnPartialImageListener { true } // обрезанный файл — показать, что есть
            }
        } catch (e: OutOfMemoryError) {
            throw IOException("Не хватило памяти для изображения — закройте другие файлы и повторите", e)
        } catch (e: ImageDecoder.DecodeException) {
            throw IOException("Не удалось прочитать изображение — файл повреждён или формат не поддерживается", e)
        }
        val width = if (transposed) rawH else rawW
        val height = if (transposed) rawW else rawH

        val painter: Painter = when (drawable) {
            is BitmapDrawable -> BitmapPainter(drawable.bitmap.asImageBitmap())
            else -> DrawablePainter(drawable)
        }
        // Области из оригинала — для форматов, которые умеет BitmapRegionDecoder, и не для анимации.
        val regions = if (drawable is AnimatedImageDrawable) null else runCatching { regionDecoder(path) }.getOrNull()
        val lock = Mutex()
        val detail: (suspend (Rect, Int) -> ImageBitmap?)? = regions?.let { decoder ->
            { region: Rect, widthPx: Int ->
                lock.withLock {
                    withContext(Dispatchers.IO) {
                        if (decoder.isRecycled) null else runCatching { decodeRegion(decoder, region, widthPx, width, height, rawW, rawH, orientation) }.getOrNull()
                    }
                }
            }
        }
        LoadedImage(ImageContent(painter, max(1, width), max(1, height), detail)) {
            (painter as? DrawablePainter)?.close()
            regions?.let { r -> decoderCleanup.launch { lock.withLock { runCatching { r.recycle() } } } }
        }
    }

    private fun regionDecoder(path: String): BitmapRegionDecoder =
        if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(path) else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(path, false)

    /**
     * Область [region] (доли повёрнутого снимка) → прямоугольник в пикселях файла (до поворота),
     * прореживание под [widthPx], затем поворот/отражение плитки, как у всего снимка.
     */
    private fun decodeRegion(
        decoder: BitmapRegionDecoder,
        region: Rect,
        widthPx: Int,
        width: Int,
        height: Int,
        rawW: Int,
        rawH: Int,
        orientation: Int,
    ): ImageBitmap? {
        val oriented = RectF(region.left * width, region.top * height, region.right * width, region.bottom * height)
        val toOriented = orientationMatrix(orientation, rawW.toFloat(), rawH.toFloat())
        val back = Matrix().also { toOriented.invert(it) }
        val raw = RectF(oriented).also { back.mapRect(it) }
        val rect = android.graphics.Rect(
            raw.left.roundToInt().coerceIn(0, rawW), raw.top.roundToInt().coerceIn(0, rawH),
            raw.right.roundToInt().coerceIn(0, rawW), raw.bottom.roundToInt().coerceIn(0, rawH),
        )
        if (rect.width() <= 0 || rect.height() <= 0) return null
        if (widthPx <= 0) return null
        val sample = budget.sample(rect.width(), rect.height(), oriented.width().toInt(), widthPx)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val tile = decoder.decodeRegion(rect, options) ?: return null
        if (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED) return tile.asImageBitmap()
        // Тот же поворот, что у снимка, — без сдвига (плитка поворачивается вокруг себя).
        val turn = orientationMatrix(orientation, tile.width.toFloat(), tile.height.toFloat())
        val turned = Bitmap.createBitmap(tile, 0, 0, tile.width, tile.height, turn, true)
        if (turned !== tile) tile.recycle()
        return turned.asImageBitmap()
    }

    private val TRANSPOSED = setOf(
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_TRANSVERSE, ExifInterface.ORIENTATION_ROTATE_270,
    )

    /** Пиксели файла (w×h) → как снимок выглядит (EXIF 1–8). */
    fun orientationMatrix(orientation: Int, w: Float, h: Float): Matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> { postScale(-1f, 1f); postTranslate(w, 0f) }
            ExifInterface.ORIENTATION_ROTATE_180 -> { postRotate(180f); postTranslate(w, h) }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { postScale(1f, -1f); postTranslate(0f, h) }
            ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> { postRotate(90f); postTranslate(h, 0f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(-90f); postScale(-1f, 1f); postTranslate(h, w) }
            ExifInterface.ORIENTATION_ROTATE_270 -> { postRotate(-90f); postTranslate(0f, w) }
        }
    }
}

/**
 * Drawable в Compose: анимированные GIF/WebP (AnimatedImageDrawable) сами просят перерисовку
 * каждого кадра — счётчик кадров в состоянии заставляет Compose перерисовать.
 */
internal class DrawablePainter(private val drawable: Drawable) : Painter(), AnimatedPainter, Drawable.Callback, Closeable {
    private var frame by mutableIntStateOf(0)
    private val main = Handler(Looper.getMainLooper())

    init {
        // Drawable хранит callback слабо. Во время показа сам Painter удерживается экраном.
        drawable.callback = this
    }

    override fun start() {
        (drawable as? Animatable)?.start()
    }

    override fun stop() {
        (drawable as? Animatable)?.stop()
        main.removeCallbacksAndMessages(drawable)
    }

    override fun close() {
        main.post {
            stop()
            drawable.callback = null
        }
    }

    override fun invalidateDrawable(who: Drawable) {
        frame++
    }

    override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
        main.postAtTime(what, who, `when`)
    }

    override fun unscheduleDrawable(who: Drawable, what: Runnable) {
        main.removeCallbacks(what, who)
    }

    override val intrinsicSize: Size
        get() = Size(drawable.intrinsicWidth.toFloat().coerceAtLeast(1f), drawable.intrinsicHeight.toFloat().coerceAtLeast(1f))

    override fun DrawScope.onDraw() {
        // Чтение счётчика подписывает рисование на новые кадры анимации.
        if (frame < 0) return
        drawIntoCanvas { canvas ->
            drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
            drawable.draw(canvas.nativeCanvas)
        }
    }
}
