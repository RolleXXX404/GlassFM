package app.glassfm.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassSheet
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.fs.Transfer
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths

internal val LocalFavoriteFiles = compositionLocalOf<Set<String>> { emptySet() }

internal val WorkspaceUi.canUseFileFavorites: Boolean
    get() = limitedHome == null && pick == null && incoming == null

internal fun isFavoritePath(path: String): Boolean =
    path.startsWith('/') && !Paths.isRemote(path) && ArchivePaths.split(path) == null &&
        "/${TrashStore.DIR}/" !in path && "/../" !in path && !path.endsWith("/..")

internal val FileItem.canMarkFavorite: Boolean
    get() = !isDirectory && !isSymlink && trash == null && isFavoritePath(path)

/** Подставляем самый близкий перемещённый каталог ровно один раз, в том числе при обмене имён. */
internal fun followFavorites(files: Set<String>, transfers: List<Transfer>): Set<String> {
    if (files.isEmpty() || transfers.isEmpty()) return files
    val moved = transfers.associateBy { it.from }
    return files.mapTo(LinkedHashSet()) { path ->
        var parent: String? = path
        while (parent != null) {
            val transfer = moved[parent]
            if (transfer != null) {
                val next = Paths.rebase(path, parent, transfer.to)
                return@mapTo if (isFavoritePath(next)) next else path
            }
            parent = Paths.parent(parent)
        }
        path
    }
}

@Composable
internal fun FavoriteBadge(item: FileItem, modifier: Modifier = Modifier, halo: Boolean = false) {
    if (item.isDirectory || item.path !in LocalFavoriteFiles.current) return
    Icon(
        GlassIcons.Star, "В избранном",
        if (halo) modifier.background(GlassColors.Panel, CircleShape).padding(4.dp).size(16.dp) else modifier.size(16.dp),
        tint = GlassColors.Amber,
    )
}

@Composable
internal fun FavoriteFilesSheet(files: Set<String>, state: WsDialog.FavoriteFiles, onAction: (WsAction) -> Unit) {
    fun close() = onAction(WsAction.DismissDialog)
    // Список доступен и без подключённой карты. Читаем с носителя только при открытии файла.
    val paths = remember(files) { files.sortedWith(String.CASE_INSENSITIVE_ORDER) }
    GlassSheet(
        title = "Избранные файлы",
        onDismiss = ::close,
        leading = { Icon(GlassIcons.Star, null, tint = GlassColors.Amber) },
    ) {
        if (paths.isEmpty()) {
            Text("В меню файла выберите «В избранное». Можно отметить несколько файлов сразу.",
                Modifier.padding(Spacing.m), color = GlassColors.TextMid)
            return@GlassSheet
        }
        Text(
            state.error ?: "Нажмите звезду, чтобы убрать отметку. Файл останется на месте.",
            Modifier.padding(start = Spacing.s, end = Spacing.s, bottom = Spacing.m),
            color = if (state.error == null) GlassColors.TextMid else GlassColors.Amber,
            fontSize = 14.sp, lineHeight = 19.sp,
        )
        val enabled = state.opening == null
        if (!enabled) ThinProgress(null)
        val remote = LocalRemoteNav.current
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 540.dp)) {
            itemsIndexed(paths, key = { _, path -> path }) { index, path ->
                val name = Paths.name(path)
                val shape = RoundedCornerShape(Radius.m)
                val first = if (remote && index == 0) remember { FocusRequester() } else null
                if (first != null) LaunchedEffect(first) { first.requestFocus() }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f).then(if (first != null) Modifier.focusRequester(first) else Modifier)
                            .focusRing(shape).clip(shape).clickable(enabled = enabled) { onAction(WsAction.OpenFavorite(path)) }
                            .heightIn(min = 52.dp).padding(Spacing.s),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xxs, Alignment.CenterVertically),
                    ) {
                        Text(name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, fontWeight = FontWeight.Medium)
                        Text(Paths.parent(path).orEmpty(), maxLines = 2, overflow = TextOverflow.StartEllipsis,
                            fontSize = 12.sp, lineHeight = 16.sp, color = GlassColors.TextMid)
                    }
                    GlassIconButton(GlassIcons.Locate, "Показать «$name» в папке", {
                        close()
                        onAction(WsAction.ShowInFolder(path))
                    }, enabled = enabled, tint = GlassColors.TextMid)
                    GlassIconButton(GlassIcons.Star, "Убрать «$name» из избранного", {
                        onAction(WsAction.MarkFiles(listOf(path), favorite = false))
                    }, enabled = enabled, tint = GlassColors.Amber)
                }
            }
        }
    }
}
