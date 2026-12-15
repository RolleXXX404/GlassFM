package app.glassfm.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.archive.CompressionLevel
import app.glassfm.core.designsystem.CheckRow
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassPasswordField
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.InfoRow
import app.glassfm.core.designsystem.RadioRow
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.SectionLabel
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.SwitchRow
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.OpPhase
import app.glassfm.core.fs.OpSnapshot
import app.glassfm.core.fs.Prompt
import app.glassfm.core.model.BatchRename
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SortKey
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.formatDate
import app.glassfm.core.model.formatEta
import app.glassfm.core.model.formatFullDate
import app.glassfm.core.model.formatSpeed
import app.glassfm.core.model.objectsLabel
import java.util.Locale

/** Все диалоги рабочей области — по состоянию. */
@Composable
fun WorkspaceDialogs(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val dismiss = { onAction(WsAction.DismissDialog) }
    when (val d = ui.dialog) {
        null -> Unit
        is WsDialog.NewItem -> NameDialog(
            title = if (d.folder) "Новая папка" else "Новый файл",
            initial = d.suggested,
            confirm = "Создать",
            isFolder = d.folder,
            taken = ui.activePane.items.orEmpty().map { it.name.lowercase() }.toSet(),
            onDismiss = dismiss,
        ) { onAction(WsAction.Create(d.folder, it)) }
        is WsDialog.Rename -> NameDialog(
            title = "Переименовать",
            initial = d.item.name,
            confirm = "Готово",
            isFolder = d.item.isDirectory,
            taken = ui.activePane.items.orEmpty().filter { it.path != d.item.path }.map { it.name.lowercase() }.toSet(),
            onDismiss = dismiss,
        ) { onAction(WsAction.Rename(d.item.path, it)) }
        is WsDialog.BatchRename -> BatchRenameDialog(d.items, ui.activePane.items.orEmpty().map { it.name }.toSet(), dismiss) { onAction(WsAction.RenameMany(it)) }
        is WsDialog.ConfirmDelete -> GlassDialog(
            title = "Удалить безвозвратно?",
            onDismiss = dismiss,
            confirm = { DialogButton("Удалить", { onAction(WsAction.Delete(d.paths, confirmed = true)) }, danger = true) },
            dismiss = { DialogButton("Отмена", dismiss) },
        ) {
            Column {
                Text("${objectsLabel(d.paths.size.toLong())} будет удалено без корзины. Вернуть их будет нельзя.", color = GlassColors.TextMid)
                Spacer(Modifier.height(Spacing.s))
                d.names.take(4).forEach { Text("• $it", maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
                if (d.names.size > 4) Text("и ещё ${d.names.size - 4}", color = GlassColors.TextMid)
            }
        }
        WsDialog.ConfirmEmptyTrash -> GlassDialog(
            title = "Очистить корзину?",
            onDismiss = dismiss,
            confirm = { DialogButton("Очистить", { onAction(WsAction.EmptyTrash(confirmed = true)) }, danger = true) },
            dismiss = { DialogButton("Отмена", dismiss) },
        ) { Text("Все объекты корзины будут удалены безвозвратно.", color = GlassColors.TextMid) }
        is WsDialog.Properties -> PropertiesDialog(d.ui, onAction)
        is WsDialog.Compress -> CompressDialog(d, onAction)
        is WsDialog.Extract -> ExtractDialog(d, ui, onAction)
        is WsDialog.OpenAs -> OpenAsDialog(d.item, onAction)
        WsDialog.ViewOptions -> ViewOptionsSheet(ui, onAction)
        is WsDialog.ArchivePassword -> PasswordDialog(Paths.name(d.archive), d.wrong, onDismiss = dismiss) { onAction(WsAction.ArchivePassword(d.archive, it, d.openAfter)) }
        WsDialog.Operations -> OperationsSheet(ui.operations, onAction)
        is WsDialog.ItemMenu -> ItemMenuSheet(ui, d.items, onAction)
        WsDialog.Shortcuts -> ShortcutsDialog(dismiss)
        is WsDialog.ServerEdit -> ServerDialog(d.server, d.draft, d.shares, onAction)
        is WsDialog.Discover -> DiscoverSheet(d.ui, onAction)
    }
    // Вопрос операции — поверх всего: без ответа она стоит.
    ui.operations.firstOrNull { it.progress.phase == OpPhase.WAITING && it.progress.prompt != null }?.let { PromptDialog(it, onAction) }
}

// ------------------------------------------------------------------ имена

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    isFolder: Boolean,
    taken: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    // Как в Проводнике: выделено имя без расширения — можно сразу печатать новое.
    val baseEnd = if (isFolder) initial.length else Names.split(initial, false).first.length
    // remember ключом по initial: иначе при повторном открытии диалога на другом файле
    // поле оставит введённое ранее имя (слот composable не сбрасывается).
    var value by remember(initial) { mutableStateOf(TextFieldValue(initial, TextRange(0, baseEnd))) }
    val name = value.text.trim()
    val error = Names.validate(name) ?: if (name.lowercase() in taken && name != initial) "«$name» уже есть" else null
    val focus = remember { FocusRequester() }
    // Диалог живёт в своём окне: поле привязывается к FocusRequester через кадр-другой.
    LaunchedEffect(Unit) {
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        runCatching { focus.requestFocus() }
    }
    GlassDialog(
        title = title,
        onDismiss = onDismiss,
        confirm = { DialogButton(confirm, { onConfirm(name) }, enabled = error == null && name != initial, accent = true) },
        dismiss = { DialogButton("Отмена", onDismiss) },
    ) {
        Column {
            androidx.compose.material3.TextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                isError = error != null && name.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = GlassColors.Tint.copy(alpha = 0.07f),
                    unfocusedContainerColor = GlassColors.Tint.copy(alpha = 0.05f),
                    cursorColor = GlassColors.Aqua,
                    focusedIndicatorColor = GlassColors.Aqua,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (error == null && name != initial) onConfirm(name) }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            )
            if (error != null && name.isNotEmpty()) Text(error, Modifier.padding(top = Spacing.xs), color = GlassColors.Danger, fontSize = 12.sp)
        }
    }
}

