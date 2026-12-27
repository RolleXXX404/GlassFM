package app.glassfm.feature.browser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.FolderArt
import app.glassfm.core.designsystem.GlassBadge
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassMenu
import app.glassfm.core.designsystem.GlassMenuItem
import app.glassfm.core.designsystem.GlassMotion
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.SectionLabel
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.designsystem.icon
import app.glassfm.core.designsystem.pressScale
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.Location
import app.glassfm.core.model.Paths
import app.glassfm.core.model.ThemeMode
import app.glassfm.core.model.VolumeKind
import app.glassfm.core.model.formatBytes

/**
 * «Места» — как панель слева в Dolphin и «Быстрый доступ» в Проводнике:
 * тома с заполненностью, стандартные папки, избранное, подборки, корзина, инструменты.
 */
@Composable
fun PlacesPanel(ui: WorkspaceUi, onAction: (WsAction) -> Unit, onNavigate: () -> Unit, modifier: Modifier = Modifier) {
    val places = ui.places
    val current = ui.activePane.location
    fun go(location: Location) {
        onAction(WsAction.Open(location))
        onNavigate()
    }
    Column(modifier.fillMaxHeight().padding(horizontal = Spacing.m)) {
        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            FolderArt(36.dp)
            Text("Glass FM", Modifier.padding(start = Spacing.s).weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            GlassIconButton(GlassIcons.Settings, "Настройки", {
                onAction(WsAction.OpenSettings)
                onNavigate()
            }, Modifier.size(44.dp))
            // Солнце/луна: переключает тему; волна новой темы пойдёт от этой кнопки.
            val dark = GlassColors.isDark
            AnimatedContent(
                dark,
                transitionSpec = { (fadeIn(tween(220)) + scaleIn(GlassMotion.pop(), initialScale = 0.3f)) togetherWith (fadeOut(tween(120)) + scaleOut(targetScale = 0.3f)) },
                label = "theme",
            ) { isDark ->
                GlassIconButton(
                    if (isDark) GlassIcons.Sun else GlassIcons.Moon,
                    if (isDark) "Светлая тема" else "Тёмная тема",
                    { onAction(WsAction.SetTheme(if (isDark) ThemeMode.LIGHT else ThemeMode.DARK)) },
                    modifier = Modifier.size(44.dp),
                    tint = if (isDark) GlassColors.Amber else GlassColors.Violet,
                )
            }
        }

        HorizontalDivider(color = GlassColors.Line)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SectionLabel("Хранилища")
            ui.limitedHome?.let { home ->
                PlaceRow(GlassIcons.Shield, "Доступ к файлам", false, detail = "Настроить полный доступ", tint = GlassColors.Aqua) {
                    onAction(WsAction.RequestStorageAccess)
                    onNavigate()
                }
                PlaceRow(GlassIcons.Folder, "Папка Glass FM", selected = (current as? Location.Folder)?.path == home) {
                    go(Location.Folder(home))
                }
                NetworkPlaces(places, current, onAction, onNavigate)
                SectionLabel("На устройстве")
            }
            places.volumes.forEach { v ->
                val icon = when (v.kind) {
                    VolumeKind.INTERNAL -> GlassIcons.Phone
                    VolumeKind.SD_CARD -> GlassIcons.SdCard
                    VolumeKind.USB -> GlassIcons.Usb
                    VolumeKind.ROOT -> GlassIcons.Drive
                }
                PlaceRow(
                    icon,
                    v.label,
                    selected = (current as? Location.Folder)?.path == v.path,
                    detail = if (v.totalBytes > 0) "свободно ${formatBytes(v.freeBytes)} из ${formatBytes(v.totalBytes)}" else null,
                    fill = if (v.totalBytes > 0) v.usedBytes.toFloat() / v.totalBytes else null,
                ) { go(Location.Folder(v.path)) }
            }
            PlaceRow(GlassIcons.Drive, "Корень устройства", selected = (current as? Location.Folder)?.path == "/") { go(Location.Folder("/")) }

            SectionLabel("Быстрый доступ")
            PlaceRow(GlassIcons.Clock, "Недавние", selected = current == Location.Recent, tint = GlassColors.Aqua) { go(Location.Recent) }
            if (ui.limitedHome == null) {
                PlaceRow(
                    GlassIcons.Trash, "Корзина", selected = current == Location.Trash,
                    badge = places.trashCount, tint = GlassColors.Danger,
                ) { go(Location.Trash) }
                if (ui.pick == null && ui.incoming == null) {
                    PlaceRow(GlassIcons.Sparkles, "Освободить место", selected = current is Location.Review, tint = GlassColors.Aqua) {
                        onAction(WsAction.ShowDialog(WsDialog.StorageReview))
                        onNavigate()
                    }
                }
            }

            if (places.folders.isNotEmpty()) {
                places.folders.forEach { p ->
                    val icon = when (p.kind) {
                        PlaceKind.DOWNLOAD -> GlassIcons.Download
                        PlaceKind.CAMERA -> GlassIcons.Camera
                        PlaceKind.PICTURES -> GlassIcons.Image
                        PlaceKind.DOCUMENTS -> GlassIcons.Document
                        PlaceKind.MUSIC -> GlassIcons.Music
                        PlaceKind.MOVIES -> GlassIcons.Video
                        PlaceKind.ANDROID_DATA -> GlassIcons.Shield
                        PlaceKind.FOLDER -> GlassIcons.Folder
                    }
                    val locked = p.kind == PlaceKind.ANDROID_DATA && places.shizuku != ShizukuState.READY
                    PlaceRow(
                        icon, p.label, selected = (current as? Location.Folder)?.path == p.path,
                        detail = if (locked) "Нужен Shizuku" else null,
                        tint = when (p.kind) {
                            PlaceKind.DOWNLOAD -> GlassColors.Aqua
                            PlaceKind.MUSIC -> GlassColors.Violet
                            PlaceKind.MOVIES -> GlassColors.category(FileCategory.VIDEO)
                            PlaceKind.ANDROID_DATA -> GlassColors.Amber
                            PlaceKind.PICTURES -> GlassColors.Success
                            else -> GlassColors.category(FileCategory.DOCUMENTS)
                        },
                    ) {
                        go(Location.Folder(p.path))
                    }
                }
            }

            SectionLabel("Избранное")
            if (ui.canUseFileFavorites) {
                PlaceRow(
                    GlassIcons.Star, "Избранные файлы", selected = ui.dialog is WsDialog.FavoriteFiles,
                    badge = ui.settings.favoriteFiles.size, tint = GlassColors.Amber,
                ) {
                    onAction(WsAction.ShowDialog(WsDialog.FavoriteFiles()))
                    onNavigate()
                }
            }
            if (places.bookmarks.isEmpty() && (!ui.canUseFileFavorites || ui.settings.favoriteFiles.isEmpty())) {
                Text(
                    if (ui.canUseFileFavorites) "В меню файла или папки выберите «В избранное»" else "В меню папки выберите «В избранное»",
                    Modifier.padding(start = Spacing.s, bottom = Spacing.xs),
                    fontSize = 12.sp,
                    color = GlassColors.TextLow,
                )
            }
            places.bookmarks.forEach { b ->
                var menu by remember(b.path) { mutableStateOf(false) }
                Box {
                    PlaceRow(
                        GlassIcons.Star,
                        b.label, tint = GlassColors.Amber,
                        selected = (current as? Location.Folder)?.path == b.path,
                        onLong = { menu = true },
                    ) { go(Location.Folder(b.path)) }
                    GlassMenu(menu, { menu = false }) {
                        GlassMenuItem("Открыть в новой вкладке", { menu = false; onAction(WsAction.Open(Location.Folder(b.path), newTab = true)); onNavigate() }, GlassIcons.Tab)
                        GlassMenuItem("Убрать из избранного", { menu = false; onAction(WsAction.RemoveBookmark(b.path)) }, GlassIcons.Close)
                    }
                }
            }

            if (ui.limitedHome == null) NetworkPlaces(places, current, onAction, onNavigate)

            SectionLabel("Категории")
            FileCategory.entries.filter { it != FileCategory.OTHER }.forEach { c ->
                PlaceRow(c.icon, c.label, selected = (current as? Location.Category)?.category == c, tint = GlassColors.category(c)) { go(Location.Category(c)) }
            }

            SectionLabel("Инструменты")
            PlaceRow(GlassIcons.Chart, "Анализ хранилища", selected = false) {
                val path = (current as? Location.Folder)?.path?.takeUnless(Paths::isRemote)
                onAction(WsAction.Analyze(path ?: places.volumes.firstOrNull()?.path))
                onNavigate()
            }
            PlaceRow(
                GlassIcons.Shield,
                "Shizuku",
                selected = false,
                detail = when (places.shizuku) {
                    ShizukuState.READY -> "работает: Android/data и корень доступны"
                    ShizukuState.NEEDS_PERMISSION -> "нажмите, чтобы разрешить"
                    ShizukuState.UNAVAILABLE -> "не запущен"
                },
                tint = if (places.shizuku == ShizukuState.READY) GlassColors.Aqua else GlassColors.TextMid,
            ) { onAction(WsAction.RequestShizuku) }
            Spacer(Modifier.height(Spacing.xl))
        }
    }
}

