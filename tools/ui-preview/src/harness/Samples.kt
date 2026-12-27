package harness

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import app.glassfm.core.designsystem.LocalGlassTilt
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.StorageAccessScreen
import app.glassfm.core.designsystem.glass
import app.glassfm.core.fs.DuplicateGroup
import app.glassfm.core.fs.DuplicateProgress
import app.glassfm.core.fs.DuplicateReport
import app.glassfm.core.fs.OpKind
import app.glassfm.core.fs.OpPhase
import app.glassfm.core.fs.OpProgress
import app.glassfm.core.fs.OpSnapshot
import app.glassfm.core.fs.OpSummary
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.RecoveryAction
import app.glassfm.core.fs.RecoveryFile
import app.glassfm.core.fs.RecoveryNotice
import app.glassfm.core.fs.Transfer
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.EditorPrefs
import app.glassfm.core.model.IndentMode
import app.glassfm.core.model.Bookmark
import app.glassfm.core.model.DateFilter
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SizedEntry
import app.glassfm.core.model.StorageAnalysis
import app.glassfm.core.model.StorageAccess
import app.glassfm.core.model.StoragePage
import app.glassfm.core.model.StorageVolume
import app.glassfm.core.model.TrashInfo
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.ViewPrefs
import app.glassfm.core.model.VolumeKind
import app.glassfm.core.model.arrange
import app.glassfm.feature.analytics.AnalyticsScreen
import app.glassfm.feature.analytics.AnalyticsState
import app.glassfm.feature.browser.Clipboard
import app.glassfm.feature.browser.ErrorKind
import app.glassfm.feature.browser.PaneError
import app.glassfm.feature.browser.PaneUi
import app.glassfm.feature.browser.Place
import app.glassfm.feature.browser.PlaceKind
import app.glassfm.feature.browser.PlacesPanel
import app.glassfm.feature.browser.PlacesUi
import app.glassfm.feature.browser.PropertiesUi
import app.glassfm.feature.browser.SearchScope
import app.glassfm.feature.browser.SearchUi
import app.glassfm.feature.browser.ShizukuState
import app.glassfm.feature.browser.TabUi
import app.glassfm.feature.browser.IncomingShare
import app.glassfm.feature.browser.WorkspaceScreen
import app.glassfm.feature.browser.WorkspaceUi
import app.glassfm.feature.browser.WsDialog
import app.glassfm.feature.editor.EditorAppearance
import app.glassfm.feature.editor.EditorDocument
import app.glassfm.feature.editor.EditorMatches
import app.glassfm.feature.editor.EditorPrompt
import app.glassfm.feature.editor.EditorQuestion
import app.glassfm.feature.editor.EditorScreen
import app.glassfm.feature.editor.EditorState
import app.glassfm.feature.editor.GoToDialog
import app.glassfm.feature.editor.HtmlOutline
import app.glassfm.feature.editor.IndexedLines
import app.glassfm.feature.editor.MatchOptions
import app.glassfm.feature.editor.OutlineState
import app.glassfm.feature.editor.ReadTarget
import app.glassfm.feature.editor.TextFormat
import app.glassfm.feature.settings.SettingsInfo
import app.glassfm.feature.settings.SettingsScreen

const val HOME = "/storage/emulated/0"
private val now = sampleTime
private const val MIN = 60_000L
private const val DAY = 86_400_000L

fun dir(name: String, count: Int, ago: Long = 3 * DAY, parent: String = HOME) = FileItem("$parent/$name", name, true, 0, now - ago, childCount = count)
fun file(name: String, size: Long, ago: Long = 5 * MIN, parent: String = HOME) = FileItem("$parent/$name", name, false, size, now - ago)

val homeItems = listOf(
    dir("DCIM", 3, 2 * DAY), dir("Download", 128, 20 * MIN), dir("Documents", 24, 9 * DAY), dir("Music", 412, 40 * DAY),
    dir("Pictures", 57, 3 * DAY), dir("Telegram", 9, 1 * DAY), dir(".thumbnails", 2_311),
    file("Отпуск 2026 — море, закат.jpg", 4_812_000, 50 * MIN), file("IMG_20261003_141522.jpg", 3_204_000, 2 * DAY),
    file("Договор аренды.pdf", 1_203_000, 6 * DAY), file("Отчёт за сентябрь.docx", 84_000, 1 * DAY),
    file("backup-2026-10-01.tar.gz", 1_840_000_000, 4 * DAY), file("Карты.apk", 31_000_000, 3 * MIN),
    file("Заметки.txt", 2_400, 2 * MIN), file("track01.flac", 32_000_000, 30 * DAY), file("Видео с дачи.mp4", 845_000_000, 12 * DAY),
    file("фото архив.zip", 268_000_000, 60 * DAY), file(".nomedia", 0),
)

val volumes = listOf(
    StorageVolume(HOME, 128_000_000_000, 41_300_000_000, "Память устройства", VolumeKind.INTERNAL),
    StorageVolume("/storage/1A2B-3C4D", 64_000_000_000, 22_800_000_000, "SD-карта SanDisk", VolumeKind.SD_CARD),
    StorageVolume("/storage/7F01-22AB", 32_000_000_000, 30_100_000_000, "USB-накопитель", VolumeKind.USB),
)

val places = PlacesUi(
    volumes = volumes,
    folders = listOf(
        Place("Загрузки", "$HOME/Download", PlaceKind.DOWNLOAD), Place("Камера", "$HOME/DCIM/Camera", PlaceKind.CAMERA),
        Place("Изображения", "$HOME/Pictures", PlaceKind.PICTURES), Place("Документы", "$HOME/Documents", PlaceKind.DOCUMENTS),
        Place("Музыка", "$HOME/Music", PlaceKind.MUSIC), Place("Android/data", "$HOME/Android/data", PlaceKind.ANDROID_DATA),
    ),
    bookmarks = listOf(Bookmark("$HOME/Telegram", "Telegram"), Bookmark("$HOME/Documents/Работа", "Работа")),
    shizuku = ShizukuState.NEEDS_PERMISSION,
    trashCount = 14,
    servers = listOf(
        app.glassfm.core.model.RemoteServer("1", app.glassfm.core.model.Protocol.SMB, "nas.local", user = "ivan", path = "Public", label = "Домашний NAS"),
        app.glassfm.core.model.RemoteServer("2", app.glassfm.core.model.Protocol.SFTP, "192.168.1.20", user = "pi", label = "Raspberry Pi"),
    ),
)

val roots = mapOf(HOME to "Память устройства", "/storage/1A2B-3C4D" to "SD-карта SanDisk")

fun pane(
    id: Long,
    location: Location = Location.Folder(HOME),
    items: List<FileItem> = homeItems,
    selected: Set<String> = emptySet(),
    prefs: ViewPrefs = ViewPrefs(),
    sorted: Boolean = true,
) = PaneUi(
    id = id,
    location = location,
    items = if (sorted) arrange(items, prefs.sort, prefs.showHidden) else items,
    total = items.size,
    hidden = if (prefs.showHidden) 0 else items.count { it.isHidden },
    loading = false,
    selected = selected,
    selectionMode = selected.size > 1,
    canBack = true,
    canForward = false,
    canUp = location != Location.Folder(HOME),
    space = 41_300_000_000L to 128_000_000_000L,
)