@Composable
private fun BatchRenameDialog(items: List<FileItem>, folderNames: Set<String>, onDismiss: () -> Unit, onConfirm: (List<Pair<String, String>>) -> Unit) {
    var template by remember { mutableStateOf(true) }
    // Ключ по первому объекту: иначе при открытии на другом выделении шаблон застынет от прошлого.
    var pattern by remember(items.first()) { mutableStateOf(Names.split(items.first().name, items.first().isDirectory).first + " #") }
    var start by remember { mutableStateOf("1") }
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    val names = if (template) BatchRename.template(items, pattern, start.toIntOrNull() ?: 1) else BatchRename.replace(items, find, replace, ignoreCase = true)
    val problems = BatchRename.problems(names, items.map { it.name }, folderNames)
    val changed = names.zip(items).count { (n, i) -> n != i.name }
    GlassDialog(
        title = "Переименовать ${objectsLabel(items.size.toLong())}",
        onDismiss = onDismiss,
        wide = true,
        confirm = {
            DialogButton("Переименовать", { onConfirm(items.zip(names).map { (i, n) -> i.path to n }) }, enabled = problems.all { it == null } && changed > 0, accent = true)
        },
        dismiss = { DialogButton("Отмена", onDismiss) },
    ) {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                GlassChip("По шаблону", template, { template = true })
                GlassChip("Замена текста", !template, { template = false })
            }
            Spacer(Modifier.height(Spacing.s))
            if (template) {
                GlassTextField(pattern, { pattern = it }, Modifier.fillMaxWidth(), placeholder = "Отпуск #")
                Text("# — номер, ### — номер с нулями (001). Расширения сохраняются.", Modifier.padding(vertical = Spacing.xs), fontSize = 12.sp, color = GlassColors.TextMid)
                GlassTextField(start, { start = it.filter(Char::isDigit).take(6) }, Modifier.width(140.dp), placeholder = "Начать с")
            } else {
                GlassTextField(find, { find = it }, Modifier.fillMaxWidth(), placeholder = "Найти")
                Spacer(Modifier.height(Spacing.xs))
                GlassTextField(replace, { replace = it }, Modifier.fillMaxWidth(), placeholder = "Заменить на")
            }
            SectionLabel("Будет")
            Column(Modifier.verticalScroll(rememberScrollState())) {
                items.zip(names).zip(problems).take(200).forEach { (pair, problem) ->
                    val (item, name) = pair
                    Text(item.name, fontSize = 12.sp, color = GlassColors.TextLow, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(
                        "→ $name" + (problem?.let { " — $it" } ?: ""),
                        fontSize = 13.sp,
                        color = if (problem != null) GlassColors.Danger else GlassColors.TextHigh,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
fun PasswordDialog(archiveName: String, wrong: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    GlassDialog(
        title = "Пароль к архиву",
        onDismiss = onDismiss,
        confirm = { DialogButton("Открыть", { onConfirm(text) }, enabled = text.isNotEmpty(), accent = true) },
        dismiss = { DialogButton("Отмена", onDismiss) },
    ) {
        Column {
            Text(if (wrong) "Пароль не подошёл. Попробуйте ещё раз." else "«$archiveName» зашифрован.", color = if (wrong) GlassColors.Danger else GlassColors.TextMid)
            Spacer(Modifier.height(Spacing.s))
            GlassPasswordField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = "Пароль")
        }
    }
}

// ------------------------------------------------------------------ вопросы операций

@Composable
private fun PromptDialog(op: OpSnapshot, onAction: (WsAction) -> Unit) {
    val prompt = op.progress.prompt ?: return
    var all by remember(op.id, prompt) { mutableStateOf(false) }
    fun answer(choice: Choice, password: String? = null) = onAction(WsAction.AnswerPrompt(op.id, Answer(choice, all, password)))
    when (prompt) {
        is Prompt.Conflict -> {
            val folders = prompt.source.isDirectory && prompt.target.isDirectory
            GlassDialog(
                title = if (folders) "Такая папка уже есть" else "Такой файл уже есть",
                onDismiss = { answer(Choice.SKIP) },
                confirm = { DialogButton("Отменить всё", { answer(Choice.CANCEL) }, danger = true) },
            ) {
                Column {
                    Text("«${prompt.target.name}»", fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                    Spacer(Modifier.height(Spacing.s))
                    // Как в Проводнике: три крупных варианта с пояснением, а не три тесные кнопки.
                    ChoiceCard(
                        if (folders) "Объединить" else "Заменить",
                        if (folders) "Содержимое сложится в одну папку; про совпадающие файлы спросим отдельно" else "Записать новый поверх имеющегося",
                        accent = true,
                    ) { answer(Choice.REPLACE) }
                    ChoiceCard("Пропустить", "Оставить как есть, этот объект не трогать") { answer(Choice.SKIP) }
                    ChoiceCard("Оставить оба", "Новый получит имя «${Names.numbered(prompt.source.name, 1, prompt.source.isDirectory)}»") { answer(Choice.KEEP_BOTH) }
                    Spacer(Modifier.height(Spacing.xs))
                    Compare("Новый", prompt.source, prompt.target)
                    Compare("Имеющийся", prompt.target, prompt.source)
                    CheckRow("Для всех таких случаев", all, { all = it })
                }
            }
        }
        is Prompt.NoTrash -> GlassDialog(
            title = "Корзина недоступна",
            onDismiss = { answer(Choice.SKIP) },
            confirm = {
                Row {
                    DialogButton("Пропустить", { answer(Choice.SKIP) })
                    DialogButton("Удалить", { answer(Choice.DELETE) }, danger = true)
                }
            },
            dismiss = { DialogButton("Отменить всё", { answer(Choice.CANCEL) }) },
        ) {
            Column {
                Text("«${prompt.item.name}» нельзя переместить в корзину: ${prompt.reason.lowercase()}.", maxLines = 4, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(Spacing.xs))
                Text("Удалить безвозвратно?", color = GlassColors.TextMid)
                CheckRow("Для всех таких случаев", all, { all = it })
            }
        }
        is Prompt.Password -> PasswordDialog(prompt.archiveName, prompt.retry, onDismiss = { answer(Choice.CANCEL) }) { answer(Choice.OK, it) }
    }
}

@Composable
private fun Compare(label: String, item: FileItem, other: FileItem) {
    val notes = listOfNotNull(
        "новее".takeIf { item.modifiedMs > other.modifiedMs + 1000 },
        "больше".takeIf { !item.isDirectory && item.sizeBytes > other.sizeBytes },
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        FileGlyph(item, 32.dp, thumbnails = true)
        Column(Modifier.padding(start = Spacing.s).weight(1f)) {
            Text(label + if (notes.isNotEmpty()) " — " + notes.joinToString(", ") else "", fontSize = 13.sp, color = if (notes.isNotEmpty()) GlassColors.Aqua else GlassColors.TextHigh)
            Text(
                listOfNotNull(if (item.isDirectory) null else formatBytes(item.sizeBytes), formatDate(item.modifiedMs)).joinToString(" · "),
                fontSize = 12.sp,
                color = GlassColors.TextMid,
            )
        }
    }
}

// ------------------------------------------------------------------ архивы

@Composable
private fun CompressDialog(d: WsDialog.Compress, onAction: (WsAction) -> Unit) {
    // Ключ по suggested: иначе при открытии на другом выделении имя застынет от прошлого диалога.
    var name by remember(d.suggested) { mutableStateOf(d.suggested) }
    var format by remember { mutableStateOf(ArchiveFormat.ZIP) }
    var level by remember { mutableStateOf(CompressionLevel.NORMAL) }
    var password by remember { mutableStateOf("") }
    val error = Names.validate(name + format.extension)
    GlassDialog(
        title = "Сжать ${objectsLabel(d.paths.size.toLong())}",
        onDismiss = { onAction(WsAction.DismissDialog) },
        confirm = {
            DialogButton("Сжать", { onAction(WsAction.Compress(d.paths, name.trim(), format, level, password.takeIf { format.supportsPassword })) }, enabled = error == null, accent = true)
        },
        dismiss = { DialogButton("Отмена", { onAction(WsAction.DismissDialog) }) },
    ) {
        Column {
            GlassTextField(name, { name = it }, Modifier.fillMaxWidth(), trailing = { Text(format.extension, color = GlassColors.TextMid, modifier = Modifier.padding(end = Spacing.s)) })
            if (error != null) Text(error, color = GlassColors.Danger, fontSize = 12.sp)
            SectionLabel("Формат")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                ArchiveFormat.forCompression.forEach { f -> GlassChip(f.label, f == format, { format = f }) }
            }
            SectionLabel("Сжатие")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                CompressionLevel.entries.forEach { l -> GlassChip(l.label, l == level, { level = l }) }
            }
            if (format.supportsPassword) {
                SectionLabel("Пароль (AES-256, необязательно)")
                GlassPasswordField(password, { password = it }, Modifier.fillMaxWidth(), placeholder = "Без пароля")
            }
        }
    }
}

@Composable
private fun ExtractDialog(d: WsDialog.Extract, ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    var target by remember { mutableStateOf(ExtractTarget.HERE) }
    val archiveName = Paths.name(d.archive)
    val base = Names.split(archiveName, false).first
    val here = (ui.activePane.location as? app.glassfm.core.model.Location.Folder)?.path ?: Paths.parent(d.archive)
    GlassDialog(
        title = if (d.selection == null) "Распаковать «$archiveName»" else "Извлечь ${objectsLabel(d.selection.size.toLong())}",
        onDismiss = { onAction(WsAction.DismissDialog) },
        confirm = { DialogButton("Распаковать", { onAction(WsAction.Extract(d.archive, d.selection, d.base, target)) }, accent = true) },
        dismiss = { DialogButton("Отмена", { onAction(WsAction.DismissDialog) }) },
    ) {
        Column {
            RadioRow(
                "Сюда",
                target == ExtractTarget.HERE,
                { target = ExtractTarget.HERE },
                subtitle = "в «${here?.let { folderLabel(it, ui.roots) } ?: "?"}»" + if (d.selection == null) " — если внутри не одна папка, создастся «$base»" else "",
            )
            RadioRow("В новую папку «$base»", target == ExtractTarget.NEW_FOLDER, { target = ExtractTarget.NEW_FOLDER })
            if (d.otherPane != null) {
                RadioRow("В другую панель", target == ExtractTarget.OTHER_PANE, { target = ExtractTarget.OTHER_PANE }, subtitle = "«${folderLabel(d.otherPane, ui.roots)}»")
            }
        }
    }
}

// ------------------------------------------------------------------ открыть как

@Composable
private fun OpenAsDialog(item: FileItem, onAction: (WsAction) -> Unit) {
    val options = listOf(
        "Подобрать приложение" to null,
        "Как текст" to "text/plain",
        "Как изображение" to "image/*",
        "Как аудио" to "audio/*",
        "Как видео" to "video/*",
        "Как архив" to "application/zip",
        "Любым приложением" to "*/*",
    )
    GlassDialog(
        title = "Открыть «${item.name}»",
        onDismiss = { onAction(WsAction.DismissDialog) },
        confirm = { DialogButton("Закрыть", { onAction(WsAction.DismissDialog) }) },
    ) {
        Column {
            options.forEach { (label, mime) ->
                Text(
                    label,
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.s))
                        .itemGestures(false, { onAction(WsAction.OpenWith(item.path, mime)) }, {}, {}, {})
                        .padding(vertical = Spacing.m, horizontal = Spacing.s),
                    fontSize = 15.sp,
                )
            }
            Text(
                "Встроенный редактор",
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.s))
                    .itemGestures(false, { onAction(WsAction.DismissDialog); onAction(WsAction.Edit(item.path)) }, {}, {}, {})
                    .padding(vertical = Spacing.m, horizontal = Spacing.s),
                fontSize = 15.sp,
                color = GlassColors.Aqua,
            )
        }
    }
}

