package app.glassfm.core.media

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import app.glassfm.core.fs.MediaDetails
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** EXIF 5–8 меняют местами ширину и высоту. Для больших панорам перемножаем в Long. */
internal fun imageDescription(width: Int, height: Int, orientation: Int, locale: Locale): String? {
    if (width <= 0 || height <= 0) return null
    val rotated = orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
    val w = if (rotated) height else width
    val h = if (rotated) width else height
    val megapixels = String.format(locale, "%.1f", w.toLong() * h / 1_000_000.0)
    return "$w × $h ($megapixels Мп)"
}

/** «Свойства → Подробно»: как вкладка «Подробно» в Проводнике. */
class MediaDetailsReader(private val context: Context) : MediaDetails {
    override suspend fun details(item: FileItem): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        if (item.isDirectory || !File(item.path).canRead()) return@withContext emptyList()
        runCatching {
            when (item.category) {
                FileCategory.IMAGES -> image(item.path)
                FileCategory.VIDEO, FileCategory.AUDIO -> media(item.path)
                FileCategory.APPS -> if (item.extension == "apk") apk(item.path) else emptyList()
                FileCategory.DOCUMENTS -> if (item.extension == "pdf") pdf(item.path) else emptyList()
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    private fun image(path: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val exif = runCatching { ExifInterface(path) }.getOrNull()
        val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            ?: ExifInterface.ORIENTATION_NORMAL
        imageDescription(opts.outWidth, opts.outHeight, orientation, Locale.getDefault())?.let { out += "Размеры" to it }
        if (exif != null) {
            val camera = listOfNotNull(exif.getAttribute(ExifInterface.TAG_MAKE), exif.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ").trim()
            if (camera.isNotEmpty()) out += "Камера" to camera
            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { out += "Снято" to it.replaceFirst(':', '.').replaceFirst(':', '.') }
            val shot = listOfNotNull(
                exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" },
                exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let { if (it < 1) "1/${(1 / it).toInt()} с" else "$it с" },
                exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO $it" },
                exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { "${it.toInt()} мм" },
            )
            if (shot.isNotEmpty()) out += "Съёмка" to shot.joinToString(" · ")
            exif.latLong?.let { out += "Место" to String.format(Locale.ROOT, "%.5f, %.5f", it[0], it[1]) }
        }
        return out
    }

    private fun media(path: String): List<Pair<String, String>> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            val out = ArrayList<Pair<String, String>>()
            fun meta(key: Int) = r.extractMetadata(key)?.takeIf { it.isNotBlank() }
            meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { out += "Длительность" to formatDuration(it) }
            val w = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if (w != null && h != null) out += "Кадр" to "$w × $h"
            meta(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { out += "Битрейт" to "${it / 1000} кбит/с" }
            meta(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { out += "Название" to it }
            meta(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { out += "Исполнитель" to it }
            meta(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { out += "Альбом" to it }
            meta(MediaMetadataRetriever.METADATA_KEY_YEAR)?.let { out += "Год" to it }
            meta(MediaMetadataRetriever.METADATA_KEY_GENRE)?.let { out += "Жанр" to it }
            meta(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { out += "Формат" to it }
            return out
        } finally {
            r.release()
        }
    }

    private fun apk(path: String): List<Pair<String, String>> {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(path, 0) ?: return listOf("Пакет" to "не читается")
        val app = info.applicationInfo
        app?.sourceDir = path
        app?.publicSourceDir = path
        val out = ArrayList<Pair<String, String>>()
        app?.loadLabel(pm)?.toString()?.let { out += "Приложение" to it }
        out += "Пакет" to info.packageName
        val code = info.longVersionCode
        out += "Версия" to "${info.versionName ?: "?"} ($code)"
        app?.let { out += "Android" to "от ${it.minSdkVersion}, цель ${it.targetSdkVersion}" }
        val installed = runCatching { pm.getPackageInfo(info.packageName, 0) }.getOrNull()
        out += "Установлено" to (installed?.let { "да, версия ${it.versionName}" } ?: "нет")
        return out
    }

    private fun pdf(path: String): List<Pair<String, String>> =
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { listOf("Страниц" to it.pageCount.toString()) }
        }
}