fun ui(
    vararg panes: PaneUi,
    mode: ViewMode = ViewMode.LIST,
    tabs: List<TabUi>? = null,
    settings: AppSettings = AppSettings(view = ViewPrefs(mode = mode)),
) = WorkspaceUi(
    tabs = tabs ?: listOf(TabUi(1, panes.map { it.id }, panes.first().id)),
    activeTabId = (tabs ?: listOf(TabUi(1, emptyList(), 0))).first().id,
    panes = panes.associateBy { it.id },
    settings = settings,
    places = places,
    roots = roots,
)

fun op(id: Long, kind: OpKind, title: String, p: OpProgress, summary: OpSummary? = null) = OpSnapshot(id, kind, title, p, summary, now - id * 1000)

fun favoriteExample(mode: ViewMode = ViewMode.LIST, sheet: Boolean = true): WorkspaceUi {
    val rows = homeItems.filterNot { it.isDirectory || it.isHidden }.take(8)
    val paths = setOf(rows[0].path, rows[2].path, rows[6].path, "$HOME/Documents/Договор аренды.pdf", "$HOME/Download/Билеты.pdf")
    val settings = AppSettings(view = ViewPrefs(mode = mode), favoriteFiles = paths)
    return ui(pane(1, items = rows), settings = settings).copy(dialog = if (sheet) WsDialog.FavoriteFiles() else null)
}

fun duplicateExample(): WsDialog.Duplicates {
    val video = 728_514_000L
    val photo = 7_009_102L
    val groups = listOf(
        DuplicateGroup(
            file("Путешествие.mp4", video, 104 * DAY, "$HOME/DCIM/Camera"),
            listOf(
                file("Путешествие (1).mp4", video, 57 * DAY, "$HOME/Download"),
                file("Поездка.mp4", video, 33 * DAY, "$HOME/Movies"),
            ),
        ),
        DuplicateGroup(
            file("Море.jpg", photo, 70 * DAY, "$HOME/Pictures"),
            listOf(file("Море.jpg", photo, 41 * DAY, "$HOME/Download/Фото")),
        ),
    )
    val progress = DuplicateProgress(3_872, 324, 2_104_628_100)
    return WsDialog.Duplicates(
        request = 77, root = HOME, progress = progress,
        report = DuplicateReport(HOME, groups, video * 2 + photo, progress, 0, false, emptyMap()),
        selected = setOf(groups.first().copies.first().path),
    )
}

fun folderConflict(archive: Boolean = false): WorkspaceUi {
    val name = "Копия важных документов за декабрь 2026 года.zip"
    val prompt = Prompt.Conflict(
        file(name, 0, parent = "$HOME/Documents").copy(sizeKnown = false),
        dir(name, 13, parent = "$HOME/Download"), allowTypeChange = !archive,
    )
    val kind = if (archive) OpKind.COMPRESS else OpKind.COPY
    return ui(pane(1)).copy(operations = listOf(op(2, kind, kind.verb, OpProgress(OpPhase.WAITING, prompt = prompt, promptId = 32))))
}

fun filteredPane(id: Long = 1, location: Location = Location.Trash): PaneUi =
    pane(id, location, items = emptyList()).copy(total = 12, filter = "заметки")

@androidx.compose.runtime.Composable
private fun UndoPreview(pane: PaneUi) {
    val host = snack()
    LaunchedEffect(host) {
        host.showSnackbar("«Майский закат.jpg» в корзине", "Отменить", duration = SnackbarDuration.Indefinite)
    }
    WorkspaceScreen(ui(pane), {}, host)
}

fun recoveryExamples() = listOf(
    RecoveryNotice(
        "backup", now - 4 * MIN, "Замена · Договор аренды.pdf",
        "Резервная версия · .Договор аренды.pdf.glassfm-old-18235407324\nЕсли имя занято, прежняя версия появится рядом.",
        RecoveryAction.RESTORE_BACKUP, "$HOME/Documents",
    ),
    RecoveryNotice(
        "copy", now - 5 * MIN, "Прервано · Копирование",
        "12 объектов\n$HOME/DCIM/Camera …\nДокопируем недостающее из текущего содержимого. Занятые имена пропустим.",
        RecoveryAction.COPY_MISSING, "/storage/5623-19EF/Фотографии", hasFileList = true,
    ),
    RecoveryNotice(
        "review", now - 3 * MIN, "В очереди · Удаление",
        "3 объекта\nЗадача не началась. Запустите её заново, если она ещё нужна.", folder = "$HOME/Download",
    ),
)

fun recoveryFilesExample(rename: Boolean = true, count: Int = 6): WorkspaceUi {
    val record = if (rename) RecoveryNotice(
        "names", now - 7 * MIN, "Переименование · $count фото", "Сверьте имена",
        RecoveryAction.ROLLBACK_RENAMES, "$HOME/DCIM/Camera", hasFileList = true,
    ) else recoveryExamples()[1]
    val files = List(count) { i ->
        val original = "$HOME/DCIM/Camera/IMG_20261222_${132011 + i}.jpg"
        if (rename) RecoveryFile(original, ".glassfm-rename-18235407324-$i", "Северное сияние ${i + 1}.jpg")
        else RecoveryFile(original)
    }
    return ui(pane(1)).copy(interrupted = listOf(record), dialog = WsDialog.RecoveryFiles(record.id, files))
}

@androidx.compose.runtime.Composable
private fun htmlEditorExample(
    replace: Boolean = false, confirm: Boolean = false, jump: Boolean = false, outline: Boolean = false,
    prefs: EditorPrefs = EditorPrefs(), appearance: Boolean = false,
) {
    val doc = remember {
        val source = """
            <!doctype html>
            <html lang="ru">
              <head>
                <meta charset="utf-8">
                <title>Северное сияние</title>
                <style>
                  .sky { margin: 12px; }
                </style>
              </head>
              <body>
                <!-- Наблюдения за декабрь -->
                <main id="gallery">
                  <h1>Зимнее небо</h1>
                  <p>Якутия, декабрь</p>
                  <section id="north">
                    <h2>Север</h2>
                    <img src="sky.jpg" alt="Ночь">
                  </section>
                  <h2>За городом</h2>
                  <p class="sky">01:30 · −34 °C</p>
        """.trimIndent()
        EditorDocument.build(source + "\n" + "      <img src=\"sky.jpg\" alt=\"Сияние\">\n".repeat(34_000) +
            "    </main>\n    <footer id='contacts'>Контакты</footer>\n  </body>\n</html>")
    }
    val page = doc.page(0)
    val text = remember { androidx.compose.foundation.text.input.TextFieldState(doc.text(page), androidx.compose.ui.text.TextRange(0)) }
    val hits = remember(replace) { if (replace) EditorMatches.find(doc.fullText(), "sky.jpg") else null }
    val prompt = remember(confirm) { if (confirm) EditorPrompt(EditorQuestion.REPLACE_ALL, hits!!.count) else null }
    val tree = remember(outline) { if (outline) OutlineState(HtmlOutline.read(doc.fullText())) else null }
    val state = EditorState("$HOME/Галерея.html", loading = false, format = TextFormat("UTF-8", false, "\n"), page = page,
        findOpen = replace, find = if (replace) "sky.jpg" else "", matches = hits, options = MatchOptions(matchCase = replace),
        replaceOpen = replace, replacement = "aurora.webp", prompt = prompt, outline = tree, prefs = prefs)
    EditorScreen(state, text, {}, snack())
    if (jump) GoToDialog(state, text, {}, {})
    if (appearance) EditorAppearance(prefs, {}, {})
}