// ------------------------------------------------------------------ вид и сортировка

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewOptionsSheet(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val prefs = ui.prefs
    ModalBottomSheet(
        onDismissRequest = { onAction(WsAction.DismissDialog) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Panel,
    ) {
        Column(Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.xl).navigationBarsPadding()) {
            SectionLabel("Вид")
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                ViewMode.entries.forEach { m -> GlassChip(m.label, prefs.mode == m, { onAction(WsAction.SetViewMode(m)) }) }
            }
            SectionLabel("Сортировка")
            SortKey.entries.forEach { k ->
                RadioRow(k.label, prefs.sort.key == k, { onAction(WsAction.SetSort(prefs.sort.copy(key = k))) })
            }
            SwitchRow("По убыванию", prefs.sort.descending, { onAction(WsAction.SetSort(prefs.sort.copy(descending = it))) })
            SwitchRow("Папки сначала", prefs.sort.foldersFirst, { onAction(WsAction.SetSort(prefs.sort.copy(foldersFirst = it))) })
            SectionLabel("Показывать")
            SwitchRow("Скрытые файлы", prefs.showHidden, { onAction(WsAction.ToggleHidden) }, subtitle = "имена с точкой: .nomedia, .thumbnails")
            SwitchRow("Миниатюры", prefs.thumbnails, { onAction(WsAction.ToggleThumbnails) }, subtitle = "снимки, видео, обложки, APK, PDF")
        }
    }
}