@Composable
private fun NetworkPlaces(places: PlacesUi, current: Location, onAction: (WsAction) -> Unit, onNavigate: () -> Unit) {
    SectionLabel("Сеть")
    places.servers.forEach { server ->
        var menu by remember(server.id) { mutableStateOf(false) }
        Box {
            PlaceRow(
                GlassIcons.Server,
                server.title,
                selected = (current as? Location.Folder)?.path?.let { Paths.isSameOrInside(it, server.authority) } == true,
                detail = "${server.protocol.label.substringBefore(' ')} · ${server.host}",
                onLong = { menu = true },
            ) {
                onAction(WsAction.OpenServer(server))
                onNavigate()
            }
            GlassMenu(menu, { menu = false }) {
                GlassMenuItem("Открыть в новой вкладке", { menu = false; onAction(WsAction.OpenServer(server, newTab = true)); onNavigate() }, GlassIcons.Tab)
                GlassMenuItem("Изменить", { menu = false; onAction(WsAction.EditServer(server.id)) }, GlassIcons.Edit)
                GlassMenuItem("Удалить", { menu = false; onAction(WsAction.DeleteServer(server.id)) }, GlassIcons.Trash, danger = true)
            }
        }
    }
    PlaceRow(GlassIcons.Radar, "Найти в сети", selected = false, detail = "компьютеры, NAS, Termux") { onAction(WsAction.DiscoverServers) }
    PlaceRow(GlassIcons.Plus, "Добавить сервер…", selected = false, detail = "SMB, SFTP, FTP, WebDAV, Яндекс.Диск") { onAction(WsAction.AddServer) }
}

@Composable
private fun PlaceRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    detail: String? = null,
    fill: Float? = null,
    badge: Int = 0,
    tint: Color = GlassColors.TextMid,
    onLong: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val color = if (selected) GlassColors.Aqua else tint
    Row(
        Modifier.fillMaxWidth().pressScale(pressed, 0.025f)
            .clip(RoundedCornerShape(Radius.m))
            .background(if (selected) GlassColors.Aqua.copy(alpha = 0.13f) else Color.Transparent)
            .semantics { this.selected = selected }
            .itemGestures(false, onClick, onClick, onLong ?: onClick, onLong ?: onClick, onPress = { pressed = it })
            .heightIn(min = 48.dp).padding(horizontal = Spacing.s, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Box(
            Modifier.size(32.dp).background(color.copy(alpha = 0.12f), RoundedCornerShape(Radius.s)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(20.dp), tint = color) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                label, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            if (fill != null) ThinProgress(fill, color = if (fill > 0.9f) GlassColors.Danger else GlassColors.Aqua)
            if (detail != null) Text(detail, fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        GlassBadge(badge)
        if (selected && fill == null) Icon(GlassIcons.Done, null, Modifier.size(18.dp), tint = GlassColors.Aqua)
    }
}