fun scenarios(): List<Pair<String, Scenario>> {
    val home = pane(10)
    val unknown = file("Доклад.txt", 0).copy(sizeKnown = false)
    val mixed = pane(18, items = listOf(unknown, file("Пустой.txt", 0), file("Словарь.pdf", 16_384)))
    val selected = setOf("$HOME/Отпуск 2026 — море, закат.jpg", "$HOME/IMG_20261003_141522.jpg", "$HOME/Видео с дачи.mp4")
    val download = pane(
        11, Location.Folder("$HOME/Download"),
        listOf(file("Карты.apk", 31_000_000, 3 * MIN, "$HOME/Download"), file("Счёт №5.pdf", 220_000, 2 * DAY, "$HOME/Download"), dir("Telegram Desktop", 12, 1 * DAY, "$HOME/Download")),
    )
    val searchQuery = SearchQuery("отпуск", category = FileCategory.IMAGES, modified = DateFilter.YEAR)
    val searchPane = pane(
        12, Location.Search(HOME, searchQuery),
        listOf(file("Отпуск 2026 — море, закат.jpg", 4_812_000, 50 * MIN), file("отпуск_2025_горы.jpg", 5_100_000, 300 * DAY, "$HOME/DCIM/Camera"), file("Отпуск план.png", 310_000, 40 * DAY, "$HOME/Pictures/Screenshots")),
    )
    val trashPane = pane(
        13, Location.Trash,
        listOf(
            file("старый отчёт.docx", 64_000, 5 * DAY, "$HOME/.Trash-glassfm/files").copy(trash = TrashInfo("$HOME/Documents/старый отчёт.docx", now - 2 * MIN)),
            dir("Скриншоты 2024", 211, 90 * DAY, "$HOME/.Trash-glassfm/files").copy(trash = TrashInfo("$HOME/Pictures/Скриншоты 2024", now - 3 * DAY)),
            file("IMG_0042.jpg", 2_900_000, 9 * DAY, "$HOME/.Trash-glassfm/files").copy(trash = TrashInfo("$HOME/DCIM/Camera/IMG_0042.jpg", now - 6 * DAY)),
        ),
        sorted = false,
    )
    val archive = "$HOME/фото архив.zip"
    val archivePane = pane(
        14, Location.Archive(archive, "Лето"),
        listOf(
            FileItem("$archive!/Лето/Байкал", "Байкал", true, 0, now - 400 * DAY),
            FileItem("$archive!/Лето/DSC_0001.jpg", "DSC_0001.jpg", false, 6_200_000, now - 400 * DAY),
            FileItem("$archive!/Лето/DSC_0002.jpg", "DSC_0002.jpg", false, 5_900_000, now - 400 * DAY),
            FileItem("$archive!/Лето/маршрут.txt", "маршрут.txt", false, 1_400, now - 400 * DAY),
        ),
    )
    val copying = op(1, OpKind.COPY, "Копирование 3 объектов в «SD-карта»", OpProgress(OpPhase.RUNNING, 1_200_000_000, 520_000_000, 3, 1, "Видео с дачи.mp4", 48_000_000))
    val conflict = op(
        2, OpKind.COPY, "Копирование 2 объектов в «Download»",
        OpProgress(
            OpPhase.WAITING, 9_000_000, 3_000_000, 2, 1,
            prompt = Prompt.Conflict(file("Счёт №5.pdf", 230_000, 1 * MIN, "$HOME/Documents"), file("Счёт №5.pdf", 220_000, 2 * DAY, "$HOME/Download")),
        ),
    )
    val failed = op(3, OpKind.MOVE, "Перемещение 4 объектов в «Android/data»", OpProgress(OpPhase.DONE, 0, 0, 4, 4), OpSummary(errors = listOf("game.obb: нет доступа", "save.dat: недостаточно места")))
    val paused = op(4, OpKind.COPY, "Копирование «Фильмы» на «Домашний NAS»", OpProgress(OpPhase.PAUSED, 14_300_000_000, 6_100_000_000, 12, 5, "Отпуск 2025.mkv", paused = true))
    val queued = op(5, OpKind.EXTRACT, "Распаковка «фото архив.zip»", OpProgress(OpPhase.QUEUED))

    return listOf(
        "list" to Scenario { WorkspaceScreen(ui(home), {}, snack()) },
        "undo" to Scenario { UndoPreview(home) },
        "undo-narrow" to Scenario(w = 320, h = 560, fontScale = 1.4f) { UndoPreview(home) },
        "narrow" to Scenario(w = 320, h = 640) { WorkspaceScreen(ui(home), {}, snack()) },
        "large-font" to Scenario(w = 360, h = 740, fontScale = 1.45f) { WorkspaceScreen(ui(home), {}, snack()) },
        "narrow-selected" to Scenario(w = 320, h = 620, fontScale = 1.25f) {
            WorkspaceScreen(ui(pane(10, selected = selected).copy(selectionMode = true)), {}, snack())
        },
        "narrow-grid" to Scenario(w = 320, h = 640, fontScale = 1.35f) {
            WorkspaceScreen(ui(home, mode = ViewMode.GRID), {}, snack())
        },
        "narrow-clip" to Scenario(w = 320, h = 560) { WorkspaceScreen(ui(download).copy(clipboard = Clipboard(selected.toList(), cut = true)), {}, snack()) },
        "path" to Scenario { WorkspaceScreen(ui(download).copy(pathEdit = "$HOME/Download"), {}, snack()) },
        "filter" to Scenario { WorkspaceScreen(ui(home.copy(filter = "pdf", items = home.items?.filter { it.extension == "pdf" })), {}, snack()) },
        "incoming-small" to Scenario(w = 320, h = 580, fontScale = 1.2f) {
            WorkspaceScreen(ui(home).copy(incoming = IncomingShare(3)), {}, snack())
        },
        "incoming-trash" to Scenario { WorkspaceScreen(ui(trashPane).copy(incoming = IncomingShare(1)), {}, snack()) },
        "size-unknown" to Scenario(w = 360, h = 660) { WorkspaceScreen(ui(mixed), {}, snack()) },
        "size-selection" to Scenario(w = 320, h = 620, fontScale = 1.15f) {
            WorkspaceScreen(ui(mixed.copy(selected = mixed.items!!.map { it.path }.toSet(), selectionMode = true)), {}, snack())
        },
        "size-grid" to Scenario(w = 360, h = 620) { WorkspaceScreen(ui(mixed, mode = ViewMode.GRID), {}, snack()) },
        "size-properties" to Scenario(w = 360, h = 640) {
            val info = PropertiesUi(listOf(unknown), unknown.name, "Текстовый документ", HOME, computing = false)
            WorkspaceScreen(ui(mixed).copy(dialog = WsDialog.Properties(info)), {}, snack())
        },
        "size-failure" to Scenario(w = 320, h = 540, fontScale = 1.15f) {
            val info = PropertiesUi(
                listOf(dir("Документы", 2)), "Документы", "Папка", HOME, computing = false,
                sizeError = "Не удалось открыть вложенную папку. Проверьте доступ и повторите.",
            )
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Properties(info)), {}, snack())
        },
        "filter-empty" to Scenario(w = 320, h = 620, fontScale = 1.2f) {
            WorkspaceScreen(ui(filteredPane()), {}, snack())
        },
        "filter-empty-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(ui(filteredPane()), {}, snack()) }
        },
        "filter-split" to Scenario(w = 800, h = 540) {
            val limited = filteredPane(12, searchPane.location).copy(truncated = true, total = 2000)
            WorkspaceScreen(ui(home, limited), {}, snack())
        },
        "filter-split-small" to Scenario(w = 360, h = 700, fontScale = 1.2f) {
            WorkspaceScreen(ui(home, filteredPane(12)), {}, snack())
        },
        "compact" to Scenario { WorkspaceScreen(ui(home, mode = ViewMode.COMPACT), {}, snack()) },
        "tilt-left" to Scenario {
            CompositionLocalProvider(LocalGlassTilt provides remember { mutableStateOf(Offset(-0.66f, 0.31f)) }) {
                WorkspaceScreen(ui(home, mode = ViewMode.GRID), {}, snack())
            }
        },
        "tilt-right" to Scenario {
            CompositionLocalProvider(LocalGlassTilt provides remember { mutableStateOf(Offset(0.73f, -0.15f)) }) {
                WorkspaceScreen(ui(home, mode = ViewMode.GRID), {}, snack())
            }
        },
        "tilt-list" to Scenario {
            CompositionLocalProvider(LocalGlassTilt provides remember { mutableStateOf(Offset(0.45f, 0.48f)) }) {
                WorkspaceScreen(ui(home), {}, snack())
            }
        },
        "favorites" to Scenario { WorkspaceScreen(favoriteExample(), {}, snack()) },
        "favorites-small" to Scenario(w = 320, h = 620, fontScale = 1.25f) {
            WorkspaceScreen(favoriteExample().copy(dialog = WsDialog.FavoriteFiles(error = "Карта недоступна. Проверьте подключение.")), {}, snack())
        },
        "favorites-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(favoriteExample(), {}, snack()) }
        },
        "favorites-list" to Scenario { WorkspaceScreen(favoriteExample(sheet = false), {}, snack()) },
        "favorites-grid" to Scenario { WorkspaceScreen(favoriteExample(ViewMode.GRID, sheet = false), {}, snack()) },
        "favorites-compact" to Scenario { WorkspaceScreen(favoriteExample(ViewMode.COMPACT, sheet = false), {}, snack()) },
        "duplicates" to Scenario { WorkspaceScreen(ui(home).copy(dialog = duplicateExample()), {}, snack()) },
        "duplicates-small" to Scenario(w = 320, h = 620, fontScale = 1.35f) {
            WorkspaceScreen(ui(home).copy(dialog = duplicateExample()), {}, snack())
        },
        "duplicates-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                WorkspaceScreen(ui(home).copy(dialog = duplicateExample()), {}, snack())
            }
        },
        "duplicates-confirm" to Scenario {
            WorkspaceScreen(ui(home).copy(dialog = duplicateExample().copy(confirmation = 78)), {}, snack())
        },
        "duplicates-progress" to Scenario {
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Duplicates(1, HOME, DuplicateProgress(883, 40, 35_000_000))), {}, snack())
        },
        "duplicates-partial" to Scenario {
            val progress = DuplicateProgress(3_810, 48, 218_000_000)
            val report = DuplicateReport(HOME, emptyList(), 0, progress, 3, true, emptyMap())
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Duplicates(1, HOME, progress, report)), {}, snack())
        },
        "review" to Scenario { WorkspaceScreen(ui(home).copy(dialog = WsDialog.StorageReview), {}, snack()) },
        "review-small" to Scenario(w = 320, h = 620, fontScale = 1.35f) {
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.StorageReview), {}, snack())
        },
        "review-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                WorkspaceScreen(ui(home).copy(dialog = WsDialog.StorageReview), {}, snack())
            }
        },
        "review-files" to Scenario {
            val files = listOf(
                file("Схема метро.pdf", 1_042_000, 44 * DAY, "$HOME/Download"),
                file("Снимок гор.jpg", 4_510_200, 39 * DAY, "$HOME/Download"),
                file("Путеводитель.zip", 419_155_300, 63 * DAY, "$HOME/Download/Поездка"),
            )
            val loc = Location.Review(app.glassfm.core.model.ReviewKind.DOWNLOADS)
            WorkspaceScreen(ui(pane(12, loc, files).copy(canUp = false, space = null)), {}, snack())
        },
        "grid" to Scenario { WorkspaceScreen(ui(home, mode = ViewMode.GRID), {}, snack()) },
        "grid-selection" to Scenario { WorkspaceScreen(ui(pane(10, selected = selected).copy(selectionMode = true), mode = ViewMode.GRID), {}, snack()) },
        "loading" to Scenario { WorkspaceScreen(ui(pane(10).copy(items = null, loading = true), mode = ViewMode.GRID), {}, snack()) },
        "loading-list" to Scenario { WorkspaceScreen(ui(pane(10).copy(items = null, loading = true)), {}, snack()) },
        "empty-trash" to Scenario { WorkspaceScreen(ui(pane(17, Location.Trash, emptyList())), {}, snack()) },
        "selection" to Scenario { WorkspaceScreen(ui(pane(10, selected = selected).copy(selectionMode = true)), {}, snack()) },
        "split" to Scenario {
            WorkspaceScreen(ui(home, download, tabs = listOf(TabUi(1, listOf(10, 11), 11), TabUi(2, listOf(12), 12), TabUi(3, listOf(13), 13))).let { u ->
                u.copy(panes = u.panes + (12L to searchPane) + (13L to trashPane))
            }, {}, snack())
        },
        // ТВ 1920×1080 при 320 dpi: пульт, панель мест слева, фокус сам на первом элементе.
        "tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(ui(home), {}, snack()) }
        },
        "tv-grid" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(ui(home, mode = ViewMode.GRID), {}, snack()) }
        },
        "tv-shizuku" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                WorkspaceScreen(ui(pane(16, Location.Folder("$HOME/Android/data"), emptyList()).copy(error = PaneError("Android/data и Android/obb открываются только через Shizuku. Запустите его и разрешите доступ.", ErrorKind.NEEDS_SHIZUKU))), {}, snack())
            }
        },
        "landscape" to Scenario(w = 892, h = 412) {
            WorkspaceScreen(ui(home, download.copy(selected = setOf("$HOME/Download/Счёт №5.pdf")), tabs = listOf(TabUi(1, listOf(10, 11), 11)), mode = ViewMode.COMPACT), {}, snack())
        },
        "tablet" to Scenario(w = 1280, h = 800, density = 1.5f) {
            WorkspaceScreen(ui(home, download, tabs = listOf(TabUi(1, listOf(10, 11), 10)), mode = ViewMode.GRID), {}, snack())
        },
        "search-narrow" to Scenario(w = 320, h = 600, fontScale = 1.25f) {
            WorkspaceScreen(ui(searchPane).copy(search = SearchUi(12, searchQuery, SearchScope.VOLUME, HOME, showFilters = true)), {}, snack())
        },
        "search-wide" to Scenario(w = 920, h = 450, density = 1.5f) {
            WorkspaceScreen(ui(searchPane).copy(search = SearchUi(12, searchQuery, SearchScope.HERE, HOME, showFilters = true)), {}, snack())
        },
        "search" to Scenario {
            WorkspaceScreen(ui(searchPane).copy(search = SearchUi(12, searchQuery, SearchScope.HERE, HOME, showFilters = true)), {}, snack())
        },
        "search-remote" to Scenario(w = 360, h = 690, fontScale = 1.15f) {
            val root = "sftp://nas/Photos"
            val remote = pane(
                12, Location.Search(root, searchQuery), listOf(file("Отпуск.jpg", 2_500_000, 30 * DAY, root)),
            ).copy(space = null, canUp = false)
            WorkspaceScreen(ui(remote).copy(search = SearchUi(12, searchQuery, SearchScope.HERE, root, showFilters = true)), {}, snack())
        },
        "trash" to Scenario { WorkspaceScreen(ui(trashPane.copy(selected = setOf(trashPane.items!!.first().path))), {}, snack()) },
        "delete-check" to Scenario(w = 360, h = 620) {
            WorkspaceScreen(ui(home).copy(dialog = remember { WsDialog.ConfirmDelete(false) }), {}, snack())
        },
        "delete-confirm" to Scenario(w = 320, h = 620, fontScale = 1.25f) {
            val question = remember { WsDialog.ConfirmDelete(false, 7, listOf("Путешествие", "Счёт №5.pdf", "Фото_2026-12-01.jpg", "Заметки.txt"), 1) }
            WorkspaceScreen(ui(home).copy(dialog = question), {}, snack())
        },
        "empty-trash-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                val items = trashPane.items.orEmpty()
                val question = remember { WsDialog.ConfirmDelete(true, items.size, items.take(4).map { it.name }) }
                WorkspaceScreen(ui(trashPane).copy(dialog = question), {}, snack())
            }
        },
        "archive" to Scenario { WorkspaceScreen(ui(archivePane), {}, snack()) },
        "empty-archive" to Scenario { WorkspaceScreen(ui(archivePane.copy(items = emptyList(), total = 0)), {}, snack()) },
        "clipboard" to Scenario {
            WorkspaceScreen(ui(download).copy(clipboard = Clipboard(selected.toList(), cut = false), operations = listOf(copying)), {}, snack())
        },
        "empty" to Scenario { WorkspaceScreen(ui(pane(15, Location.Folder("$HOME/Music/Новая папка"), emptyList())), {}, snack()) },
        "shizuku" to Scenario {
            WorkspaceScreen(ui(pane(16, Location.Folder("$HOME/Android/data"), emptyList()).copy(error = PaneError("Android/data и Android/obb открываются только через Shizuku. Запустите его и разрешите доступ.", ErrorKind.NEEDS_SHIZUKU))), {}, snack())
        },
        "places" to Scenario { Box(Modifier.fillMaxSize().padding(8.dp)) { PlacesPanel(ui(home), {}, {}, Modifier.width(300.dp).glass(RoundedCornerShape(26.dp), fill = 0.1f)) } },
        "dlg-conflict" to Scenario { WorkspaceScreen(ui(download).copy(operations = listOf(conflict)), {}, snack()) },
        "dlg-ops-waiting" to Scenario {
            WorkspaceScreen(ui(download).copy(operations = listOf(copying, conflict.copy(kind = OpKind.MOVE), queued)), {}, snack())
        },
        "dlg-folder" to Scenario(w = 320, h = 600, fontScale = 1.15f) { WorkspaceScreen(folderConflict(), {}, snack()) },
        "dlg-folder-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(folderConflict(), {}, snack()) }
        },
        "dlg-archive-folder" to Scenario { WorkspaceScreen(folderConflict(archive = true), {}, snack()) },
        "dlg-properties" to Scenario {
            val folder = dir("Pictures", 57, 3 * DAY)
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Properties(PropertiesUi(
                items = listOf(folder), title = "Pictures", type = "Папка", location = HOME, sizeBytes = 3_812_334_112, files = 1_204, dirs = 31, computing = false,
                modified = now - 3 * DAY, created = now - 400 * DAY, permissions = "drwxrws---", owner = "u0_a197:media_rw",
                breakdown = mapOf(FileCategory.IMAGES to 3_100_000_000, FileCategory.VIDEO to 640_000_000, FileCategory.OTHER to 72_334_112),
                space = 41_300_000_000L to 128_000_000_000L,
            ))), {}, snack())
        },
        "dlg-file" to Scenario {
            val photo = homeItems[7]
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Properties(PropertiesUi(
                items = listOf(photo), title = photo.name, type = "Изображение JPG", location = HOME, sizeBytes = photo.sizeBytes, computing = false,
                modified = photo.modifiedMs, permissions = "-rw-rw----", owner = "u0_a197:media_rw",
                media = listOf("Размеры" to "4000 × 3000 (12.0 Мп)", "Камера" to "Google Pixel 9", "Съёмка" to "f/1.7 · 1/250 с · ISO 64 · 6 мм", "Место" to "55.75580, 37.61730"),
                checksums = listOf("MD5" to "9e107d9d372bb6826bd81d3542a419d6", "SHA-1" to "2fd4e1c67a2d28fced849ee1bb76e7391b93eb12", "SHA-256" to "d7a8fbb307d7809469ca9abcb0082e4f8d5651e46d3cdb762d02d0bf37c9e592"),
            ))), {}, snack())
        },
        "dlg-batch" to Scenario { WorkspaceScreen(ui(home).copy(dialog = WsDialog.BatchRename(homeItems.filter { it.category == FileCategory.IMAGES })), {}, snack()) },
        "dlg-compress" to Scenario { WorkspaceScreen(ui(home).copy(dialog = WsDialog.Compress(selected.toList(), "Отпуск")), {}, snack()) },
        "dlg-password" to Scenario(w = 320, h = 530, fontScale = 1.15f) {
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.ArchivePassword("$HOME/Документы для командировки.zip", true)), {}, snack())
        },
        "dlg-extract" to Scenario { WorkspaceScreen(ui(home, download, tabs = listOf(TabUi(1, listOf(10, 11), 10))).copy(dialog = WsDialog.Extract("$HOME/фото архив.zip", null, "", "$HOME/Download")), {}, snack()) },
        "dlg-new-narrow" to Scenario(w = 320, h = 560, fontScale = 1.4f) {
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.NewItem(folder = true, suggested = "Новая папка")), {}, snack())
        },
        "dlg-rename" to Scenario { WorkspaceScreen(ui(home).copy(dialog = WsDialog.Rename(homeItems[7])), {}, snack()) },
        "dlg-open" to Scenario { WorkspaceScreen(ui(home).copy(dialog = WsDialog.OpenAs(homeItems[7])), {}, snack()) },
        "dlg-server-small" to Scenario(w = 640, h = 272) { WorkspaceScreen(ui(home).copy(dialog = WsDialog.ServerEdit(null)), {}, snack()) },
        "sheet-view-small" to Scenario(w = 320, h = 480, fontScale = 1.3f) { WorkspaceScreen(ui(home).copy(dialog = WsDialog.ViewOptions), {}, snack()) },
        "dlg-new" to Scenario { WorkspaceScreen(ui(home).copy(dialog = WsDialog.NewItem(folder = true, suggested = "Новая папка")), {}, snack()) },
        "recovery-home" to Scenario { WorkspaceScreen(ui(home).copy(interrupted = recoveryExamples()), {}, snack()) },
        "recovery-files" to Scenario { WorkspaceScreen(recoveryFilesExample(), {}, snack()) },
        "recovery-files-small" to Scenario(w = 320, h = 620, fontScale = 1.3f) {
            WorkspaceScreen(recoveryFilesExample(rename = false, count = 12), {}, snack())
        },
        "recovery-files-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) { WorkspaceScreen(recoveryFilesExample(), {}, snack()) }
        },
        "sheet-recovery" to Scenario {
            WorkspaceScreen(ui(home).copy(interrupted = recoveryExamples().take(2), dialog = WsDialog.Operations), {}, snack())
        },
        "sheet-recovery-small" to Scenario(w = 320, h = 620, fontScale = 1.3f) {
            WorkspaceScreen(ui(home).copy(interrupted = recoveryExamples().drop(1), dialog = WsDialog.Operations), {}, snack())
        },
        "sheet-recovery-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                WorkspaceScreen(ui(home).copy(interrupted = recoveryExamples(), dialog = WsDialog.Operations), {}, snack())
            }
        },
        "sheet-recovery-long" to Scenario {
            val record = recoveryExamples().first().copy(
                title = "Замена · " + "Фотографии-".repeat(11) + "лето.jpg",
                detail = "Резервная версия · .glassfm-old-18235407324\nЕсли имя занято, прежняя версия появится рядом.",
            )
            WorkspaceScreen(ui(home).copy(interrupted = listOf(record), dialog = WsDialog.Operations), {}, snack())
        },
        "sheet-recovery-done" to Scenario {
            val result = op(
                6, OpKind.RECOVERY, "Вернуть прежнюю версию", OpProgress(OpPhase.DONE),
                OpSummary(transfers = listOf(Transfer("$HOME/Documents/.glassfm-old-18235407324", "$HOME/Documents/Договор аренды (1).pdf"))),
            )
            WorkspaceScreen(
                ui(home).copy(operations = listOf(result), interrupted = recoveryExamples().drop(2), dialog = WsDialog.Operations),
                {}, snack(),
            )
        },
        "sheet-ops" to Scenario { WorkspaceScreen(ui(home).copy(operations = listOf(copying, paused, queued, failed), dialog = WsDialog.Operations), {}, snack()) },
        "sheet-ops-small" to Scenario(w = 320, h = 640, fontScale = 1.2f) {
            val transfer = copying.copy(progress = copying.progress.copy(totalBytes = 0))
            val stopped = paused.copy(progress = paused.progress.copy(totalBytes = 0))
            WorkspaceScreen(ui(home).copy(operations = listOf(transfer, stopped, failed), dialog = WsDialog.Operations), {}, snack())
        },
        "discover" to Scenario {
            val d = app.glassfm.feature.browser.DiscoverUi(network = "Wi-Fi · 192.168.1.0/24", scanning = true, progress = 0.46f, found = lanFound)
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Discover(d)), {}, snack())
        },
        "discover-done" to Scenario {
            val d = app.glassfm.feature.browser.DiscoverUi(network = "Wi-Fi · 192.168.1.0/24", scanning = false, progress = 1f, found = lanFound)
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Discover(d)), {}, snack())
        },
        "discover-empty" to Scenario {
            val d = app.glassfm.feature.browser.DiscoverUi(network = "Wi-Fi · 192.168.1.0/24", scanning = false, progress = 1f)
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Discover(d)), {}, snack())
        },
        "discover-permission" to Scenario {
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.Discover(app.glassfm.feature.browser.DiscoverUi(scanning = false, needsPermission = true))), {}, snack())
        },
        "dlg-server-shares" to Scenario {
            val draft = lanFound.first().services.first().draft(lanFound.first())
            val shares = app.glassfm.feature.browser.SharesUi.Loaded(
                listOf("Public", "Фото", "Видео", "homes", "Резервные копии").map { app.glassfm.core.model.SmbShare(it) },
            )
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.ServerEdit(null, draft = draft.copy(user = "ivan", path = "Фото"), shares = shares)), {}, snack())
        },
        "sheet-menu-trash" to Scenario {
            val item = trashPane.items!!.first()
            WorkspaceScreen(ui(trashPane.copy(selected = setOf(item.path))).copy(dialog = WsDialog.ItemMenu(listOf(item))), {}, snack())
        },
        "sheet-menu" to Scenario { WorkspaceScreen(ui(pane(10, selected = setOf(homeItems[7].path))).copy(dialog = WsDialog.ItemMenu(listOf(homeItems[7]))), {}, snack()) },
        "sheet-view" to Scenario { WorkspaceScreen(ui(home).copy(dialog = WsDialog.ViewOptions), {}, snack()) },
        "analytics-many" to Scenario(w = 360, h = 740) {
            AnalyticsScreen(remember { manyFolders() }, {})
        },
        "analytics-many-tv" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                AnalyticsScreen(remember { manyFolders() }, {})
            }
        },
        "analytics-loading" to Scenario { AnalyticsScreen(AnalyticsState(HOME, volumes), {}) },
        "analytics-error" to Scenario { AnalyticsScreen(AnalyticsState(HOME, volumes, loading = false, error = "Нет доступа к папке"), {}) },
        "analytics" to Scenario {
            AnalyticsScreen(
                AnalyticsState(
                    root = HOME, volumes = volumes, loading = false,
                    analysis = StorageAnalysis(
                        HOME, 48_211, 3_120,
                        mapOf(FileCategory.IMAGES to 21_000_000_000, FileCategory.VIDEO to 31_500_000_000, FileCategory.AUDIO to 6_200_000_000, FileCategory.DOCUMENTS to 1_400_000_000, FileCategory.ARCHIVES to 4_100_000_000, FileCategory.APPS to 900_000_000, FileCategory.OTHER to 5_300_000_000),
                        children = listOf(
                            SizedEntry("$HOME/DCIM", "DCIM", true, 38_000_000_000, 9_120, now), SizedEntry("$HOME/Telegram", "Telegram", true, 12_400_000_000, 4_011, now),
                            SizedEntry("$HOME/Music", "Music", true, 6_100_000_000, 412, now), SizedEntry("$HOME/Download", "Download", true, 5_300_000_000, 128, now),
                        ),
                        largestFiles = listOf(
                            SizedEntry("$HOME/backup-2026-10-01.tar.gz", "backup-2026-10-01.tar.gz", false, 1_840_000_000, 1, now),
                            SizedEntry("$HOME/DCIM/Camera/VID_20260812.mp4", "VID_20260812.mp4", false, 1_210_000_000, 1, now),
                        ),
                        engine = "Rust",
                    ),
                ),
                {},
            )
        },
        "editor-html" to Scenario { htmlEditorExample() },
        "editor-html-wide" to Scenario(w = 360, h = 640) {
            val source = remember { "<i id='xy'>a</i>".repeat(480) + "<h2 id='end'>Финиш</h2>" }
            val input = remember {
                val at = source.indexOf("Финиш")
                androidx.compose.foundation.text.input.TextFieldState(source, androidx.compose.ui.text.TextRange(at, at + 5))
            }
            val hits = remember { EditorMatches.find(source, "Финиш") }
            EditorScreen(EditorState("$HOME/Отчёт.html", loading = false, prefs = EditorPrefs(wrap = false),
                reveal = 1, findOpen = true, find = "Финиш", matches = hits), input, {}, snack())
        },
        "editor-appearance" to Scenario(w = 320, h = 620, fontScale = 1.3f) {
            htmlEditorExample(prefs = EditorPrefs(textSize = 19, indent = IndentMode.FOUR), appearance = true)
        },
        "editor-appearance-tv" to Scenario(w = 1024, h = 576) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                htmlEditorExample(prefs = EditorPrefs(textSize = 21, indent = IndentMode.TAB), appearance = true)
            }
        },
        "editor-zoom" to Scenario(w = 320, h = 620, fontScale = 1.3f) {
            htmlEditorExample(prefs = EditorPrefs(textSize = EditorPrefs.MAX_SIZE))
        },
        "editor-structure" to Scenario { htmlEditorExample(outline = true) },
        "editor-structure-tv" to Scenario(w = 1024, h = 576) {
            CompositionLocalProvider(LocalRemoteNav provides true) { htmlEditorExample(outline = true) }
        },
        "editor-go" to Scenario(w = 320, h = 620, fontScale = 1.3f) { htmlEditorExample(jump = true) },
        "editor-go-large" to Scenario(w = 1440, h = 810, density = 1f) { htmlEditorExample(jump = true) },
        "editor-replace" to Scenario { htmlEditorExample(replace = true) },
        "editor-replace-small" to Scenario(w = 320, h = 620, fontScale = 1.3f) { htmlEditorExample(replace = true) },
        "editor-replace-confirm" to Scenario(w = 768, h = 500) {
            CompositionLocalProvider(LocalRemoteNav provides true) { htmlEditorExample(replace = true, confirm = true) }
        },
        "editor-search-log" to Scenario {
            val log = remember { (1..200).joinToString("\n") { if (it % 5 == 0) "Обновление · Документы" else "Проверка файла №$it" } }
            val lines = remember { IndexedLines.build(log) }
            val matches = remember { EditorMatches.find(log, "Обновление") }
            val hit = remember { matches.next(0, 0, false)!!.let { ReadTarget(it, lines.rowAt(it)) } }
            EditorScreen(EditorState("$HOME/События.log", loading = false, readOnly = true, lines = lines,
                format = TextFormat("UTF-8", false, "\n"), findOpen = true, find = "Обновление", matches = matches,
                readTarget = hit), remember { androidx.compose.foundation.text.input.TextFieldState() }, {}, snack())
        },
        "editor-html-small" to Scenario(w = 320, h = 620, fontScale = 1.3f) { htmlEditorExample() },
        "editor-html-tv" to Scenario(w = 1024, h = 576) {
            CompositionLocalProvider(LocalRemoteNav provides true) { htmlEditorExample() }
        },
        "editor" to Scenario {
            EditorScreen(EditorState("$HOME/Заметки.txt", loading = false, format = TextFormat("UTF-8", false, "\n"), modified = true, findOpen = true, find = "хлеб", matches = remember { EditorMatches.find(editorText().text.toString(), "хлеб") }), remember { editorText() }, {}, snack())
        },
        "editor-narrow" to Scenario(w = 320, h = 590, fontScale = 1.3f) {
            val value = remember { editorText() }
            EditorScreen(EditorState("$HOME/Заметки.txt", loading = false, format = TextFormat("UTF-8", false, "\n"),
                prefs = EditorPrefs(wrap = false), findOpen = true, find = "о", matches = remember { EditorMatches.find(value.text.toString(), "о") }), value, {}, snack())
        },
        "editor-large" to Scenario(w = 760, h = 380) {
            EditorScreen(EditorState("$HOME/заметки об отпуске.txt", loading = false, format = TextFormat("UTF-8", false, "\n"), prefs = EditorPrefs(wrap = false)),
                remember { editorText() }, {}, snack())
        },
        "names-unicode" to Scenario {
            val entries = listOf("Озеро.абв🌇", "Поездка.abce\u0301", "Афиша.а👩‍💻", "отчёт.и\u0306").map { file(it, 4096) }
            WorkspaceScreen(ui(pane(1, items = entries), mode = ViewMode.GRID), {}, snack())
        },
        "editor-long-line" to Scenario(w = 360, h = 720) {
            val rows = remember { app.glassfm.feature.editor.IndexedLines.build("Начало файла\n" + "Отчёт🌅 ".repeat(1200) + "\nПродолжение") }
            EditorScreen(EditorState("$HOME/Отчёт.txt", loading = false, format = TextFormat("UTF-8", false, "\n"), readOnly = true,
                lines = rows), remember { androidx.compose.foundation.text.input.TextFieldState() }, {}, snack())
        },
        "editor-read" to Scenario {
            EditorScreen(EditorState("$HOME/events.log", loading = false, format = TextFormat("UTF-8", false, "\n"), readOnly = true,
                lines = List(450) { "Обработка изображения $it" }), remember { androidx.compose.foundation.text.input.TextFieldState() }, {}, snack())
        },
        "editor-ask" to Scenario(w = 320, h = 640, fontScale = 1.25f) {
            EditorScreen(EditorState("$HOME/Заметки.txt", loading = false, prompt = EditorPrompt(EditorQuestion.SAVE_CHANGES), modified = true), remember { editorText() }, {}, snack())
        },
        "editor-blank" to Scenario {
            EditorScreen(EditorState("$HOME/Новый файл.txt", loading = false, format = TextFormat("UTF-8", false, "\n")), remember { androidx.compose.foundation.text.input.TextFieldState() }, {}, snack())
        },
        "editor-error" to Scenario {
            EditorScreen(EditorState("$HOME/Сценарий.txt", loading = false, error = "Не удалось прочитать файл"), remember { androidx.compose.foundation.text.input.TextFieldState() }, {}, snack())
        },
        "editor-encoding" to Scenario(w = 320, h = 620, fontScale = 1.25f) {
            EditorScreen(
                EditorState("$HOME/Заметки.txt", loading = false, format = TextFormat("windows-1251", false, "\r\n"),
                    modified = true, prompt = EditorPrompt(EditorQuestion.USE_UTF8)),
                remember { androidx.compose.foundation.text.input.TextFieldState("Встречаем рассвет 🌅") }, {}, snack(),
            )
        },
        "editor-conflict" to Scenario {
            EditorScreen(EditorState("$HOME/Заметки.txt", loading = false, format = TextFormat("UTF-8", false, "\n"), modified = true, prompt = EditorPrompt(EditorQuestion.OVERWRITE)), remember { editorText() }, {}, snack())
        },
        "editor-recreate" to Scenario(w = 320, h = 620, fontScale = 1.25f) {
            EditorScreen(
                EditorState("$HOME/Заметки.txt", loading = false, format = TextFormat("UTF-8", false, "\n"),
                    modified = true, prompt = EditorPrompt(EditorQuestion.RECREATE)),
                remember { editorText() }, {}, snack(),
            )
        },
        "access" to Scenario { StorageAccessScreen(StorageAccess(false, 37, false, false), "Glass FM", null, false, {}, {}, {}) },
        "access-tv" to accessTv(),
        "access-tv-media" to accessTv(media = true, page = StoragePage.APP_DETAILS),
        "access-tv-manual" to accessTv(unavailable = true),
        "access-tv-modern" to accessTv(sdk = 34),
        "access-tv-small" to accessTv(width = 720, height = 405, fontScale = 1.15f),
        "tv-limited" to Scenario(w = 960, h = 540) {
            CompositionLocalProvider(LocalRemoteNav provides true) {
                val own = "$HOME/Android/data/app.glassfm/files"
                val folder = pane(18, Location.Folder(own), listOf(dir("Загрузки", 2, DAY, own))).copy(canUp = false)
                WorkspaceScreen(ui(folder).copy(limitedHome = own, roots = roots + (own to "Папка Glass FM")), {}, snack())
            }
        },
        "settings-narrow" to Scenario(w = 320, h = 760, fontScale = 1.3f) {
            SettingsScreen(AppSettings(), SettingsInfo("0.5.0", "Rust", "Не запущен", true, gyroAvailable = true), {}, {}, {})
        },
        "settings-tablet" to Scenario(w = 1024, h = 920, density = 1.5f) {
            SettingsScreen(AppSettings(liveBackground = false, gyroHighlights = false), SettingsInfo("0.5.0", "Rust", "Запущен, нужно разрешение", true, gyroAvailable = true), {}, {}, {})
        },
        "settings-no-gyro" to Scenario {
            SettingsScreen(AppSettings(), SettingsInfo("0.5.0", "Rust", "Не запущен", true, gyroAvailable = false), {}, {}, {})
        },
        "settings" to Scenario {
            SettingsScreen(AppSettings(), SettingsInfo("0.5.0", "Rust", "Запущен, нужно разрешение", true, gyroAvailable = true), {}, {}, {})
        },
        "icons" to Scenario(w = 444, h = 940) { IconSheet() },
        "launcher" to Scenario(h = 520) { LauncherSheet() },
        "cover" to Scenario(w = 1440, h = 500, density = 1f) { RepositoryCover() },
        // Смена темы волной: через 200 мс тёмная → светлая; смотреть кадр посередине (theme-wave@560).
        "theme-wave" to Scenario {
            var dark by remember { androidx.compose.runtime.mutableStateOf(true) }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                app.glassfm.core.designsystem.awaitFrameTime(200)
                dark = false
            }
            app.glassfm.core.designsystem.GlassTheme(dark) {
                app.glassfm.core.designsystem.GlassBackground { WorkspaceScreen(ui(home, mode = ViewMode.GRID), {}, snack()) }
            }
        },
        "places-net" to Scenario(h = 1940) { Box(Modifier.fillMaxSize().padding(8.dp)) { PlacesPanel(ui(home), {}, {}, Modifier.width(300.dp).glass(RoundedCornerShape(26.dp), fill = 0.1f)) } },
        "dlg-server" to Scenario { WorkspaceScreen(ui(home).copy(dialog = WsDialog.ServerEdit(null)), {}, snack()) },
        "dlg-server-ftp" to Scenario {
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.ServerEdit(app.glassfm.core.model.RemoteServer("f", app.glassfm.core.model.Protocol.FTP, "192.168.1.10", user = "me"))), {}, snack())
        },
        "dlg-server-yandex" to Scenario {
            val server = app.glassfm.core.model.RemoteServer("y", app.glassfm.core.model.Protocol.WEBDAVS, "webdav.yandex.ru", user = "ivan", label = "Яндекс.Диск")
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.ServerEdit(server)), {}, snack())
        },
        "dlg-server-nas" to Scenario {
            val server = app.glassfm.core.model.RemoteServer(
                "n", app.glassfm.core.model.Protocol.WEBDAVS, "192.168.1.20", port = 5006, user = "admin", password = "secret",
                path = "home/Фото", label = "Synology", allowSelfSigned = true,
            )
            WorkspaceScreen(ui(home).copy(dialog = WsDialog.ServerEdit(server)), {}, snack())
        },
        "remote" to Scenario {
            val root = "smb://ivan@nas.local/Public"
            val items = listOf(dir("Фильмы", 48, 30 * DAY, root), dir("Фото", 1_204, 2 * DAY, root), file("Отчёт.xlsx", 48_000, 1 * DAY, root))
            WorkspaceScreen(ui(pane(17, Location.Folder(root), items).copy(space = null)).copy(roots = roots + ("smb://ivan@nas.local/" to "Домашний NAS") + ("smb://ivan@nas.local" to "Домашний NAS")), {}, snack())
        },
    ) + viewerScenarios()
}