// ------------------------------------------------------------------ свойства

@Composable
private fun PropertiesDialog(p: PropertiesUi, onAction: (WsAction) -> Unit) {
    val single = p.items.singleOrNull()
    GlassDialog(
        title = "Свойства",
        onDismiss = { onAction(WsAction.DismissDialog) },
        wide = true,
        confirm = { DialogButton("Закрыть", { onAction(WsAction.DismissDialog) }, accent = true) },
        dismiss = { DialogButton("Копировать путь", { onAction(WsAction.CopyPath(p.items.map { it.path })) }) },
    ) {
        SelectionContainer {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (single != null) FileGlyph(single, 56.dp, thumbnails = true) else app.glassfm.core.designsystem.FolderArt(56.dp)
                    Column(Modifier.padding(start = Spacing.m)) {
                        Text(p.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(p.type, color = GlassColors.TextMid, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(Spacing.m))
                p.location?.let { InfoRow("Расположение", it) }
                val size = p.sizeBytes
                when {
                    size != null -> InfoRow("Размер", formatBytes(size) + " (" + String.format(Locale.getDefault(), "%,d", size) + " байт)" + if (p.computing) " …" else "")
                    p.computing -> InfoRow("Размер", "подсчёт…")
                }
                if (p.files != null || p.dirs != null) {
                    InfoRow("Содержит", listOfNotNull(p.files?.let { "файлов: $it" }, p.dirs?.let { "папок: $it" }).joinToString(", "))
                }
                p.space?.let { (free, total) -> InfoRow("На томе", "свободно ${formatBytes(free)} из ${formatBytes(total)}") }
                p.modified?.let { InfoRow("Изменён", formatFullDate(it)) }
                p.created?.takeIf { it != p.modified }?.let { InfoRow("Создан", formatFullDate(it)) }
                p.accessed?.takeIf { it != p.modified }?.let { InfoRow("Открыт", formatFullDate(it)) }
                p.permissions?.let { InfoRow("Права", it) }
                p.owner?.let { InfoRow("Владелец", it) }
                p.linkTarget?.let { InfoRow("Ссылка на", it) }
                p.trash?.let {
                    InfoRow("Удалён из", it.originalPath.ifEmpty { "неизвестно" })
                    InfoRow("Удалён", formatFullDate(it.deletedMs))
                }
                if (p.media.isNotEmpty()) {
                    SectionLabel("Подробно")
                    p.media.forEach { (k, v) -> InfoRow(k, v) }
                }
                if (p.breakdown.isNotEmpty()) {
                    SectionLabel("Состав")
                    val total = p.breakdown.values.sum().coerceAtLeast(1)
                    p.breakdown.entries.sortedByDescending { it.value }.forEach { (c, b) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(GlassColors.category(c)))
                            Text(c.label, Modifier.padding(start = Spacing.s).width(96.dp), fontSize = 13.sp)
                            ThinProgress(b.toFloat() / total, Modifier.weight(1f), color = GlassColors.category(c))
                            Text(formatBytes(b), Modifier.padding(start = Spacing.s).width(72.dp), fontSize = 12.sp, color = GlassColors.TextMid)
                        }
                    }
                }
                if (single != null && !single.isDirectory && single.trash == null && !single.path.contains("!/")) {
                    SectionLabel("Контрольные суммы")
                    when {
                        p.checksums.isNotEmpty() -> p.checksums.forEach { (name, sum) ->
                            Text(name, fontSize = 12.sp, color = GlassColors.TextMid)
                            Text(sum, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(bottom = Spacing.xs))
                        }
                        p.checksumProgress != null -> ThinProgress(p.checksumProgress)
                        else -> DialogButton("Вычислить MD5, SHA-1, SHA-256", { onAction(WsAction.ComputeChecksums) }, accent = true)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ операции

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperationsSheet(ops: List<OpSnapshot>, onAction: (WsAction) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = { onAction(WsAction.DismissDialog) },
        containerColor = GlassColors.Panel,
    ) {
        Column(Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.xl).navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text("Операции", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (ops.isEmpty()) Text("Сейчас ничего не выполняется", Modifier.padding(vertical = Spacing.l), color = GlassColors.TextMid)
            ops.sortedByDescending { it.startedMs }.forEach { OperationCard(it, onAction) }
        }
    }
}

@Composable
fun OperationCard(op: OpSnapshot, onAction: (WsAction) -> Unit) {
    val p = op.progress
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(op.title, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val status = when (p.phase) {
                    OpPhase.QUEUED -> if (p.paused) "В очереди · на паузе" else "В очереди — начнётся после текущей"
                    OpPhase.PREPARING -> "Подсчёт: ${objectsLabel(p.totalItems)}"
                    OpPhase.WAITING -> "Ждёт вашего ответа"
                    OpPhase.PAUSED -> buildString {
                        append("На паузе · ")
                        if (p.totalBytes > 0) append("${formatBytes(p.doneBytes)} из ${formatBytes(p.totalBytes)}") else append("${p.doneItems} из ${p.totalItems}")
                    }
                    OpPhase.RUNNING -> if (p.paused) "Останавливается…" else buildString {
                        if (p.totalBytes > 0) append("${formatBytes(p.doneBytes)} из ${formatBytes(p.totalBytes)}") else append("${p.doneItems} из ${p.totalItems}")
                        if (p.bytesPerSecond > 0) {
                            append(" · ${formatSpeed(p.bytesPerSecond)}")
                            val left = (p.totalBytes - p.doneBytes).coerceAtLeast(0)
                            if (p.totalBytes > 0) append(" · ${formatEta(left / p.bytesPerSecond.coerceAtLeast(1))}")
                        }
                    }
                    OpPhase.DONE -> op.summary?.let { s ->
                        listOfNotNull("готово", s.skipped.takeIf { it > 0 }?.let { "пропущено: $it" }, s.errors.size.takeIf { it > 0 }?.let { "ошибок: $it" }).joinToString(" · ")
                    } ?: "готово"
                    OpPhase.FAILED -> "не удалось"
                    OpPhase.CANCELLED -> "отменено"
                }
                Text(
                    status,
                    fontSize = 12.sp,
                    color = when {
                        p.phase == OpPhase.FAILED || !op.summary?.errors.isNullOrEmpty() -> GlassColors.Amber
                        p.paused -> GlassColors.Violet
                        else -> GlassColors.TextMid
                    },
                )
            }
            if (p.isFinished) {
                GlassIconButton(GlassIcons.Close, "Убрать", { onAction(WsAction.DismissOp(op.id)) })
            } else {
                if (p.phase != OpPhase.WAITING) {
                    GlassIconButton(
                        if (p.paused) GlassIcons.Play else GlassIcons.Pause,
                        if (p.paused) "Продолжить" else "Пауза",
                        { onAction(if (p.paused) WsAction.ResumeOp(op.id) else WsAction.PauseOp(op.id)) },
                        tint = if (p.paused) GlassColors.Aqua else GlassColors.TextHigh,
                    )
                }
                DialogButton("Отменить", { onAction(WsAction.CancelOp(op.id)) }, danger = true)
            }
        }
        if (!p.isFinished) {
            Spacer(Modifier.height(Spacing.xs))
            ThinProgress(p.fraction, color = if (p.paused) GlassColors.Violet else GlassColors.Aqua)
            p.current?.let { Text(it, fontSize = 11.sp, color = GlassColors.TextLow, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
        }
        op.summary?.errors?.takeIf { it.isNotEmpty() }?.let { errors ->
            errors.take(5).forEach { Text("• $it", fontSize = 12.sp, color = GlassColors.Amber, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (errors.size > 5) Text("и ещё ${errors.size - 5}", fontSize = 12.sp, color = GlassColors.TextMid)
        }
    }
}

// ------------------------------------------------------------------ меню объекта и справка

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemMenuSheet(ui: WorkspaceUi, items: List<FileItem>, onAction: (WsAction) -> Unit) {
    val close = { onAction(WsAction.DismissDialog) }
    ModalBottomSheet(onDismissRequest = close, containerColor = GlassColors.Panel) {
        Column(Modifier.padding(bottom = Spacing.l).navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text(
                items.singleOrNull()?.name ?: objectsLabel(items.size.toLong()),
                Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            ItemMenuContent(ui, items, onAction, close)
        }
    }
}

@Composable
private fun ShortcutsDialog(onDismiss: () -> Unit) {
    val keys = listOf(
        "Ctrl+C / X / V" to "копировать, вырезать, вставить",
        "Ctrl+Z" to "отменить",
        "Ctrl+A, Ctrl+Shift+A" to "выделить всё, обратить выделение",
        "Delete, Shift+Delete" to "в корзину, безвозвратно",
        "F2" to "переименовать",
        "Пробел" to "быстрый просмотр выделенного",
        "F3" to "разделить окно",
        "F5 / F6" to "копировать / переместить в другую панель",
        "Alt+← / Alt+→ / Alt+↑" to "назад, вперёд, вверх",
        "Backspace" to "назад",
        "Ctrl+T / Ctrl+W" to "новая вкладка, закрыть вкладку",
        "Ctrl+Tab" to "следующая вкладка",
        "Ctrl+F" to "поиск",
        "Ctrl+I" to "фильтр",
        "Ctrl+L" to "ввести путь",
        "Ctrl+H" to "скрытые файлы",
        "Ctrl+1 / 2 / 3" to "список, подробно, плитка",
        "Ctrl+D" to "дублировать",
        "F10" to "новая папка",
        "Alt+Enter" to "свойства",
        "F5 (без выделения)" to "обновить",
    )
    GlassDialog(title = "Клавиши", onDismiss = onDismiss, wide = true, confirm = { DialogButton("Закрыть", onDismiss, accent = true) }) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            keys.forEach { (k, v) -> InfoRow(k, v) }
        }
    }
}

@Composable
private fun ChoiceCard(title: String, subtitle: String, accent: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(Radius.m))
            .background(if (accent) GlassColors.Aqua.copy(alpha = 0.14f) else GlassColors.Tint.copy(alpha = 0.06f))
            .itemGestures(false, onClick, onClick, onClick, onClick)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (accent) GlassColors.Aqua else GlassColors.TextHigh)
        Text(subtitle, fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
    }
}
