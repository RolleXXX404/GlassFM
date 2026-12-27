@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package harness

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.glassfm.core.designsystem.FolderArt
import app.glassfm.core.designsystem.GlassBackground
import app.glassfm.core.designsystem.GlassSnackbarHost
import app.glassfm.core.designsystem.GlassTheme
import app.glassfm.core.designsystem.LocalGlassTilt
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.StorageAccessScreen
import app.glassfm.core.designsystem.glass
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.OpKind
import app.glassfm.core.fs.OpPhase
import app.glassfm.core.fs.OpProgress
import app.glassfm.core.fs.Prompt
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.EditorPrefs
import app.glassfm.core.model.IndentMode
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.Location
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SmbShare
import app.glassfm.core.model.StorageAccess
import app.glassfm.core.model.StoragePage
import app.glassfm.core.model.ViewKind
import app.glassfm.core.model.ViewMode
import app.glassfm.feature.analytics.AnalyticsAction
import app.glassfm.feature.analytics.AnalyticsScreen
import app.glassfm.feature.browser.SearchScope
import app.glassfm.feature.browser.IncomingShare
import app.glassfm.feature.browser.SearchUi
import app.glassfm.feature.browser.SharesUi
import app.glassfm.feature.browser.WorkspaceScreen
import app.glassfm.feature.browser.WorkspaceScrollState
import app.glassfm.feature.browser.WsAction
import app.glassfm.feature.browser.WsDialog
import app.glassfm.feature.editor.CodeTool
import app.glassfm.feature.editor.EditorAppearance
import app.glassfm.feature.editor.EditorAction
import app.glassfm.feature.editor.EditorMatches
import app.glassfm.feature.editor.EditorPrompt
import app.glassfm.feature.editor.EditorQuestion
import app.glassfm.feature.editor.EditorReply
import app.glassfm.feature.editor.EditorScreen
import app.glassfm.feature.editor.EditorState
import app.glassfm.feature.editor.HtmlOutline
import app.glassfm.feature.editor.MatchOptions
import app.glassfm.feature.editor.OutlineState
import app.glassfm.feature.editor.ReadTarget
import app.glassfm.feature.editor.TextFormat
import app.glassfm.feature.settings.SettingsInfo
import app.glassfm.feature.settings.SettingsScreen
import app.glassfm.feature.viewer.AnimatedPainter
import app.glassfm.feature.viewer.ImageContent
import app.glassfm.feature.viewer.ImageView
import app.glassfm.feature.viewer.PageState
import app.glassfm.feature.viewer.PdfContent
import app.glassfm.feature.viewer.PdfImage
import app.glassfm.feature.viewer.PdfView
import app.glassfm.feature.viewer.PlayerUi
import app.glassfm.feature.viewer.SeekBar
import app.glassfm.feature.viewer.ViewerItem
import app.glassfm.feature.viewer.ViewerScreen
import app.glassfm.feature.viewer.ViewerUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.skia.EncodedImageFormat
import kotlin.coroutines.EmptyCoroutineContext

/** Таймеры и события работают на одном потоке и по тем же часам, что и кадры сцены. */
internal class FrameDispatcher {
    private val owner = Thread.currentThread()
    val dispatcher = StandardTestDispatcher()

    fun flush(timeMs: Long = dispatcher.scheduler.currentTime) {
        check(Thread.currentThread() === owner)
        val clock = dispatcher.scheduler
        clock.advanceTimeBy(timeMs - clock.currentTime)
        clock.runCurrent()
    }
}

/** Ищем по семантике и нажимаем в реальных координатах экрана, включая дочерние кнопки строки. */
private class Screen(
    width: Int = 360,
    height: Int = 760,
    content: @Composable () -> Unit,
) : AutoCloseable {
    private val ui = FrameDispatcher()
    private val scene = ImageComposeScene(width = width, height = height, density = Density(1f), coroutineContext = ui.dispatcher) {
        GlassTheme { GlassBackground(animated = false) { content() } }
    }
    private var time = 0L

    fun settle() {
        repeat(6) {
            ui.flush(time)
            scene.render(time * 1_000_000L).close()
            time += 250
        }
    }

    fun frame(): ByteArray = scene.render(time * 1_000_000L).use { image ->
        image.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes }
    }

    private fun SemanticsNode.walk(): List<SemanticsNode> = listOf(this) + children.flatMap { it.walk() }
    private fun SemanticsNode.labels(): List<String> =
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun button(label: String): SemanticsNode {
        val nodes = scene.semanticsOwners.flatMap { it.rootSemanticsNode.walk() }
        val buttons = nodes.filter { it.config.getOrNull(SemanticsActions.OnClick) != null }
        return buttons.lastOrNull { label in it.labels() && !it.boundsInWindow.isEmpty }
            ?: error("Нет кнопки «$label». Доступны ${buttons.map { it.labels() }}")
    }

    fun jumpTo(index: Int) {
        val lists = scene.semanticsOwners.flatMap { it.rootSemanticsNode.walk() }
            .filter { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null && !it.boundsInWindow.isEmpty }
        val target = lists.maxBy { it.boundsInWindow.width * it.boundsInWindow.height }
        check(target.config[SemanticsActions.ScrollToIndex].action?.invoke(index) == true)
        settle()
    }

    fun visible(label: String) = !button(label).boundsInWindow.isEmpty

    fun contains(label: String) = scene.semanticsOwners.any { owner ->
        owner.rootSemanticsNode.walk().any { label in it.labels() }
    }

    fun disabled(label: String) = SemanticsProperties.Disabled in button(label).config

    fun editorLayout(source: String? = null): androidx.compose.ui.text.TextLayoutResult {
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        val input = scene.semanticsOwners.flatMap { it.rootSemanticsNode.walk() }.first {
            it.config.getOrNull(SemanticsActions.SetText) != null && !it.boundsInWindow.isEmpty &&
                (source == null || it.config.getOrNull(SemanticsProperties.EditableText)?.text == source)
        }
        check(input.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
        return layouts.single()
    }

    private fun passwordField() = scene.semanticsOwners.flatMap { it.rootSemanticsNode.walk() }
        .single { SemanticsProperties.Password in it.config && !it.boundsInWindow.isEmpty }

    fun typePassword(value: String) {
        check(passwordField().config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
        settle()
    }

    fun protectedPassword() {
        val node = passwordField()
        check(node.config.getOrNull(SemanticsActions.CopyText)?.action == null)
        check(node.config.getOrNull(SemanticsActions.CutText)?.action == null)
    }

    fun seekSlider(): SemanticsNode = scene.semanticsOwners.flatMap { it.rootSemanticsNode.walk() }.first {
        it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null && !it.boundsInWindow.isEmpty
    }

    fun focus(label: String) {
        check(button(label).config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() == true)
        settle()
    }

    fun type(text: String, replacing: String? = null) {
        val field = scene.semanticsOwners.flatMap { it.rootSemanticsNode.walk() }
            .last {
                it.config.getOrNull(SemanticsActions.SetText) != null && !it.boundsInWindow.isEmpty &&
                    (replacing == null || it.config.getOrNull(SemanticsProperties.EditableText)?.text == replacing)
            }
        check(field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) == true)
        settle()
    }

    fun press(key: Key) {
        scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
        scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
        settle()
    }

    fun shortcut(key: Key, ctrl: Boolean = false, shift: Boolean = false) {
        scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown, isCtrlPressed = ctrl, isShiftPressed = shift))
        scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp, isCtrlPressed = ctrl, isShiftPressed = shift))
        settle()
    }

    fun tap(label: String) {
        val button = button(label)
        check(SemanticsProperties.Disabled !in button.config) { "Кнопка «$label» отключена" }
        tap(button.boundsInWindow.center)
    }

    fun tap(position: Offset) {
        scene.sendPointerEvent(PointerEventType.Press, position)
        time += 32
        ui.flush(time)
        scene.render(time * 1_000_000L).close()
        scene.sendPointerEvent(PointerEventType.Release, position)
        time += 32
        settle()
    }

    override fun close() {
        ui.flush()
        scene.close()
        ui.flush()
    }
}

