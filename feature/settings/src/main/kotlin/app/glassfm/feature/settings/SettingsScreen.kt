package app.glassfm.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.SectionLabel
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.SwitchRow
import app.glassfm.core.designsystem.ThemePicker
import app.glassfm.core.designsystem.glass
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.ViewMode

data class SettingsInfo(
    val version: String,
    val engine: String,
    /** Состояние Shizuku по-человечески и можно ли что-то нажать. */
    val shizuku: String,
    val shizukuActionable: Boolean,
)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    info: SettingsInfo,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onShizuku: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs)
                .glass(RoundedCornerShape(Radius.xl), fill = 0.12f).padding(horizontal = Spacing.xs, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(GlassIcons.Back, "Назад", onBack)
            Text("Настройки", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s)) {
            Group("Оформление") {
                ThemePicker(settings.theme, { mode -> onChange { it.copy(theme = mode) } })
            }
            Group("Вид") {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    ViewMode.entries.forEach { m -> GlassChip(m.label, settings.view.mode == m, { onChange { it.copy(view = it.view.copy(mode = m)) } }) }
                }
                Spacer(Modifier.height(Spacing.s))
                SwitchRow("Миниатюры", settings.view.thumbnails, { v -> onChange { it.copy(view = it.view.copy(thumbnails = v)) } }, "снимки, видео, обложки, значки APK, PDF")
                SwitchRow("Скрытые файлы", settings.view.showHidden, { v -> onChange { it.copy(view = it.view.copy(showHidden = v)) } }, "имена, начинающиеся с точки")
                SwitchRow("Папки сначала", settings.view.sort.foldersFirst, { v -> onChange { it.copy(view = it.view.copy(sort = it.view.sort.copy(foldersFirst = v))) } })
                SwitchRow("Число объектов у папок", settings.folderCounts, { v -> onChange { it.copy(folderCounts = v) } }, "чуть медленнее открываются большие папки")
            }
            Group("Открытие") {
                SwitchRow(
                    "Открывать одним нажатием",
                    settings.singleTapOpen,
                    { v -> onChange { it.copy(singleTapOpen = v) } },
                    if (settings.singleTapOpen) "долгое нажатие — выделить" else "одно нажатие — выделить, двойное — открыть",
                )
                SwitchRow("Текст — во встроенном редакторе", settings.builtInEditor, { v -> onChange { it.copy(builtInEditor = v) } }, ".txt, .md, .json, .log, исходники…")
                SwitchRow(
                    "Фото, видео, музыка и PDF — во встроенном просмотре",
                    settings.builtInViewer,
                    { v -> onChange { it.copy(builtInViewer = v) } },
                    "листание и масштаб; в другом приложении — из меню просмотра",
                )
                SwitchRow("Открывать вкладки прошлого сеанса", settings.restoreTabs, { v -> onChange { it.copy(restoreTabs = v) } })
            }
            Group("Операции") {
                SwitchRow(
                    "Проверять копии",
                    settings.verifyCopies,
                    { v -> onChange { it.copy(verifyCopies = v) } },
                    "каждая копия перечитывается и сверяется с оригиналом; при переносе оригинал удаляется только после проверки",
                )
                SwitchRow(
                    "Выполнять по очереди",
                    settings.sequentialOps,
                    { v -> onChange { it.copy(sequentialOps = v) } },
                    "копирование, перенос и архивы — друг за другом, а не одновременно",
                )
            }
            Group("Удаление") {
                SwitchRow("Удалять в корзину", settings.useTrash, { v -> onChange { it.copy(useTrash = v) } }, "можно восстановить; безвозвратно — Shift+Del или меню")
                SwitchRow("Спрашивать перед безвозвратным удалением", settings.confirmPermanentDelete, { v -> onChange { it.copy(confirmPermanentDelete = v) } })
                Text("Корзина хранит удалённое", Modifier.padding(top = Spacing.s, start = Spacing.xs), fontSize = 15.sp)
                Row(Modifier.padding(vertical = Spacing.xs), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    listOf(7 to "7 дней", 30 to "30 дней", 90 to "90 дней", 0 to "всегда").forEach { (days, label) ->
                        GlassChip(label, settings.trashRetentionDays == days, { onChange { it.copy(trashRetentionDays = days) } })
                    }
                }
            }
            Group("Shizuku") {
                Text(
                    "Доступ к Android/data, Android/obb и корню устройства с правами отладки (adb). Запустите приложение Shizuku и разрешите доступ.",
                    fontSize = 13.sp,
                    color = GlassColors.TextMid,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(info.shizuku, Modifier.weight(1f), fontSize = 14.sp)
                    if (info.shizukuActionable) DialogButton("Разрешить", onShizuku, accent = true)
                }
            }
            Group("О приложении") {
                Text("Glass FM ${info.version}", fontSize = 15.sp)
                Text("Ядро поиска и анализа: ${info.engine}", fontSize = 13.sp, color = GlassColors.TextMid)
            }
            Spacer(Modifier.height(Spacing.xl))
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    SectionLabel(title)
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(Radius.l), fill = 0.07f).padding(Spacing.m)) { content() }
}
