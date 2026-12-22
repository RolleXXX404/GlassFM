package app.glassfm.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import app.glassfm.core.model.FileItem

/** Миниатюры файлов. На устройстве — ThumbnailUtils и PdfRenderer, на стенде — подставные. */
fun interface Thumbnails {
    suspend fun load(item: FileItem, sizePx: Int): ImageBitmap?

    companion object {
        val None = Thumbnails { _, _ -> null }
    }
}

val LocalThumbnails = staticCompositionLocalOf { Thumbnails.None }

/** Миниатюра, загружаемая в фоне; пока её нет (или у файла её не бывает) — null. */
@Composable
fun rememberThumbnail(item: FileItem, sizePx: Int, enabled: Boolean): ImageBitmap? {
    if (!enabled || item.isDirectory || sizePx <= 0) return null
    val loader = LocalThumbnails.current
    // При повторном использовании строки предыдущий снимок не должен мигнуть до загрузки нового.
    return key(loader, item.path, item.modifiedMs, item.sizeBytes, sizePx) {
        val bitmap by produceState<ImageBitmap?>(null) { value = loader.load(item, sizePx) }
        bitmap
    }
}