private fun browserChecks() {
    val folder = homeItems.first()
    val pdf = homeItems.first { it.name.endsWith(".pdf") }
    val home = ui(pane(1, items = listOf(folder, pdf)))
    var state by mutableStateOf(home)
    val events = mutableListOf<WsAction>()
    fun expect(expected: WsAction) {
        check(events == listOf(expected)) { "Ожидалось $expected, получено $events" }
        events.clear()
    }
    Screen {
        WorkspaceScreen(state, { events += it }, snack())
    }.use { screen ->
        screen.settle()
        screen.tap(folder.name)
        expect(WsAction.Tap(1, folder))
        screen.tap("Открыть папку «${folder.name}»")
        expect(WsAction.DoubleTap(1, folder))
        screen.tap("Действия с «${pdf.name}»")
        expect(WsAction.SecondaryClick(1, pdf))

        for (mode in listOf(ViewMode.GRID, ViewMode.COMPACT, ViewMode.LIST)) {
            screen.tap("Переключить вид на «${mode.label}»")
            expect(WsAction.SetViewMode(mode))
            state = state.copy(settings = state.settings.copy(view = state.prefs.copy(mode = mode)))
            screen.settle()
        }
        screen.tap("Сортировка и вид")
        expect(WsAction.ShowDialog(WsDialog.ViewOptions))
        screen.tap("Поиск")
        expect(WsAction.OpenSearch)
        val query = SearchQuery("Отпуск", category = FileCategory.IMAGES, includeHidden = true)
        state = home.copy(search = SearchUi(1, query, SearchScope.VOLUME, HOME, showFilters = true))
        screen.settle()
        screen.tap("Сбросить фильтры")
        expect(WsAction.UpdateSearch(SearchQuery(query.text), SearchScope.HERE))
        state = home.copy(search = SearchUi(1, query, SearchScope.HERE, "sftp://nas/Photos", showFilters = true))
        screen.settle()
        check(screen.contains("Только имена") && !screen.contains("В тексте"))
        screen.tap("Скрытые")
        expect(WsAction.UpdateSearch(query.copy(includeHidden = false), SearchScope.HERE))
        state = home.copy(dialog = WsDialog.NewItem(true, "Новая папка"))
        screen.settle()
        screen.tap("Создать")
        expect(WsAction.Create(true, "Новая папка"))
        state = home.copy(dialog = WsDialog.Rename(pdf))
        screen.settle()
        check(screen.disabled("Готово"))
    }
    println("OK • файлы, вложенные кнопки, три вида, поиск, создание и переименование")
}

private fun scrollChecks() {
    val browser = ui(pane(1, items = List(80) { dir("Папка $it", it) }, sorted = false))
    val memory = WorkspaceScrollState()
    var visible by mutableStateOf(true)
    var mode by mutableStateOf(ViewMode.LIST)
    Screen {
        if (visible) {
            val state = browser.copy(settings = AppSettings(view = browser.prefs.copy(mode = mode)))
            WorkspaceScreen(state, {}, snack(), scrollState = memory)
        }
    }.use { screen ->
        screen.settle()
        screen.jumpTo(45)
        check(screen.visible("Папка 45"))
        visible = false
        screen.settle()
        visible = true
        screen.settle()
        check(screen.visible("Папка 45"))
        mode = ViewMode.GRID
        screen.settle()
        check(screen.visible("Папка 45"))
    }
    println("OK • позиция после возврата в обозреватель и переключения в сетку")
}

private fun remoteViewChecks() {
    val state = ui(pane(1))
    val events = mutableListOf<WsAction>()
    Screen(960, 540) {
        CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(state, { events += it }, snack()) }
    }.use { screen ->
        screen.settle()
        screen.focus("Сортировка и вид")
        screen.press(Key.DirectionRight)
        screen.press(Key.Enter)
        check(events == listOf(WsAction.SetViewMode(ViewMode.GRID))) { "Смена вида с пульта $events" }
        events.clear()
        screen.press(Key.DirectionLeft)
        screen.press(Key.Enter)
        check(events == listOf(WsAction.ShowDialog(WsDialog.ViewOptions))) { "Возврат к сортировке $events" }
        val rows = state.activePane.items.orEmpty()
        screen.focus(rows.first().name)
        for ((key, index) in listOf(Key.DirectionDown to 1, Key.DirectionUp to 0)) {
            events.clear()
            screen.press(key)
            screen.press(Key.Enter)
            check(events == listOf(WsAction.DoubleTap(1, rows[index]))) { "Выбор строки с пульта $events" }
        }
    }
    println("OK • все четыре стрелки и открытие выбранной строки с пульта")
}

private fun settingsChecks() {
    var settings by mutableStateOf(AppSettings())
    var hasSensor by mutableStateOf(true)
    val label = "Блики от гироскопа"
    Screen(width = 320) {
        SettingsScreen(settings, SettingsInfo("1", "Rust", "—", false, hasSensor), { settings = it(settings) }, {}, {})
    }.use { screen ->
        screen.settle()
        screen.tap(label)
        check(!settings.gyroHighlights && settings.liveBackground)
        screen.tap("Живой фон")
        screen.tap(label)
        check(settings.gyroHighlights && !settings.liveBackground)
        hasSensor = false
        screen.settle()
        check(screen.disabled(label))
    }
    println("OK • независимые настройки света и фона, отсутствие датчика")
}