/** Находки «Найти в сети» для стенда: NAS, компьютер с Windows, этот телефон (Termux), Nextcloud. */
private val lanFound = listOf(
    app.glassfm.core.model.FoundServer(
        "192.168.1.20", "DiskStation",
        listOf(
            app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.SMB, 445),
            app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.SFTP, 22, "OpenSSH 8.2p1"),
            app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.WEBDAVS, 5006, "самоподписанный"),
        ),
    ),
    app.glassfm.core.model.FoundServer("192.168.1.34", "DESKTOP-7K2QF", listOf(app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.SMB, 445))),
    app.glassfm.core.model.FoundServer(
        "192.168.1.37", "Pixel", listOf(app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.SFTP, 8022, "OpenSSH 10.5")), isSelf = true,
    ),
    app.glassfm.core.model.FoundServer(
        "192.168.1.50", "cloud",
        listOf(app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.WEBDAV, 80, "Nextcloud", path = "remote.php/dav/files/")),
    ),
)

private fun accessTv(
    sdk: Int = 30,
    media: Boolean = false,
    page: StoragePage? = null,
    unavailable: Boolean = false,
    width: Int = 960,
    height: Int = 540,
    fontScale: Float = 1f,
) = Scenario(w = width, h = height, fontScale = fontScale) {
    CompositionLocalProvider(LocalRemoteNav provides true) {
        StorageAccessScreen(StorageAccess(true, sdk, false, media), "Glass FM", page, unavailable, {}, {}, {})
    }
}
