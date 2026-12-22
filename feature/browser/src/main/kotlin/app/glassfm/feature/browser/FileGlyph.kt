package app.glassfm.feature.browser

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.glassfm.core.designsystem.FolderArt
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.PageArt
import app.glassfm.core.designsystem.ThumbArt
import app.glassfm.core.designsystem.icon
import app.glassfm.core.designsystem.rememberThumbnail
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem

/**
 * Значок объекта: папка — нарисованная, с тиснёным значком для известных папок; файл —
 * миниатюра, если она есть (появляется плавно), иначе страница цвета категории.
 * [open] — насколько приоткрыта папка (под пальцем).
 */
@Composable
fun FileGlyph(item: FileItem, size: Dp, thumbnails: Boolean, modifier: Modifier = Modifier, open: Float = 0f) {
    if (item.isDirectory) {
        FolderArt(size, modifier, open = open, emblem = folderEmblem(item.name), papers = item.childCount != 0, link = item.isSymlink)
        return
    }
    val px = with(LocalDensity.current) { size.roundToPx() }
    val thumb = rememberThumbnail(item, px, thumbnails)
    if (thumb != null) {
        ThumbArt(thumb, modifier.size(size), corner = size * 0.24f, video = item.category == FileCategory.VIDEO, badge = if (size >= 40.dp) size * 0.36f else 0.dp)
        return
    }
    PageArt(size, GlassColors.category(item.category), fileEmblem(item), item.extension, modifier)
}

fun categoryIcon(category: FileCategory): ImageVector? = category.icon.takeUnless { category == FileCategory.OTHER }

internal fun fileEmblem(item: FileItem): ImageVector? = when (item.extension) {
    "csv", "xlsx", "xls", "ods" -> GlassIcons.Table
    "txt", "md", "log", "rtf", "ini" -> GlassIcons.TextFile
    "json", "xml", "html", "css", "kt", "java", "rs", "py", "js", "ts", "cpp", "c", "sh" -> GlassIcons.Code
    else -> categoryIcon(item.category) ?: GlassIcons.File.takeIf { item.extension.isEmpty() }
}

/** Тиснение на папке по имени — как у macOS: сразу видно «Загрузки», «Камеру», «Музыку». */
fun folderEmblem(name: String): ImageVector? = when (name.lowercase()) {
    "dcim", "camera" -> GlassIcons.Camera
    "download", "downloads", "загрузки" -> GlassIcons.Download
    "music", "audio", "ringtones", "notifications", "alarms", "podcasts", "музыка" -> GlassIcons.Music
    "pictures", "screenshots", "images", "photos", "изображения", "фото" -> GlassIcons.Image
    "movies", "video", "videos", "видео" -> GlassIcons.Video
    "documents", "docs", "документы" -> GlassIcons.Document
    "android" -> GlassIcons.Package
    "backup", "backups", "archives" -> GlassIcons.Archive
    "projects", "code", "src" -> GlassIcons.Code
    ".trash-glassfm" -> GlassIcons.Trash
    else -> null
}