private fun reflectionChecks() {
    val light = mutableStateOf(Offset.Zero)
    var enabled by mutableStateOf(true)
    var compositions = 0
    Screen(180, 180) {
        CompositionLocalProvider(LocalGlassTilt provides if (enabled) light else null) {
            Box(Modifier.padding(12.dp).glass(glow = true).padding(18.dp)) {
                FolderArt(100.dp)
            }
            SideEffect { compositions++ }
        }
    }.use { screen ->
        screen.settle()
        val initial = screen.frame()
        val baseline = compositions
        light.value = Offset(0.78f, -0.21f)
        screen.settle()
        check(!initial.contentEquals(screen.frame())) { "Наклон не повлиял на рисунок" }
        check(compositions == baseline) { "Наклон запустил перекомпоновку" }
        enabled = false
        screen.settle()
        val disabled = screen.frame()
        light.value = Offset(-0.44f, 0.68f)
        screen.settle()
        check(disabled.contentEquals(screen.frame())) { "Выключенный блик реагирует на датчик" }
    }
    println("OK • отражения перемещаются без перекомпоновки и останавливаются при отключении")
}

private fun undoChecks() {
    var answer: SnackbarResult? = null
    var underlying = 0
    Screen(320, 240) {
        Box(Modifier.fillMaxSize().clickable { underlying++ })
        val host = snack()
        LaunchedEffect(host) {
            answer = host.showSnackbar("Файл в корзине", "Отменить", duration = SnackbarDuration.Indefinite)
        }
        GlassSnackbarHost(host)
    }.use { screen ->
        screen.settle()
        val position = Offset(45f, 30f)
        screen.tap(position)
        check(underlying == 0) { "Касание сообщения попало на файл под ним" }
        screen.tap("Отменить")
        check(answer == SnackbarResult.ActionPerformed)
        screen.tap(position)
        check(underlying == 1) { "После закрытия сообщения список остался недоступен" }
    }
    println("OK • кнопка отмены в сообщении о результате операции")
}

private fun conflictChecks() {
    for (archive in listOf(false, true)) {
        val actions = mutableListOf<WsAction>()
        val state = folderConflict(archive)
        Screen(320, 600) {
            WorkspaceScreen(state, { actions += it }, snack())
        }.use { screen ->
            screen.settle()
            check(!screen.contains("Для всех таких файлов") && !screen.contains("Для всех таких папок"))
            check(screen.contains("Заменить папку файлом") == !archive)
            screen.tap("Оставить оба")
            check(actions == listOf(WsAction.AnswerPrompt(2, 32, Answer(Choice.KEEP_BOTH)))) { "Ответ при конфликте $actions" }
        }
    }
    val actions = mutableListOf<WsAction>()
    val state = folderConflict()
    Screen(960, 540) {
        CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(state, { actions += it }, snack()) }
    }.use { screen ->
        screen.settle()
        screen.press(Key.Enter)
        check(actions == listOf(WsAction.AnswerPrompt(2, 32, Answer(Choice.KEEP_BOTH)))) { "Начальный фокус при конфликте $actions" }
    }
    println("OK • защита папки при конфликте и безопасный первый выбор с пульта")
}

