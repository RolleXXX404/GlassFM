package app.glassfm.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
import app.glassfm.core.designsystem.GlassSheet
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.InfoRow
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.MenuDivider
import app.glassfm.core.designsystem.ModePicker
import app.glassfm.core.designsystem.RadioRow
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.SectionDivider
import app.glassfm.core.designsystem.SectionLabel
import app.glassfm.core.designsystem.SheetAction
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.SwitchRow
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.icon
import app.glassfm.core.designsystem.mutedCard
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.OpKind
import app.glassfm.core.fs.OpPhase
import app.glassfm.core.fs.OpSnapshot
import app.glassfm.core.fs.Prompt
import app.glassfm.core.model.BatchRename
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SortKey
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.formatDate
import app.glassfm.core.model.formatExactBytes
import app.glassfm.core.model.formatFullDate
import app.glassfm.core.model.objectsLabel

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
            creating = true,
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
            title = if (d.emptyTrash) "Очистить корзину?" else "Удалить безвозвратно?",
            onDismiss = dismiss,
            confirm = {
                DialogButton(
                    if (d.emptyTrash) "Очистить" else "Удалить",
                    { onAction(WsAction.ConfirmDeletion(d)) }, enabled = d.count > 0, danger = true,
                )
            },
            dismiss = {
                val cancel = remember { FocusRequester() }
                if (LocalRemoteNav.current) LaunchedEffect(d) { cancel.requestFocus() }
                Box(Modifier.focusRequester(cancel)) { DialogButton("Отмена", dismiss) }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (d.count == 0) {
                    Text("Проверяем список файлов…", color = GlassColors.TextMid)
                    ThinProgress(null)
                } else {
                    val count = objectsLabel(d.count.toLong())
                    val warning = if (d.emptyTrash) "Из корзины будет удалено $count. Новые записи останутся."
                    else "Выбрано $count. Содержимое выбранных папок тоже будет удалено."
                    Text(warning, color = GlassColors.TextMid)
                    d.names.forEach { Text("• $it", maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
                    if (d.count > d.names.size) Text("И ещё ${d.count - d.names.size}", color = GlassColors.TextMid)
                    if (d.unavailable > 0) {
                        Text("Пропустим ${objectsLabel(d.unavailable.toLong())} из-за ошибки проверки.", color = GlassColors.Amber)
                    }
                    Text("Отменить удаление нельзя.", color = GlassColors.Danger)
                }
            }
        }
        is WsDialog.Properties -> PropertiesDialog(d.ui, onAction)
        is WsDialog.Compress -> key(d) { CompressDialog(d, onAction) }
        is WsDialog.Extract -> ExtractDialog(d, ui, onAction)
        is WsDialog.OpenAs -> OpenAsDialog(d.item, onAction)
        WsDialog.ViewOptions -> ViewOptionsSheet(ui, onAction)
        WsDialog.StorageReview -> StorageReviewSheet(ui, onAction)
        is WsDialog.FavoriteFiles -> if (ui.canUseFileFavorites) FavoriteFilesSheet(ui.settings.favoriteFiles, d, onAction)
        is WsDialog.Duplicates -> Unit // Полноэкранный список обрабатывает WorkspaceScreen.
        is WsDialog.ArchivePassword -> key(d) {
            PasswordDialog(Paths.name(d.archive), d.wrong, onDismiss = dismiss) { onAction(WsAction.ArchivePassword(d.archive, it, d.openAfter)) }
        }
        WsDialog.Operations -> OperationsSheet(ui, onAction)
        is WsDialog.RecoveryFiles -> RecoveryFilesSheet(d, ui.interrupted.firstOrNull { it.id == d.id && !it.busy }, dismiss)
        is WsDialog.ItemMenu -> ItemMenuSheet(ui, d.items, onAction)
        WsDialog.Shortcuts -> ShortcutsDialog(dismiss)
        is WsDialog.ServerEdit -> ServerDialog(d.server, d.draft, d.shares, onAction)
        is WsDialog.Discover -> DiscoverSheet(d.ui, onAction)
    }
    // Вопрос операции — поверх всего: без ответа она стоит.
    ui.operations.firstOrNull { it.progress.phase == OpPhase.WAITING && it.progress.prompt != null }?.let { op ->
        // Сбрасываем и пароль, и видимость поля, и галочку «для всех» при каждом новом вопросе.
        key(op.id, op.progress.promptId) { PromptDialog(op, onAction) }
    }
}

