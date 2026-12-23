package app.glassfm.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.BackHeading
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.FolderArt
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.ModePicker
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.SwitchRow
import app.glassfm.core.designsystem.ThemePicker
import app.glassfm.core.designsystem.fadeSlideIn
import app.glassfm.core.designsystem.glass
import app.glassfm.core.model.AppSettings

data class SettingsInfo(
    val version: String,
    val engine: String,
    val shizuku: String,
    val shizukuActionable: Boolean,
    val gyroAvailable: Boolean,
)

private typealias Update = ((AppSettings) -> AppSettings) -> Unit

@Composable
fun SettingsScreen(
    settings: AppSettings,
    info: SettingsInfo,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onShizuku: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BackHeading("Настройки", onBack)
        BoxWithConstraints(Modifier.weight(1f).widthIn(max = 1100.dp).fillMaxWidth()) {
            val wide = maxWidth >= 770.dp * LocalDensity.current.fontScale
            val body = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.l, vertical = Spacing.s).padding(bottom = Spacing.xl)
            if (wide) {
                Row(body, horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        Appearance(settings, info.gyroAvailable, onChange)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        FileSettings(settings, info, onChange, onShizuku)
                    }
                }
            } else {
                Column(body, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    Appearance(settings, info.gyroAvailable, onChange)
                    FileSettings(settings, info, onChange, onShizuku)
                }
            }
        }
    }
}

@Composable
private fun Appearance(settings: AppSettings, gyroAvailable: Boolean, onChange: Update) {
    Group("Оформление", GlassIcons.Palette) {
        ThemePicker(settings.theme, { mode -> onChange { it.copy(theme = mode) } })
        Spacer(Modifier.height(Spacing.s))
        SwitchRow("Живой фон", settings.liveBackground, { v -> onChange { it.copy(liveBackground = v) } }, subtitle = "Плавное движение света под стеклом")
        SwitchRow(
            "Блики от гироскопа",
            checked = gyroAvailable && settings.gyroHighlights,
            onChange = { v -> onChange { it.copy(gyroHighlights = v) } },
            subtitle = if (gyroAvailable) "Свет смещается при наклоне устройства" else "На этом устройстве гироскоп недоступен",
            enabled = gyroAvailable,
        )
    }
    Group("Файлы и папки", GlassIcons.Grid) {
        ModePicker(settings.view.mode) { mode -> onChange { it.copy(view = it.view.copy(mode = mode)) } }
        Spacer(Modifier.height(Spacing.s))
        SwitchRow("Миниатюры", settings.view.thumbnails, { v -> onChange { it.copy(view = it.view.copy(thumbnails = v)) } }, subtitle = "Фото, видео, обложки, значки APK и PDF")
        SwitchRow("Скрытые файлы", settings.view.showHidden, { v -> onChange { it.copy(view = it.view.copy(showHidden = v)) } }, subtitle = "Имена, начинающиеся с точки")
        SwitchRow("Сначала папки", settings.view.sort.foldersFirst, { v -> onChange { it.copy(view = it.view.copy(sort = it.view.sort.copy(foldersFirst = v))) } })
        SwitchRow("Число объектов в папке", settings.folderCounts, { v -> onChange { it.copy(folderCounts = v) } }, subtitle = "Подсчёт может замедлить открытие больших папок")
    }
    Group("Открытие", GlassIcons.OpenWith) {
        SwitchRow(
            "Открывать одним нажатием", settings.singleTapOpen, { v -> onChange { it.copy(singleTapOpen = v) } },
            subtitle = if (settings.singleTapOpen) "Удерживайте для выделения" else "Одно нажатие выделяет, двойное открывает",
        )
        SwitchRow("Встроенный редактор", settings.builtInEditor, { v -> onChange { it.copy(builtInEditor = v) } }, subtitle = "Текстовые документы, журналы и код")
        SwitchRow("Встроенный просмотр", settings.builtInViewer, { v -> onChange { it.copy(builtInViewer = v) } }, subtitle = "Фото, видео, музыка и PDF")
        SwitchRow("Восстанавливать вкладки", settings.restoreTabs, { v -> onChange { it.copy(restoreTabs = v) } }, subtitle = "При следующем запуске приложения")
    }
}

@Composable
private fun FileSettings(settings: AppSettings, info: SettingsInfo, onChange: Update, onShizuku: () -> Unit) {
    Group("Операции", GlassIcons.Transfer) {
        SwitchRow(
            "Проверять копии", settings.verifyCopies, { v -> onChange { it.copy(verifyCopies = v) } },
            subtitle = "Сверять копию с оригиналом. При переносе удалять оригинал только после проверки.",
        )
        SwitchRow(
            "Выполнять по очереди", settings.sequentialOps, { v -> onChange { it.copy(sequentialOps = v) } },
            subtitle = "Для копирования, переноса и работы с архивами",
        )
    }
    Group("Удаление", GlassIcons.Trash) {
        SwitchRow("Перемещать в корзину", settings.useTrash, { v -> onChange { it.copy(useTrash = v) } }, subtitle = "Файлы можно будет восстановить")
        SwitchRow("Подтверждать удаление навсегда", settings.confirmPermanentDelete, { v -> onChange { it.copy(confirmPermanentDelete = v) } })
        Text("Срок хранения в корзине", Modifier.padding(vertical = Spacing.s, horizontal = Spacing.xs), fontSize = 15.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            listOf(7 to "7 дней", 30 to "30 дней", 90 to "90 дней", 0 to "Всегда").forEach { (days, label) ->
                GlassChip(label, settings.trashRetentionDays == days, { onChange { it.copy(trashRetentionDays = days) } })
            }
        }
    }
    Group("Shizuku", GlassIcons.Shield) {
        Text(
            "Доступ к Android/data, Android/obb и корню устройства с правами отладки ADB.",
            fontSize = 13.sp, lineHeight = 18.sp, color = GlassColors.TextMid,
        )
        Row(Modifier.padding(top = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Text(info.shizuku, Modifier.weight(1f), fontSize = 14.sp)
            if (info.shizukuActionable) DialogButton("Разрешить", onShizuku, accent = true)
        }
    }
    Row(
        Modifier.padding(Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FolderArt(40.dp)
        Column {
            Text("Glass FM ${info.version}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Поиск и анализ · ${info.engine}", fontSize = 13.sp, color = GlassColors.TextMid)
        }
    }
}

@Composable
private fun Group(title: String, icon: ImageVector, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().fadeSlideIn().glass(RoundedCornerShape(Radius.xl), fill = 0.085f, scrim = 0.28f)
            .padding(Spacing.l),
    ) {
        Row(
            Modifier.padding(bottom = Spacing.m).semantics { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = GlassColors.Aqua)
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        content()
    }
}
