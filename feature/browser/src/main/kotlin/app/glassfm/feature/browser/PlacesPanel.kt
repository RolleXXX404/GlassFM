package app.glassfm.feature.browser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.Location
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
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.m, vertical = Spacing.l)) {
        Row(Modifier.fillMaxWidth().padding(bottom = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Text("Glass FM", Modifier.padding(start = Spacing.xs).weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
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
                    tint = if (isDark) GlassColors.Amber else GlassColors.Violet,
                )
            }
        }

        SectionLabel("Хранилища")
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

        if (places.folders.isNotEmpty()) {
            SectionLabel("Папки")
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
                PlaceRow(icon, p.label, selected = (current as? Location.Folder)?.path == p.path, detail = if (locked) "нужен Shizuku" else null) {
                    go(Location.Folder(p.path))
                }
            }
        }

        SectionLabel("Избранное")
        if (places.bookmarks.isEmpty()) {
            Text(
                "Добавьте папку: меню ⋮ → «В избранное»",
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
                    b.label,
                    selected = (current as? Location.Folder)?.path == b.path,
                    onLong = { menu = true },
                ) { go(Location.Folder(b.path)) }
                GlassMenu(menu, { menu = false }) {
                    GlassMenuItem("Открыть в новой вкладке", { menu = false; onAction(WsAction.Open(Location.Folder(b.path), newTab = true)); onNavigate() }, GlassIcons.Tab)
                    GlassMenuItem("Убрать из избранного", { menu = false; onAction(WsAction.RemoveBookmark(b.path)) }, GlassIcons.Close)
                }
            }
        }

        SectionLabel("Сеть")
        places.servers.forEach { server ->
            var menu by remember(server.id) { mutableStateOf(false) }
            Box {
                PlaceRow(
                    GlassIcons.Server,
                    server.title,
                    selected = (current as? Location.Folder)?.path?.startsWith(server.authority) == true,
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

        SectionLabel("Найти")
        PlaceRow(GlassIcons.Clock, "Недавние", selected = current == Location.Recent) { go(Location.Recent) }
        FileCategory.entries.filter { it != FileCategory.OTHER }.forEach { c ->
            val icon = when (c) {
                FileCategory.IMAGES -> GlassIcons.Image
                FileCategory.VIDEO -> GlassIcons.Video
                FileCategory.AUDIO -> GlassIcons.Music
                FileCategory.DOCUMENTS -> GlassIcons.Document
                FileCategory.ARCHIVES -> GlassIcons.Archive
                else -> GlassIcons.Package
            }
            PlaceRow(icon, c.label, selected = (current as? Location.Category)?.category == c, tint = GlassColors.category(c)) { go(Location.Category(c)) }
        }

        SectionLabel("Сервис")
        PlaceRow(
            GlassIcons.Trash,
            "Корзина",
            selected = current == Location.Trash,
            detail = if (places.trashCount > 0) "${places.trashCount}" else null,
        ) { go(Location.Trash) }
        PlaceRow(GlassIcons.Chart, "Анализ хранилища", selected = false) {
            onAction(WsAction.Analyze(ui.activePane.location.let { (it as? Location.Folder)?.path }))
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
        PlaceRow(GlassIcons.Settings, "Настройки", selected = false) {
            onAction(WsAction.OpenSettings)
            onNavigate()
        }
        Spacer(Modifier.height(Spacing.xl))
    }
}

@Composable
private fun PlaceRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    detail: String? = null,
    fill: Float? = null,
    tint: Color = GlassColors.TextMid,
    onLong: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(if (selected) GlassColors.Aqua.copy(alpha = 0.16f) else Color.Transparent)
            .itemGestures(false, onClick, onClick, onLong ?: onClick, onLong ?: onClick)
            .padding(horizontal = Spacing.s, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (selected) GlassColors.Aqua else tint)
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (selected) GlassColors.Aqua else GlassColors.TextHigh)
            if (fill != null) {
                Spacer(Modifier.height(4.dp))
                ThinProgress(fill, color = if (fill > 0.9f) GlassColors.Danger else GlassColors.Aqua)
            }
            if (detail != null) Text(detail, fontSize = 11.sp, color = GlassColors.TextLow, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