// ------------------------------------------------------------------ имена

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    isFolder: Boolean,
    taken: Set<String>,
    creating: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    // Как в Проводнике: выделено имя без расширения — можно сразу печатать новое.
    val baseEnd = if (isFolder) initial.length else Names.split(initial, false).first.length
    // remember ключом по initial: иначе при повторном открытии диалога на другом файле
    // поле оставит введённое ранее имя (слот composable не сбрасывается).
    var value by remember(initial) { mutableStateOf(TextFieldValue(initial, TextRange(0, baseEnd))) }
    val name = value.text.trim()
    val error = Names.validate(name) ?: if (name.lowercase() in taken) "«$name» уже есть" else null
    val canConfirm = error == null && (creating || name != initial)
    val focus = remember { FocusRequester() }
    // Диалог живёт в своём окне: поле привязывается к FocusRequester через кадр-другой.
    LaunchedEffect(Unit) {
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        runCatching { focus.requestFocus() }
    }
    GlassDialog(
        title = title,
        onDismiss = onDismiss,
        confirm = { DialogButton(confirm, { onConfirm(name) }, enabled = canConfirm, accent = true) },
        dismiss = { DialogButton("Отмена", onDismiss) },
    ) {
        Column {
            GlassTextField(
                value = value,
                onValueChange = { value = it },
                isError = error != null && name.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                leading = { Icon(if (isFolder) GlassIcons.Folder else GlassIcons.File, null, tint = GlassColors.Aqua) },
                keyboardActions = KeyboardActions(onDone = { if (canConfirm) onConfirm(name) }),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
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
        Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                GlassChip("По шаблону", template, { template = true })
                GlassChip("Замена текста", !template, { template = false })
            }
            Spacer(Modifier.height(Spacing.s))
            if (template) {
                GlassTextField(pattern, { pattern = it }, Modifier.fillMaxWidth(), label = "Шаблон имени", placeholder = "Отпуск #")
                Text("# — номер, ### — номер с нулями (001). Расширения сохраняются.", Modifier.padding(vertical = Spacing.xs), fontSize = 12.sp, color = GlassColors.TextMid)
                GlassTextField(
                    start, { start = it.filter(Char::isDigit).take(6) }, Modifier.width(160.dp),
                    label = "Начать с", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            } else {
                GlassTextField(find, { find = it }, Modifier.fillMaxWidth(), label = "Найти")
                Spacer(Modifier.height(Spacing.xs))
                GlassTextField(replace, { replace = it }, Modifier.fillMaxWidth(), label = "Заменить на")
            }
            SectionLabel("Изменится $changed из ${items.size}")
            Column {
                items.take(200).forEachIndexed { index, item ->
                    val name = names[index]
                    val problem = problems[index]
                    Text(item.name, fontSize = 12.sp, color = GlassColors.TextLow, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(
                        "→ $name" + (problem?.let { " — $it" } ?: ""),
                        fontSize = 13.sp,
                        color = if (problem != null) GlassColors.Danger else GlassColors.TextHigh,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                    Spacer(Modifier.height(Spacing.s))
                }
                if (items.size > 200) Text("И ещё ${items.size - 200}", color = GlassColors.TextMid)
            }
        }
    }
}

@Composable
private fun PasswordDialog(archiveName: String, wrong: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val password = remember { TextFieldState() }
    GlassDialog(
        title = "Пароль к архиву",
        onDismiss = onDismiss,
        confirm = { DialogButton("Открыть", { onConfirm(password.text.toString()) }, enabled = password.text.isNotEmpty(), accent = true) },
        dismiss = { DialogButton("Отмена", onDismiss) },
    ) {
        Column {
            Text("«$archiveName»", maxLines = 2, overflow = TextOverflow.MiddleEllipsis, color = GlassColors.TextMid)
            if (wrong) Text("Пароль не подошёл. Попробуйте ещё раз.", color = GlassColors.Danger)
            Spacer(Modifier.height(Spacing.s))
            GlassPasswordField(password, Modifier.fillMaxWidth())
        }
    }
}

// ------------------------------------------------------------------ вопросы операций

@Composable
private fun PromptDialog(op: OpSnapshot, onAction: (WsAction) -> Unit) {
    val prompt = op.progress.prompt ?: return
    var all by remember { mutableStateOf(false) }
    fun answer(choice: Choice, password: String? = null) =
        onAction(WsAction.AnswerPrompt(op.id, op.progress.promptId, Answer(choice, all && prompt.canApplyToAll, password)))
    when (prompt) {
        is Prompt.Conflict -> ConflictDialog(prompt, all, { all = it }) { answer(it) }
        is Prompt.NoTrash -> GlassDialog(
            title = "Корзина недоступна",
            onDismiss = { answer(Choice.SKIP) },
            confirm = {
                DialogButton("Пропустить", { answer(Choice.SKIP) })
                DialogButton("Удалить", { answer(Choice.DELETE) }, danger = true)
            },
            dismiss = { DialogButton("Отменить всё", { answer(Choice.CANCEL) }) },
        ) {
            Column {
                Text("«${prompt.item.name}» нельзя переместить в корзину: ${prompt.reason.lowercase()}.", maxLines = 4, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(Spacing.xs))
                val folder = prompt.item.isDirectory && !prompt.item.isSymlink
                Text(if (folder) "Удалить папку со всем содержимым безвозвратно?" else "Удалить безвозвратно?", color = GlassColors.Danger)
                if (prompt.canApplyToAll) CheckRow(if (folder) "Для всех таких папок" else "Для всех таких файлов", all, { all = it })
            }
        }
        is Prompt.Password -> PasswordDialog(prompt.archiveName, prompt.retry, onDismiss = { answer(Choice.CANCEL) }) { answer(Choice.OK, it) }
    }
}

@Composable
private fun ConflictDialog(prompt: Prompt.Conflict, all: Boolean, onAll: (Boolean) -> Unit, answer: (Choice) -> Unit) {
    val folder = prompt.target.isDirectory
    val title = when {
        prompt.target.isSymlink -> "Это имя занято ссылкой"
        !prompt.sameType && folder -> "На месте файла папка"
        !prompt.sameType -> "На месте папки файл"
        folder -> "Такая папка уже есть"
        else -> "Такой файл уже есть"
    }
    GlassDialog(
        title = title,
        onDismiss = { answer(Choice.SKIP) },
        confirm = { DialogButton("Отменить всё", { answer(Choice.CANCEL) }, danger = true) },
    ) {
        Column {
            val first = remember { FocusRequester() }
            if (LocalRemoteNav.current) LaunchedEffect(prompt) { first.requestFocus() }
            Text("«${prompt.target.name}»", fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(Spacing.s))
            ChoiceCard(
                "Оставить оба", if (prompt.source.isDirectory) "Подобрать свободное имя для новой папки" else "Подобрать свободное имя для нового файла",
                modifier = Modifier.focusRequester(first), accent = true,
            ) { answer(Choice.KEEP_BOTH) }
            ChoiceCard("Пропустить", "Сохранить только имеющийся объект") { answer(Choice.SKIP) }
            when {
                !prompt.canReplace -> Unit
                !prompt.sameType -> ChoiceCard(
                    if (folder) "Заменить папку файлом" else "Заменить файл папкой",
                    if (folder) "Папка и всё её содержимое будут удалены без корзины" else "Имеющийся файл будет удалён без корзины",
                    danger = true,
                ) { answer(Choice.REPLACE) }
                folder -> ChoiceCard("Объединить", "Для совпадающих файлов можно выбрать действие отдельно") { answer(Choice.REPLACE) }
                else -> ChoiceCard("Заменить", "Записать новый файл поверх имеющегося") { answer(Choice.REPLACE) }
            }
            Spacer(Modifier.height(Spacing.xs))
            Compare(if (prompt.source.isDirectory) "Новая папка" else "Новый файл", prompt.source, prompt.target)
            Compare(when {
                prompt.target.isSymlink -> "Ссылка"
                folder -> "Имеющаяся папка"
                else -> "Имеющийся файл"
            }, prompt.target, prompt.source)
            if (prompt.canApplyToAll) CheckRow(if (folder) "Для всех таких папок" else "Для всех таких файлов", all, onAll)
        }
    }
}

@Composable
private fun Compare(label: String, item: FileItem, other: FileItem) {
    val notes = listOfNotNull(
        "новее".takeIf { item.modifiedMs > 0 && other.modifiedMs > 0 && item.modifiedMs - other.modifiedMs > 1000 },
        "больше".takeIf { !item.isDirectory && !other.isDirectory && item.sizeKnown && other.sizeKnown && item.sizeBytes > other.sizeBytes },
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        FileGlyph(item, 32.dp, thumbnails = true)
        Column(Modifier.padding(start = Spacing.s).weight(1f)) {
            Text(label + if (notes.isNotEmpty()) " — " + notes.joinToString(", ") else "", fontSize = 13.sp, color = if (notes.isNotEmpty()) GlassColors.Aqua else GlassColors.TextHigh)
            Text(
                listOfNotNull(if (item.isDirectory) null else item.displaySize(), formatDate(item.modifiedMs)).joinToString(" · "),
                fontSize = 12.sp,
                color = GlassColors.TextMid,
            )
        }
    }
}

// ------------------------------------------------------------------ архивы

@Composable
private fun CompressDialog(d: WsDialog.Compress, onAction: (WsAction) -> Unit) {
    var name by remember { mutableStateOf(d.suggested) }
    var format by remember { mutableStateOf(ArchiveFormat.ZIP) }
    var level by remember { mutableStateOf(CompressionLevel.NORMAL) }
    val password = remember { TextFieldState() }
    val error = Names.validate(name + format.extension)
    GlassDialog(
        title = "Сжать ${objectsLabel(d.paths.size.toLong())}",
        onDismiss = { onAction(WsAction.DismissDialog) },
        confirm = {
            DialogButton("Сжать", {
                val value = if (format.supportsPassword) password.text.toString() else null
                onAction(WsAction.Compress(d.paths, name.trim(), format, level, value))
            }, enabled = error == null, accent = true)
        },
        dismiss = { DialogButton("Отмена", { onAction(WsAction.DismissDialog) }) },
    ) {
        Column {
            GlassTextField(name, { name = it }, Modifier.fillMaxWidth(), label = "Имя архива", trailing = { Text(format.extension, color = GlassColors.TextMid, modifier = Modifier.padding(end = Spacing.s)) })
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
                GlassPasswordField(password, Modifier.fillMaxWidth(), placeholder = "Без пароля")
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
        options.forEach { (label, mime) ->
            val icon = when (mime) {
                "text/plain" -> GlassIcons.TextFile
                "image/*" -> GlassIcons.Image
                "audio/*" -> GlassIcons.Music
                "video/*" -> GlassIcons.Video
                "application/zip" -> GlassIcons.Archive
                "*/*" -> GlassIcons.Grid
                else -> GlassIcons.OpenWith
            }
            SheetAction(label, { onAction(WsAction.OpenWith(item.path, mime)) }, icon)
        }
        MenuDivider()
        SheetAction("Встроенный редактор", {
            onAction(WsAction.DismissDialog)
            onAction(WsAction.Edit(item.path))
        }, GlassIcons.Edit)
    }
}

// ------------------------------------------------------------------ вид и сортировка

@Composable
private fun ViewOptionsSheet(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val prefs = ui.prefs
    GlassSheet(
        title = "Вид и сортировка",
        onDismiss = { onAction(WsAction.DismissDialog) },
        leading = { Icon(GlassIcons.Sort, null, tint = GlassColors.Aqua) },
    ) {
        ModePicker(prefs.mode) { onAction(WsAction.SetViewMode(it)) }
        SectionLabel("Порядок файлов")
        BoxWithConstraints {
            val cols = if (maxWidth >= 348.dp * LocalDensity.current.fontScale) 2 else 1
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), maxItemsInEachRow = cols) {
                SortKey.entries.forEach { key ->
                    Box(Modifier.weight(1f)) {
                        RadioRow(key.label, prefs.sort.key == key, { onAction(WsAction.SetSort(prefs.sort.copy(key = key))) })
                    }
                }
            }
        }
        MenuDivider()
        SwitchRow("По убыванию", prefs.sort.descending, { onAction(WsAction.SetSort(prefs.sort.copy(descending = it))) })
        SwitchRow("Сначала папки", prefs.sort.foldersFirst, { onAction(WsAction.SetSort(prefs.sort.copy(foldersFirst = it))) })
        SwitchRow("Скрытые файлы", prefs.showHidden, { onAction(WsAction.ToggleHidden) }, subtitle = "Имена, начинающиеся с точки")
        SwitchRow("Миниатюры", prefs.thumbnails, { onAction(WsAction.ToggleThumbnails) }, subtitle = "Фото, видео, обложки, значки APK и PDF")
    }
}

// ------------------------------------------------------------------ свойства

@Composable
private fun PropertiesDialog(p: PropertiesUi, onAction: (WsAction) -> Unit) {
    val locale = LocalLocale.current.platformLocale
    val single = p.items.singleOrNull()
    GlassDialog(
        title = "Свойства",
        onDismiss = { onAction(WsAction.DismissDialog) },
        wide = true,
        confirm = { DialogButton("Закрыть", { onAction(WsAction.DismissDialog) }, accent = true) },
        dismiss = { DialogButton("Копировать путь", { onAction(WsAction.CopyPath(p.items.map { it.path })) }) },
    ) {
        SelectionContainer {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (single != null) FileGlyph(single, 56.dp, thumbnails = true) else app.glassfm.core.designsystem.FolderArt(56.dp)
                    Column(Modifier.padding(start = Spacing.m)) {
                        Text(p.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(p.type, color = GlassColors.TextMid, fontSize = 13.sp)
                    }
                }
                if (p.computing) ThinProgress(null, Modifier.padding(top = Spacing.m))
                SectionDivider("Основное", Modifier.padding(vertical = Spacing.m))
                p.location?.let { InfoRow("Расположение", it) }
                val size = p.sizeBytes
                when {
                    size != null -> InfoRow("Размер", formatExactBytes(size, locale) + if (p.computing) " …" else "")
                    p.computing -> InfoRow("Размер", "подсчёт…")
                    else -> InfoRow("Размер", "Неизвестен")
                }
                p.sizeError?.let { Text(it, color = GlassColors.Amber, fontSize = 13.sp) }
                if (p.files != null || p.dirs != null) {
                    InfoRow("Содержит", listOfNotNull(p.files?.let { "файлов: $it" }, p.dirs?.let { "папок: $it" }).joinToString(", "))
                }
                p.space?.let { (free, total) -> InfoRow("На томе", "свободно ${formatBytes(free, locale)} из ${formatBytes(total, locale)}") }
                p.modified?.let { InfoRow("Изменён", formatFullDate(it, locale)) }
                p.created?.takeIf { it != p.modified }?.let { InfoRow("Создан", formatFullDate(it, locale)) }
                p.accessed?.takeIf { it != p.modified }?.let { InfoRow("Открыт", formatFullDate(it, locale)) }
                p.permissions?.let { InfoRow("Права", it) }
                p.owner?.let { InfoRow("Владелец", it) }
                p.linkTarget?.let { InfoRow("Ссылка на", it) }
                p.trash?.let {
                    InfoRow("Удалён из", it.originalPath.ifEmpty { "неизвестно" })
                    InfoRow("Удалён", formatFullDate(it.deletedMs, locale))
                }
                if (p.media.isNotEmpty()) {
                    SectionDivider("Подробно", Modifier.padding(vertical = Spacing.m))
                    p.media.forEach { (k, v) -> InfoRow(k, v) }
                }
                if (p.breakdown.isNotEmpty()) {
                    SectionDivider("Состав", Modifier.padding(vertical = Spacing.m))
                    val total = p.breakdown.values.sum().coerceAtLeast(1)
                    p.breakdown.entries.sortedByDescending { it.value }.forEach { (c, b) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                            Icon(c.icon, null, Modifier.size(18.dp), tint = GlassColors.category(c))
                            Column(Modifier.padding(horizontal = Spacing.s).weight(1f)) {
                                Text(c.label, fontSize = 13.sp)
                                ThinProgress(b.toFloat() / total, Modifier.padding(top = Spacing.xs), color = GlassColors.category(c))
                            }
                            Text(formatBytes(b, locale), fontSize = 13.sp, color = GlassColors.TextMid)
                        }
                    }
                }
                if (single != null && !single.isDirectory && single.trash == null && !single.path.contains("!/")) {
                    SectionDivider("Контрольные суммы", Modifier.padding(vertical = Spacing.m))
                    when {
                        p.checksums.isNotEmpty() -> p.checksums.forEach { (name, sum) ->
                            Text(name, fontSize = 12.sp, color = GlassColors.TextMid)
                            Text(sum, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(bottom = Spacing.xs))
                        }
                        p.checksumProgress != null -> ThinProgress(p.checksumProgress.takeIf { single.sizeKnown })
                        else -> DialogButton("Вычислить MD5, SHA-1, SHA-256", { onAction(WsAction.ComputeChecksums) }, accent = true)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ операции

@Composable
private fun OperationsSheet(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val (current, finished) = ui.operations.sortedByDescending { it.startedMs }.partition {
        !it.progress.isFinished || it.kind == OpKind.RECOVERY
    }
    GlassSheet(
        title = "Операции",
        onDismiss = { onAction(WsAction.DismissDialog) },
        leading = { Icon(GlassIcons.Transfer, null, tint = GlassColors.Aqua) },
    ) {
        if (ui.operations.isEmpty() && ui.interrupted.isEmpty()) {
            Text("Сейчас ничего не выполняется", Modifier.padding(vertical = Spacing.l), color = GlassColors.TextMid)
        }
        current.forEach { op ->
            key(op.id) { OperationCard(op, onAction) }
        }
        if (ui.interrupted.isNotEmpty()) RecoveryList(ui.interrupted, onAction, focusFirst = current.isEmpty())
        finished.forEach { op ->
            key(op.id) { OperationCard(op, onAction) }
        }
    }
}

@Composable
fun OperationCard(op: OpSnapshot, onAction: (WsAction) -> Unit) {
    val p = op.progress
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).mutedCard().padding(Spacing.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(op.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val status = when (p.phase) {
                    OpPhase.QUEUED -> if (p.paused) "В очереди · на паузе" else "В очереди — начнётся после текущей"
                    OpPhase.PREPARING -> "Подсчёт: ${objectsLabel(p.totalItems)}"
                    OpPhase.WAITING -> "Ждёт вашего ответа"
                    OpPhase.PAUSED, OpPhase.RUNNING -> p.transferLabel()
                    OpPhase.DONE -> op.summary?.let { s ->
                        val outcome = when {
                            s.errors.isNotEmpty() -> "Завершено с ошибками"
                            op.kind == OpKind.RECOVERY && s.transfers.size == 1 ->
                                "Возвращено «${Paths.name(s.transfers.single().to)}»"
                            op.kind == OpKind.RECOVERY && s.transfers.isNotEmpty() ->
                                "Возвращены имена · ${s.transfers.size}"
                            else -> "Готово"
                        }
                        listOfNotNull(
                            outcome, s.recovered.takeIf { it > 0 }?.let { "добавлено $it" },
                            s.skipped.takeIf { it > 0 }?.let { "пропущено $it" },
                        ).joinToString(" · ")
                    } ?: "Готово"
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
                GlassIconButton(GlassIcons.Close, "Отменить операцию", { onAction(WsAction.CancelOp(op.id)) }, tint = GlassColors.Danger)
            }
        }
        if (!p.isFinished) {
            Spacer(Modifier.height(Spacing.xs))
            ThinProgress(p.fraction, color = if (p.paused) GlassColors.Violet else GlassColors.Aqua)
            p.current?.let { Text(it, Modifier.padding(top = Spacing.xs), fontSize = 12.sp, color = GlassColors.TextLow, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
        }
        op.summary?.errors?.takeIf { it.isNotEmpty() }?.let { errors ->
            errors.take(5).forEach { Text("• $it", fontSize = 12.sp, color = GlassColors.Amber, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (errors.size > 5) Text("и ещё ${errors.size - 5}", fontSize = 12.sp, color = GlassColors.TextMid)
        }
    }
}

// ------------------------------------------------------------------ меню объекта и справка

@Composable
private fun ItemMenuSheet(ui: WorkspaceUi, items: List<FileItem>, onAction: (WsAction) -> Unit) {
    val close = { onAction(WsAction.DismissDialog) }
    val item = items.singleOrNull()
    val totals = remember(items) { ItemTotals(items) }
    GlassSheet(
        title = item?.name ?: objectsLabel(items.size.toLong()),
        subtitle = listOfNotNull(
            item?.let { if (it.isDirectory) "Папка" else it.category.label },
            totals.sizeLabel,
        ).joinToString(" · ").ifBlank { null },
        onDismiss = close,
        leading = {
            if (item != null) FileGlyph(item, 44.dp, thumbnails = ui.prefs.thumbnails)
            else Icon(GlassIcons.SelectAll, null, Modifier.size(28.dp), tint = GlassColors.Aqua)
        },
    ) {
        ItemMenuContent(ui, items, onAction, close)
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
        Column {
            keys.forEach { (k, v) -> InfoRow(k, v) }
        }
    }
}

@Composable
private fun ChoiceCard(
    title: String, subtitle: String, modifier: Modifier = Modifier,
    accent: Boolean = false, danger: Boolean = false, onClick: () -> Unit,
) {
    val tint = when {
        danger -> GlassColors.Danger
        accent -> GlassColors.Aqua
        else -> GlassColors.Tint
    }
    Column(
        modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .focusRing(RoundedCornerShape(Radius.m))
            .clip(RoundedCornerShape(Radius.m))
            .background(tint.copy(alpha = if (accent || danger) 0.14f else 0.06f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (accent || danger) tint else GlassColors.TextHigh)
        Text(subtitle, fontSize = 13.sp, color = GlassColors.TextMid)
    }
}