private fun serverChecks() {
    val actions = mutableListOf<WsAction>()
    val original = RemoteServer(
        "n", Protocol.WEBDAVS, "nas.local", port = 5006, user = "ivan", password = "первый",
        path = "docs", allowSelfSigned = true,
    )
    val state = ui(pane(1)).copy(dialog = WsDialog.ServerEdit(original))
    Screen(640, 890) { WorkspaceScreen(state, { actions += it }, snack()) }.use { screen ->
        fun saved(): RemoteServer {
            screen.tap("Подключить")
            return (actions.single() as WsAction.SaveServer).server.also { actions.clear() }
        }
        screen.settle()
        screen.protectedPassword()
        screen.type("work", replacing = "docs")
        check(saved() == original.copy(path = "work"))
        screen.tap("Показать пароль")
        screen.type("files.local", replacing = "nas.local")
        check(screen.contains("Показать пароль"))
        val moved = saved()
        check(moved.host == "files.local" && moved.password.isEmpty() && !moved.allowSelfSigned)
        screen.type("https://maria:p%40ss@other.local:443/photos", replacing = "files.local")
        val pasted = saved()
        check(pasted.password == "p@ss" && pasted.user == "maria" && pasted.host == "other.local")
        screen.type("alex", replacing = "maria")
        check(saved().password.isEmpty())
        screen.type("sftp://alex:test@nas.local:2222", replacing = "other.local")
        check(saved().password == "test")
        screen.type("2223", replacing = "2222")
        check(saved().password.isEmpty())
        screen.type("655360", replacing = "2223")
        check(screen.disabled("Подключить"))
        screen.type("https://test:второй@cloud.local", replacing = "nas.local")
        check(saved().password == "второй")
        screen.tap("Яндекс.Диск")
        check(saved().password.isEmpty())
    }
    val smb = RemoteServer("share", Protocol.SMB, "nas.local", user = "test")
    val shares = SharesUi.Loaded(listOf(SmbShare("Общая папка А")))
    val loaded = state.copy(dialog = WsDialog.ServerEdit(smb, shares = shares))
    Screen(640, 920) { WorkspaceScreen(loaded, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        check(screen.contains("Общая папка А"))
        screen.typePassword("обновлён")
        check(!screen.contains("Общая папка А"))
        screen.tap("Подключить")
        check((actions.single() as WsAction.SaveServer).server.password == "обновлён")
    }
    println("OK • смена подключения сбрасывает пароль, а его правка скрывает старый список общих папок")
}

private fun incomingChecks() {
    val actions = mutableListOf<WsAction>()
    var state by mutableStateOf(ui(pane(1, Location.Trash, emptyList())).copy(incoming = IncomingShare(3)))
    Screen(320, 580) { WorkspaceScreen(state, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        check(screen.disabled("Сохранить"))
        state = ui(pane(1)).copy(incoming = IncomingShare(3))
        screen.settle()
        check(screen.contains("3 файла"))
        screen.tap("Сохранить")
        check(actions == listOf(WsAction.SaveIncoming))
    }
    println("OK • сохранение присланных файлов доступно только в папке")
}

private fun filterChecks() {
    val actions = mutableListOf<WsAction>()
    val filtered = filteredPane()
    val state = ui(filtered)
    Screen(320, 620) { WorkspaceScreen(state, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        check(screen.contains("Нет совпадений") && !screen.contains("Корзина пуста"))
        screen.tap("Сбросить фильтр")
        check(actions == listOf(WsAction.SetFilter(null, 1))) { "Сброс в корзине $actions" }
    }
    actions.clear()
    val split = ui(pane(1), filteredPane(2, Location.Recent))
    Screen(800, 540) { WorkspaceScreen(split, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        screen.tap("Сбросить фильтр")
        check(actions == listOf(WsAction.SetFilter(null, 2))) { "Сброс в другой панели $actions" }
    }
    actions.clear()
    Screen(960, 540) {
        CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(state, { actions += it }, snack()) }
    }.use { screen ->
        screen.settle()
        screen.press(Key.DirectionDown)
        screen.press(Key.Enter)
        check(actions == listOf(WsAction.SetFilter(null, 1))) { "Сброс с пульта $actions" }
    }
    println("OK • сброс фильтра в корзине, во второй панели и с пульта")
}

private fun passwordChecks() {
    val actions = mutableListOf<WsAction>()
    val home = ui(pane(1))
    val progress = OpProgress(OpPhase.WAITING, prompt = Prompt.Password("архив.zip", true))
    fun waiting(id: Long) = home.copy(operations = listOf(op(5, OpKind.EXTRACT, "Архив", progress.copy(promptId = id))))
    var state by mutableStateOf(waiting(1))
    Screen { WorkspaceScreen(state, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        check(screen.disabled("Открыть"))
        screen.type("первый")
        screen.protectedPassword()
        screen.tap("Показать пароль")
        check(!screen.disabled("Открыть") && screen.contains("Скрыть пароль"))
        screen.protectedPassword()
        state = waiting(2)
        screen.settle()
        check(screen.disabled("Открыть") && screen.contains("Показать пароль"))
        screen.type("второй")
        screen.tap("Открыть")
        check(actions == listOf(WsAction.AnswerPrompt(5, 2, Answer(Choice.OK, password = "второй"))))
        state = home.copy(dialog = WsDialog.ArchivePassword("/a/архив.zip", false))
        screen.settle()
        screen.type("третий")
        state = home.copy(dialog = WsDialog.ArchivePassword("/b/архив.zip", false))
        screen.settle()
        check(screen.disabled("Открыть"))
    }
    println("OK • повторный запрос пароля и одноимённые архивы не наследуют ввод")
}

private fun storageChecks() {
    for (unavailable in listOf(false, true)) {
        val actions = mutableListOf<String>()
        Screen(960, 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                StorageAccessScreen(
                    StorageAccess(true, 30, false, false), "Glass FM", null, unavailable,
                    onOpen = { actions += it.name },
                    onRecheck = { actions += "check" },
                    onLimited = { actions += "limited" },
                )
            }
        }.use { screen ->
            screen.settle()
            screen.press(Key.Enter)
            repeat(3) {
                screen.press(Key.DirectionDown)
                screen.press(Key.Enter)
            }
            repeat(3) {
                screen.press(Key.DirectionUp)
                screen.press(Key.Enter)
            }
            val down = listOf(StoragePage.APP_DETAILS.name, StoragePage.APPLICATIONS.name, "check", "limited")
            val expected = down + down.dropLast(1).reversed()
            check(actions == expected) { "Действия с пульта: $actions, ожидалось $expected" }
        }
    }
    println("OK • начальный фокус и все действия с пульта на экране доступа к файлам")
}

private fun frameDispatcherChecks() {
    val owner = Thread.currentThread()
    val ui = FrameDispatcher()
    val events = mutableListOf<Thread>()
    val timer = Thread {
        ui.dispatcher.dispatch(EmptyCoroutineContext) { events += Thread.currentThread() }
    }
    timer.start()
    timer.join()
    check(events.isEmpty())
    ui.flush()
    ui.flush()
    check(events == listOf(owner))
    val scope = CoroutineScope(ui.dispatcher)
    val cancelled = scope.launch { delay(10); error("Отменённый таймер сработал") }
    scope.launch { delay(25); events += Thread.currentThread() }
    ui.flush()
    cancelled.cancel()
    ui.flush(24)
    check(events == listOf(owner))
    ui.flush(25)
    ui.flush(100)
    check(events == listOf(owner, owner))
    println("OK • отложенное действие выполняется один раз на потоке отрисовки")
}

private fun reviewChecks() {
    val actions = mutableListOf<WsAction>()
    val state = ui(pane(1)).copy(dialog = WsDialog.StorageReview)
    Screen { WorkspaceScreen(state, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        for (kind in app.glassfm.core.model.ReviewKind.entries) {
            actions.clear()
            screen.tap(kind.label)
            check(actions == listOf(WsAction.DismissDialog, WsAction.Open(Location.Review(kind)))) { actions }
        }
    }
    Screen(960, 540) {
        CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(state, { actions += it }, snack()) }
    }.use { screen ->
        screen.settle()
        for ((i, kind) in app.glassfm.core.model.ReviewKind.entries.withIndex()) {
            actions.clear()
            if (i > 0) screen.press(Key.DirectionDown)
            screen.press(Key.Enter)
            check(actions == listOf(WsAction.DismissDialog, WsAction.Open(Location.Review(kind)))) { actions }
        }
        actions.clear()
        screen.press(Key.DirectionDown)
        screen.press(Key.Enter)
        check(actions == listOf(WsAction.FindDuplicates(HOME))) { actions }
    }
    println("OK • подборки открываются касанием и с пульта без выбора или удаления файлов")
}

private fun recoveryChecks() {
    val actions = mutableListOf<WsAction>()
    val (backup, copy, review) = recoveryExamples()
    val base = ui(pane(1)).copy(interrupted = listOf(copy))
    var state by mutableStateOf(base)
    Screen(412, 892) { WorkspaceScreen(state, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        screen.tap("Незавершённые операции · 1")
        check(actions.removeLast() == WsAction.ShowDialog(WsDialog.Operations))
        state = base.copy(dialog = WsDialog.Operations)
        screen.settle()
        screen.tap("Открыть папку")
        check(actions.removeLast() == WsAction.OpenRecoveryFolder(copy.id))
        screen.tap("Показать состав")
        check(actions.removeLast() == WsAction.ShowRecoveryFiles(copy.id))
        state = recoveryFilesExample(rename = false, count = 12)
        screen.settle()
        check(screen.contains("IMG_20261222_132011.jpg"))
        screen.tap("К операциям")
        check(actions.removeLast() == WsAction.DismissDialog)
        state = base.copy(dialog = WsDialog.Operations)
        screen.settle()
        screen.tap("Докопировать")
        check(actions.removeLast() == WsAction.RecoverOperation(copy.id))
        state = state.copy(interrupted = listOf(copy.copy(busy = true)))
        screen.settle()
        check(!screen.contains("Докопировать"))
        check(screen.disabled("Убрать запись из журнала"))
        state = state.copy(interrupted = listOf(backup))
        screen.settle()
        screen.tap("Вернуть прежнюю версию")
        check(actions.removeLast() == WsAction.RecoverOperation(backup.id))
        screen.tap("Убрать запись из журнала")
        check(screen.contains("Отмена"))
        state = state.copy(interrupted = listOf(review))
        screen.settle()
        check(!screen.contains("Отмена") && !screen.contains("Докопировать") && !screen.contains("Вернуть прежнюю версию"))
        screen.tap("Убрать запись из журнала")
        screen.tap("Убрать запись")
        check(actions == listOf(WsAction.ForgetRecovery(review.id))) { actions }
    }
    actions.clear()
    Screen(960, 540) {
        CompositionLocalProvider(LocalRemoteNav provides true) {
            WorkspaceScreen(state, { actions += it }, snack())
        }
    }.use { screen ->
        screen.settle()
        screen.press(Key.Enter)
        check(actions == listOf(WsAction.OpenRecoveryFolder(review.id))) { "Первое ОК в журнале должно открыть папку · $actions" }
        actions.clear()
        screen.focus("Убрать запись из журнала")
        screen.press(Key.Enter)
        check(screen.contains("Отмена"))
        screen.press(Key.Enter)
        check(!screen.contains("Отмена") && actions.isEmpty()) { "Первое ОК должно сохранить запись · $actions" }
    }
    val big = recoveryFilesExample(count = 2048)
    Screen(960, 540) {
        CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(big, { actions += it }, snack()) }
    }.use { screen ->
        screen.settle()
        check(screen.contains("Скрытое имя · .glassfm-rename-18235407324-0"))
        screen.jumpTo(2047)
        check(screen.contains("Новое имя · Северное сияние 2048.jpg"))
        screen.press(Key.Enter)
        check(actions == listOf(WsAction.DismissDialog)) { actions }
    }
    println("OK • журнал операций, возврат версии, докопирование, 2048 имён и безопасная отмена с пульта")
}

private fun duplicateChecks() {
    val actions = mutableListOf<WsAction>()
    val sample = duplicateExample()
    var review by mutableStateOf(sample.copy(selected = emptySet()))
    val home = ui(pane(1))
    Screen(412, 892) { WorkspaceScreen(home.copy(dialog = review), { actions += it }, snack()) }.use { screen ->
        screen.settle()
        check(!screen.contains("В корзину"))
        screen.tap("Выбрать все копии")
        check(actions == listOf(WsAction.SelectCopies(77))) { actions }
        actions.clear()
        screen.tap("Путешествие (1).mp4")
        check(actions == listOf(WsAction.SelectCopies(77, sample.selected.single()))) { actions }
        actions.clear()
        review = sample
        screen.settle()
        screen.tap("В корзину")
        check(actions == listOf(WsAction.TrashCopies(77))) { actions }
        actions.clear()
        review = sample.copy(confirmation = 78)
        screen.settle()
        screen.tap("Переместить")
        check(actions == listOf(WsAction.TrashCopies(77, 78))) { actions }
    }
    actions.clear()
    Screen(960, 540) {
        CompositionLocalProvider(LocalRemoteNav provides true) {
            WorkspaceScreen(home.copy(dialog = review), { actions += it }, snack())
        }
    }.use { screen ->
        screen.settle()
        screen.press(Key.Enter)
        check(actions == listOf(WsAction.DismissDialog)) { "Первое ОК должно отменять перенос: $actions" }
    }
    println("OK • выбор копий, отдельное подтверждение и начальный фокус на отмене с пульта")
}

private fun favoriteChecks() {
    val actions = mutableListOf<WsAction>()
    val f = file("билет.pdf", 1024, parent = "$HOME/Download")
    val second = file("план.txt", 456)
    val rows = listOf(f, second)
    val base = ui(pane(1, items = rows))
    var state by mutableStateOf(base.copy(dialog = WsDialog.ItemMenu(rows)))
    Screen(412, 892) { WorkspaceScreen(state, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        screen.tap("В избранное")
        val paths = rows.map { it.path }
        check(actions.last() == WsAction.MarkFiles(paths, true)) { actions }
        actions.clear()
        state = base.copy(settings = base.settings.copy(favoriteFiles = paths.toSet()))
        screen.settle()
        check(screen.contains("В избранном"))
        state = state.copy(dialog = WsDialog.FavoriteFiles())
        screen.settle()
        screen.tap("билет.pdf")
        check(actions == listOf(WsAction.OpenFavorite(f.path))) { actions }
        actions.clear()
        screen.tap("Показать «план.txt» в папке")
        check(actions == listOf(WsAction.DismissDialog, WsAction.ShowInFolder(second.path))) { actions }
        actions.clear()
        screen.tap("Убрать «билет.pdf» из избранного")
        check(actions == listOf(WsAction.MarkFiles(listOf(f.path), false))) { actions }
        actions.clear()
        state = state.copy(dialog = WsDialog.FavoriteFiles(opening = f.path))
        screen.settle()
        check(screen.disabled("Убрать «билет.pdf» из избранного"))
    }
    val tv = favoriteExample()
    Screen(960, 540) {
        CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(tv, { actions += it }, snack()) }
    }.use { screen ->
        screen.settle()
        screen.press(Key.Enter)
        val first = tv.settings.favoriteFiles.minWith(String.CASE_INSENSITIVE_ORDER)
        check(actions == listOf(WsAction.OpenFavorite(first))) { actions }
    }
    println("OK • отметки группы файлов, открытие, переход в папку, снятие звезды и ОК на ТВ")
}

private fun analyticsChecks() {
    val state = manyFolders()
    val actions = mutableListOf<AnalyticsAction>()
    Screen {
        AnalyticsScreen(state, { actions += it })
    }.use { screen ->
        screen.settle()
        check(screen.contains("Хранилище"))
        screen.jumpTo(62)
        check(screen.contains("Показать ещё 65"))
        screen.tap("Показать ещё 65")
        screen.jumpTo(126)
        check(screen.contains("Папка 125"))
        screen.tap("Папка 125")
        check(actions == listOf(AnalyticsAction.Drill("$HOME/Папка 125"))) { actions }
        screen.jumpTo(1)
        screen.tap("Свернуть")
        screen.jumpTo(62)
        check(screen.contains("Показать ещё 65"))
        screen.jumpTo(1)
        screen.tap("Все (125)")
        screen.jumpTo(62)
        check(screen.contains("Папка 61"))
    }
    println("OK • показ всех 125 папок, переход в последнюю и сворачивание без нового анализа")
}

private fun deletionChecks() {
    val base = ui(pane(1, items = homeItems.take(3)))
    val actions = mutableListOf<WsAction>()
    var question by mutableStateOf(WsDialog.ConfirmDelete(false))
    Screen(320, 620) {
        WorkspaceScreen(base.copy(dialog = question), { actions += it }, snack())
    }.use { screen ->
        screen.settle()
        check(screen.disabled("Удалить") && screen.contains("Проверяем список файлов…"))
        question = WsDialog.ConfirmDelete(false, 2, listOf("a", "b"), 1)
        screen.settle()
        check(!screen.disabled("Удалить") && screen.contains("• a"))
        screen.tap("Удалить")
        check(actions == listOf(WsAction.ConfirmDeletion(question)))
    }
    for (empty in listOf(false, true)) {
        actions.clear()
        question = WsDialog.ConfirmDelete(empty)
        Screen(820, 460) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                WorkspaceScreen(base.copy(dialog = question), { actions += it }, snack())
            }
        }.use { screen ->
            screen.settle()
            question = WsDialog.ConfirmDelete(empty, 1, listOf("a"))
            screen.settle()
            screen.press(Key.Enter)
            check(actions == listOf(WsAction.DismissDialog)) { "Первое ОК должно отменять удаление: $actions" }
        }
    }
    println("OK • удаление заблокировано до проверки, ОК на пульте отменяет удаление и очистку")
}

private fun encodingChecks() {
    val prompt = EditorPrompt(EditorQuestion.USE_UTF8)
    val state = EditorState("$HOME/note.txt", loading = false, modified = true, prompt = prompt,
        format = TextFormat("windows-1251", false, "\r\n"))
    val actions = mutableListOf<EditorAction>()
    Screen(320, 570) {
        EditorScreen(
            state, androidx.compose.runtime.remember { androidx.compose.foundation.text.input.TextFieldState("Текст 🌅") },
            { actions += it }, snack(),
        )
    }.use { screen ->
        screen.settle()
        check(actions.isEmpty())
        screen.tap("Отмена")
        check(actions == listOf(EditorAction.Answer(prompt, EditorReply.CANCEL)))
        actions.clear()
        screen.tap("Сохранить в UTF-8")
        check(actions == listOf(EditorAction.Answer(prompt, EditorReply.CONFIRM)))
    }
    println("OK • смена Windows-1251 на UTF-8 требует отдельного согласия")
}

private fun editorFindChecks() {
    val home = EditorState("search.html", loading = false, findOpen = true, find = "href", matches = EditorMatches.find("href", "href"))
    var state by mutableStateOf(home)
    val actions = mutableListOf<EditorAction>()
    Screen(360, 720) {
        EditorScreen(state, androidx.compose.runtime.remember { androidx.compose.foundation.text.input.TextFieldState("href") },
            { actions += it }, snack())
    }.use { screen ->
        screen.settle()
        screen.tap("Учитывать регистр")
        check(actions.removeLast() == EditorAction.Options(MatchOptions(matchCase = true)))
        screen.tap("Слово целиком")
        check(actions.removeLast() == EditorAction.Options(MatchOptions(wholeWords = true)))
        screen.tap("Заменить")
        check(actions.removeLast() == EditorAction.ToggleReplace)
        state = home.copy(replaceOpen = true, replacement = "src")
        screen.settle()
        screen.tap("Заменить совпадение")
        check(actions.removeLast() == EditorAction.ReplaceNext)
        screen.tap("Все")
        check(actions.removeLast() == EditorAction.ReplaceAll)
        val source = "a\n".repeat(700) + "хвост"
        val rows = app.glassfm.feature.editor.IndexedLines.build(source)
        state = home.copy(readOnly = true, lines = rows, find = "хвост",
            matches = EditorMatches.find(source, "хвост"), readTarget = ReadTarget(1400, 700))
        screen.settle()
        check(!screen.contains("Заменить") && !screen.contains("Сохранить"))
        check(screen.contains("хвост") && screen.contains("Совпадения 1 / 1"))
    }
    val prompt = EditorPrompt(EditorQuestion.REPLACE_ALL, 25)
    Screen(1024, 576) {
        CompositionLocalProvider(LocalRemoteNav provides true) {
            EditorScreen(home.copy(replaceOpen = true, prompt = prompt), androidx.compose.runtime.remember {
                androidx.compose.foundation.text.input.TextFieldState("href")
            }, { actions += it }, snack())
        }
    }.use { screen ->
        screen.settle()
        screen.press(Key.Enter)
        check(actions == listOf(EditorAction.Answer(prompt, EditorReply.CANCEL))) { actions }
    }
    println("OK • регистр, целые слова, просмотр хвоста, выбор замены и отмена с пульта")
}

private fun editorAppearanceChecks() {
    val home = EditorState("index.html", loading = false)
    var state by mutableStateOf(home)
    val cursor = androidx.compose.ui.text.TextRange(4, 1)
    val input = androidx.compose.foundation.text.input.TextFieldState("hello", cursor)
    val actions = mutableListOf<EditorAction>()
    Screen(320, 620) { EditorScreen(state, input, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        val original = screen.editorLayout().layoutInput.style.fontSize
        screen.tap("Меню редактора")
        screen.tap("Шрифт и отступы")
        screen.tap("A+")
        screen.tap("4 пробела")
        screen.tap("Отмена")
        check(actions.isEmpty() && screen.editorLayout().layoutInput.style.fontSize == original)
        screen.tap("Меню редактора")
        screen.tap("Шрифт и отступы")
        screen.tap("A+")
        screen.tap("4 пробела")
        screen.tap("Применить")
        check(actions == listOf(EditorAction.Configure(16, IndentMode.FOUR))) { actions }
        state = home.copy(prefs = EditorPrefs(textSize = 16, indent = IndentMode.FOUR))
        screen.settle()
        check(screen.editorLayout().layoutInput.style.fontSize.value == 16f)
        check(input.text.toString() == "hello" && input.selection == cursor)
    }
    Screen(1024, 576) {
        CompositionLocalProvider(LocalRemoteNav provides true) {
            EditorAppearance(EditorPrefs(textSize = EditorPrefs.MAX_SIZE), {}, { actions += it })
        }
    }.use { screen ->
        screen.settle()
        check(screen.disabled("A+"))
        screen.press(Key.Enter)
        check(!screen.disabled("A+"))
        screen.tap("Применить")
        check(actions.last() == EditorAction.Configure(EditorPrefs.MAX_SIZE - 1, IndentMode.TWO))
    }
    println("OK • изменение и отмена размера текста, отступы, выделение и управление с пульта")
}

private fun codeToolChecks() {
    val home = EditorState("index.html", loading = false)
    var state by mutableStateOf(home)
    val input = androidx.compose.foundation.text.input.TextFieldState("hello")
    val actions = mutableListOf<EditorAction>()
    Screen(320, 620) { EditorScreen(state, input, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        check(screen.contains("Угловые скобки")) { "В HTML нет панели символов" }
        screen.tap("Угловые скобки")
        check(actions.removeLast() == EditorAction.Code(CodeTool.ANGLES))
        screen.press(Key.Tab)
        screen.shortcut(Key.Tab, shift = true)
        screen.shortcut(Key.D, ctrl = true)
        screen.shortcut(Key.Slash, ctrl = true)
        check(actions == listOf(CodeTool.INDENT, CodeTool.OUTDENT, CodeTool.DUPLICATE, CodeTool.COMMENT).map { EditorAction.Code(it) }) { actions }
        actions.clear()
        screen.tap("Меню редактора")
        screen.tap("Панель кода")
        check(actions.removeLast() == EditorAction.ToggleCodeBar)
        state = home.copy(prefs = EditorPrefs(codeBar = false))
        screen.settle()
        check(!screen.contains("Угловые скобки"))
        state = home.copy(findOpen = true)
        screen.settle()
        check(!screen.contains("Угловые скобки"))
        state = EditorState("note.txt", loading = false)
        screen.settle()
        check(!screen.contains("Угловые скобки"))
    }
    Screen(1024, 576) {
        CompositionLocalProvider(LocalRemoteNav provides true) {
            EditorScreen(home, input, { actions += it }, snack())
        }
    }.use { screen ->
        screen.settle()
        screen.focus("Увеличить отступ")
        screen.press(Key.DirectionRight)
        screen.press(Key.Enter)
        check(actions == listOf(EditorAction.Code(CodeTool.OUTDENT))) { actions }
    }
    println("OK • панель кода, ввод с клавиатуры, отключение и управление с пульта")
}

private fun editorResultChecks() {
    val source = "<i id='xy'>a</i>".repeat(480) + "<h2 id='end'>Финиш</h2>"
    val tail = source.indexOf("<h2")
    val at = source.indexOf("Финиш")
    for (wrap in listOf(true, false)) {
        val home = EditorState("index.html", loading = false, prefs = EditorPrefs(wrap = wrap),
            findOpen = true, find = "Финиш", matches = EditorMatches.find(source, "Финиш"))
        val input = androidx.compose.foundation.text.input.TextFieldState(source, androidx.compose.ui.text.TextRange(0))
        val expected = androidx.compose.ui.text.TextRange(at, at + 5)
        Screen(360, 640) {
            EditorScreen(home, input, { action ->
                check(action == EditorAction.FindNext(false)) { action }
                input.edit { selection = expected }
            }, snack())
        }.use { screen ->
            screen.settle()
            check(screen.editorLayout(source).layoutInput.text.spanStyles.none { it.start == tail })
            screen.tap("Следующее совпадение")
            screen.settle()
            val rendered = screen.editorLayout(source).layoutInput.text
            check(rendered.text == source && input.selection == expected)
            check(rendered.spanStyles.any { it.start == tail }) { "У найденного тега пропала подсветка. Перенос — $wrap" }
        }
    }
    println("OK • найденный тег в конце плотного HTML подсвечен с переносом и без него")
}

private fun editorCodeChecks() {
    val html = "<h1 id=\"sky\">Небо 🌅</h1>"
    val input = androidx.compose.foundation.text.input.TextFieldState(html)
    val actions = mutableListOf<EditorAction>()
    val home = EditorState("index.html", loading = false)
    var state by mutableStateOf(home)
    Screen(412, 800) { EditorScreen(state, input, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        val rendered = screen.editorLayout().layoutInput.text
        check(rendered.text == html && input.text.toString() == html)
        check(rendered.spanStyles.isNotEmpty()) { "HTML показан без подсветки" }
        screen.tap("Меню редактора")
        screen.tap("Подсветка кода")
        check(actions.removeLast() == EditorAction.ToggleSyntax)
        state = home.copy(prefs = EditorPrefs(syntax = false))
        screen.settle()
        check(screen.editorLayout().layoutInput.text.spanStyles.isEmpty())
        check(input.text.toString() == html)
        screen.tap("Меню редактора")
        screen.tap("Структура HTML")
        check(actions.removeLast() == EditorAction.OpenOutline)
        val source = "<section id='a'></section>".repeat(40) + html
        val info = OutlineState(HtmlOutline.read(source))
        state = home.copy(outline = info)
        screen.settle()
        screen.type("Небо", replacing = "")
        screen.tap("<h1> #sky · Небо 🌅")
        check(actions.removeLast() == EditorAction.GoToEntry(info, 40))
    }
    val first = OutlineState(HtmlOutline.read(html))
    Screen(1024, 576) {
        CompositionLocalProvider(LocalRemoteNav provides true) {
            EditorScreen(home.copy(outline = first), input, { actions += it }, snack())
        }
    }.use { screen ->
        screen.settle()
        screen.press(Key.Enter)
        check(actions == listOf(EditorAction.GoToEntry(first, 0))) { actions }
    }
    val dense = "<i a='2'>X</i>".repeat(550) + "<h2 id='end'>Финиш</h2>"
    val tail = dense.indexOf("<h2")
    val last = androidx.compose.foundation.text.input.TextFieldState(dense, androidx.compose.ui.text.TextRange(tail))
    Screen(360, 640) { EditorScreen(home.copy(reveal = 1), last, {}, snack()) }.use { screen ->
        screen.settle()
        val layout = screen.editorLayout()
        check(layout.layoutInput.text.spanStyles.any { it.start == tail }) { "Видимый конец части остался без подсветки" }
        check(last.text.toString() == dense && last.selection.start == tail)
    }
    println("OK • цвета не меняют HTML, фильтрация структуры сохраняет адрес раздела, переход с пульта")
}

private fun editorNavigationChecks() {
    val doc = app.glassfm.feature.editor.EditorDocument.build("one\n🌇two\nthree")
    val home = EditorState("page.html", loading = false, page = doc.page(0))
    val actions = mutableListOf<EditorAction>()
    Screen(360, 720) {
        EditorScreen(home, androidx.compose.runtime.remember {
            androidx.compose.foundation.text.input.TextFieldState(doc.fullText(), androidx.compose.ui.text.TextRange(0))
        }, { actions += it }, snack())
    }.use { screen ->
        screen.settle()
        screen.tap("Меню редактора")
        screen.tap("Номера строк")
        check(actions.removeLast() == EditorAction.ToggleNumbers)
        screen.tap("Меню редактора")
        screen.tap("Перейти к строке")
        screen.type("4", replacing = "1")
        check(screen.disabled("Перейти"))
        screen.type("2", replacing = "4")
        screen.type("3", replacing = "")
        screen.tap("Перейти")
        check(actions == listOf(EditorAction.Jump(2, 3))) { actions }
    }
    actions.clear()
    var changed by mutableStateOf(home.copy(modified = true))
    Screen(320, 620) {
        EditorScreen(changed, androidx.compose.runtime.remember {
            androidx.compose.foundation.text.input.TextFieldState(doc.fullText())
        }, { actions += it }, snack())
    }.use { screen ->
        screen.settle()
        check(screen.visible("Сохранить"))
        screen.tap("Меню редактора")
        screen.tap("Найти")
        check(actions.removeLast() == EditorAction.ToggleFind)
        changed = changed.copy(findOpen = true)
        screen.settle()
        check(screen.visible("Закрыть поиск"))
        screen.tap("Меню редактора")
        screen.tap("Сохранить")
        check(actions == listOf(EditorAction.Save)) { actions }
    }
    println("OK • номера строк, проверка границ и переход к столбцу через меню")
}

private fun editorPageChecks() {
    val doc = app.glassfm.feature.editor.EditorDocument.build("x".repeat(8192) + "вторая")
    val actions = mutableListOf<EditorAction>()
    val state = EditorState("$HOME/large.html", loading = false, page = doc.page(0))
    Screen(360, 720) {
        EditorScreen(
            state, androidx.compose.runtime.remember { androidx.compose.foundation.text.input.TextFieldState(doc.text(state.page!!)) },
            { actions += it }, snack(),
        )
    }.use { screen ->
        screen.settle()
        check(screen.contains("Следующая часть")) { "Нет перехода к остальному HTML" }
        check(screen.disabled("Предыдущая часть"))
        screen.tap("Следующая часть")
        check(actions == listOf(EditorAction.Page(1))) { actions }
    }
    val field = androidx.compose.foundation.text.input.TextFieldState("before")
    val short = state.copy(page = app.glassfm.feature.editor.EditorDocument.build("before").page(0))
    actions.clear()
    Screen(320, 650) { EditorScreen(short, field, { actions += it }, snack()) }.use { screen ->
        screen.settle()
        screen.type("abc\n".repeat(900))
        check(field.text.toString() == "before" && actions.size == 1) { "Большая вставка попала в поле одним блоком" }
        val proposed = actions.single() as EditorAction.LargeInput
        check(proposed.original == "before" && proposed.value == "abc\n".repeat(900))
    }
    println("OK • навигация редактора и ограниченная разметка при большой вставке")
}

private fun lineViewerChecks() {
    val rows = app.glassfm.feature.editor.IndexedLines.build("Начало\n" + "Ж".repeat(160_000) + "\nКонец файла")
    val state = EditorState("$HOME/events.log", loading = false, readOnly = true,
        format = TextFormat("UTF-8", false, "\n"), lines = rows)
    Screen {
        EditorScreen(
            state, androidx.compose.runtime.remember { androidx.compose.foundation.text.input.TextFieldState() }, {}, snack(),
        )
    }.use { screen ->
        screen.settle()
        check(screen.contains("Строк: 3"))
        screen.jumpTo(rows.rowCount - 1)
        check(screen.contains("Конец файла") && screen.contains("Строк: 3"))
    }
    println("OK • просмотр длинной строки сохраняет нумерацию и прокручивается до конца")
}

private fun animationChecks() {
    val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }
    val running = mutableSetOf<Int>()
    val started = mutableListOf<Int>()
    val seen = mutableSetOf<Int>()
    val items = List(1000) { ViewerItem("/$it.gif", "$it.gif", ViewKind.IMAGE) }
    val index = 970
    val nearby = index - 1..index + 1
    val ui = ViewerUi(items, index, nearby.associate { items[it].path to PageState.Ready(items[it].path) })
    val images = nearby.associateWith { n ->
        val painter = object : Painter(), AnimatedPainter {
            override val intrinsicSize = Size(64f, 64f)
            override fun DrawScope.onDraw() = Unit
            override fun start() {
                check(running.add(n))
                started += n
            }
            override fun stop() { running.remove(n) }
        }
        ImageContent(painter, 64, 64)
    }
    var visible by mutableStateOf(true)
    owner.lifecycle.currentState = Lifecycle.State.RESUMED
    Screen {
        CompositionLocalProvider(LocalLifecycleOwner provides owner) {
            ViewerScreen(ui, {}, page = { item, _, zoom, i ->
                check(item == items[i])
                seen += i
                ImageView(images.getValue(i), zoom, active = visible && i == ui.index) {}
            })
        }
    }.use { screen ->
        screen.settle()
        check(seen == nearby.toSet()) { seen }
        check(running == setOf(index) && started == listOf(index))
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        screen.settle()
        check(running.isEmpty())
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        screen.settle()
        check(running == setOf(index))
        visible = false
        screen.settle()
        check(running.isEmpty())
        visible = true
        screen.settle()
        check(started == listOf(index, index, index))
    }
    check(running.isEmpty())
    owner.lifecycle.currentState = Lifecycle.State.DESTROYED
    println("OK • анимация только у открытого файла, пауза в фоне и остановка при закрытии")
}

private fun pdfChecks() {
    val rendered = mutableListOf<Int>()
    val first = Size(595f, 842f)
    val image by lazy { ImageBitmap(20, 28) }
    val doc = PdfContent(1000, first) { index, width ->
        check(index in 0..999 && width in 256..2400)
        rendered += index
        PdfImage(image, if (index % 2 == 0) first else Size(842f, 595f))
    }
    Screen { PdfView(doc, {}) }.use { screen ->
        screen.settle()
        check(screen.contains("Страница 1") && rendered.size in 1..8) { rendered }
        screen.jumpTo(999)
        check(screen.contains("Страница 1000")) { rendered }
        check(rendered.none { it in 10..990 } && rendered.size <= 16) { rendered }
    }
    for (size in listOf(Size(1f, 1_000_000f), Size(1_000_000f, 1f))) {
        rendered.clear()
        val extreme = PdfContent(1000, size) { index, _ ->
            rendered += index
            PdfImage(image, size)
        }
        Screen { PdfView(extreme, {}) }.use { screen ->
            screen.settle()
            check(screen.contains("Страница 1") && rendered.size in 1..16) { rendered }
        }
    }
    println("OK • переход к последней странице PDF из 1000 и ограничение отрисовки вытянутых страниц")
}

private fun seekChecks() {
    val seeks = mutableListOf<Long>()
    var player by mutableStateOf(PlayerUi(ready = true, durationMs = 120_000L, positionMs = 30_000L))
    Screen(560, 140) {
        SeekBar(player, { ms ->
            seeks += ms
            player = player.copy(positionMs = ms)
        })
    }.use { screen ->
        fun position() = screen.seekSlider().config[SemanticsProperties.ProgressBarRangeInfo].current
        screen.settle()
        check(position() == 0.25f)
        player = player.copy(positionMs = 90_000L)
        screen.settle()
        check(position() == 0.75f && seeks.isEmpty())
        screen.tap(screen.seekSlider().boundsInWindow.center)
        check(seeks.single() in 59_000L..61_000L) { "Перемотка: $seeks" }
        player = PlayerUi()
        screen.settle()
        screen.tap(screen.seekSlider().boundsInWindow.center)
        check(seeks.size == 1 && position() == 0f)
    }
    println("OK • позиция плеера обновляется без лишней перемотки, касание меняет её один раз")
}

internal fun checkInteractions() {
    frameDispatcherChecks()
    storageChecks()
    conflictChecks()
    filterChecks()
    incomingChecks()
    reviewChecks()
    favoriteChecks()
    duplicateChecks()
    deletionChecks()
    checkAnalyticsState()
    analyticsChecks()
    seekChecks()
    pdfChecks()
    animationChecks()
    lineViewerChecks()
    editorPageChecks()
    editorNavigationChecks()
    editorCodeChecks()
    editorResultChecks()
    codeToolChecks()
    editorAppearanceChecks()
    editorFindChecks()
    encodingChecks()
    editorSaveChecks()
    editorSearchChecks()
    outlineChecks()
    codeActionChecks()
    editorPrefsChecks()
    largeEditorChecks()
    serverChecks()
    passwordChecks()
    reflectionChecks()
    settingsChecks()
    remoteViewChecks()
    browserChecks()
    recoveryChecks()
    scrollChecks()
    undoChecks()
}
