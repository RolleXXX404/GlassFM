package app.glassfm.feature.browser

import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.archive.CompressionLevel
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.DuplicateProgress
import app.glassfm.core.fs.DuplicateReport
import app.glassfm.core.fs.OpSnapshot
import app.glassfm.core.fs.RecoveryFile
import app.glassfm.core.fs.RecoveryNotice
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.Bookmark
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.FoundServer
import app.glassfm.core.model.FoundService
import app.glassfm.core.model.Location
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SmbShare
import app.glassfm.core.model.SortSpec
import app.glassfm.core.model.StorageVolume
import app.glassfm.core.model.TrashInfo
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.ViewPrefs
import app.glassfm.core.model.formatBytes

// ------------------------------------------------------------------ панели и вкладки

enum class ErrorKind { GENERIC, NEEDS_SHIZUKU, PASSWORD }

data class PaneError(val message: String, val kind: ErrorKind = ErrorKind.GENERIC)

/** В размер выделения входят только файлы. Неполную сумму не показываем как точную. */
internal class ItemTotals(items: List<FileItem>) {
    val files: Int
    val folders: Int
    val bytes: Long?
    val sizeLabel: String?

    init {
        var count = 0
        var sum = 0L
        var known = true
        for (item in items) {
            if (item.isDirectory) continue
            count++
            if (!item.sizeKnown || item.sizeBytes < 0 || item.sizeBytes > Long.MAX_VALUE - sum) {
                known = false
            } else {
                sum += item.sizeBytes
            }
        }
        files = count
        folders = items.size - count
        bytes = if (known) sum else null
        sizeLabel = when {
            count == 0 -> null
            known -> formatBytes(sum)
            else -> "Размер неизвестен"
        }
    }
}

data class PaneUi(
    val id: Long,
    val location: Location,
    /** Видимые объекты (без скрытых, с фильтром, отсортированы); null — первая загрузка. */
    val items: List<FileItem>? = null,
    /** Всего объектов в месте и сколько из них скрыто настройкой «скрытые файлы». */
    val total: Int = 0,
    val hidden: Int = 0,
    val loading: Boolean = true,
    val error: PaneError? = null,
    val selected: Set<String> = emptySet(),
    val selectionMode: Boolean = false,
    /** Строка фильтра по имени; null — панель фильтра закрыта. */
    val filter: String? = null,
    val canBack: Boolean = false,
    val canForward: Boolean = false,
    val canUp: Boolean = false,
    /** Результатов поиска больше, чем показано. */
    val truncated: Boolean = false,
    /** Свободно / всего на томе текущей папки. */
    val space: Pair<Long, Long>? = null,
    /**
     * Номер появления: растёт, когда в панели впервые показано содержимое нового места.
     * По нему элементы въезжают каскадом; обновление той же папки его не меняет.
     */
    val appear: Long = 0,
) {
    /** Панель действий и строка состояния читают один и тот же снимок в порядке отображения. */
    val selectedItems: List<FileItem> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (selected.isEmpty()) return@lazy emptyList()
        val result = ArrayList<FileItem>(minOf(items?.size ?: 0, selected.size))
        for (item in items.orEmpty()) {
            if (item.path in selected) result.add(item)
            if (result.size == selected.size) break
        }
        result
    }

    internal val selectionTotals by lazy(LazyThreadSafetyMode.PUBLICATION) { ItemTotals(selectedItems) }
    internal val trashTotals by lazy(LazyThreadSafetyMode.PUBLICATION) { ItemTotals(items.orEmpty()) }
}

data class TabUi(val id: Long, val panes: List<Long>, val activePane: Long)

// ------------------------------------------------------------------ места (панель слева)

enum class PlaceKind { DOWNLOAD, CAMERA, PICTURES, DOCUMENTS, MUSIC, MOVIES, ANDROID_DATA, FOLDER }

data class Place(val label: String, val path: String, val kind: PlaceKind)

enum class ShizukuState { UNAVAILABLE, NEEDS_PERMISSION, READY }

data class PlacesUi(
    val volumes: List<StorageVolume> = emptyList(),
    val folders: List<Place> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val shizuku: ShizukuState = ShizukuState.UNAVAILABLE,
    val trashCount: Int = 0,
    /** Сетевые папки (SFTP, SMB, FTP). */
    val servers: List<RemoteServer> = emptyList(),
)

// ------------------------------------------------------------------ буфер, поиск, режимы

/**
 * Буфер обмена. [archive] не null — это записи архива: «вставить» = распаковать их,
 * [base] — папка внутри архива, путь которой отрезается.
 */
data class Clipboard(val paths: List<String>, val cut: Boolean, val archive: String? = null, val base: String = "")

enum class SearchScope(val label: String) { HERE("В этой папке"), VOLUME("Во всём хранилище") }

data class SearchUi(
    val paneId: Long,
    val query: SearchQuery,
    val scope: SearchScope = SearchScope.HERE,
    /** Папка, откуда начат поиск. */
    val origin: String,
    val showFilters: Boolean = false,
)

/** Другое приложение просит выбрать файл (ACTION_GET_CONTENT). */
data class PickRequest(val multiple: Boolean, val mime: String?)

/** Нам поделились файлами: выбрать папку и сохранить. */
data class IncomingShare(val count: Int)

// ------------------------------------------------------------------ диалоги

data class PropertiesUi(
    val items: List<FileItem>,
    val title: String,
    val type: String,
    val location: String?,
    val sizeBytes: Long? = null,
    val files: Long? = null,
    val dirs: Long? = null,
    val computing: Boolean = true,
    val modified: Long? = null,
    val created: Long? = null,
    val accessed: Long? = null,
    val permissions: String? = null,
    val owner: String? = null,
    val linkTarget: String? = null,
    val media: List<Pair<String, String>> = emptyList(),
    val breakdown: Map<FileCategory, Long> = emptyMap(),
    val checksums: List<Pair<String, String>> = emptyList(),
    val checksumProgress: Float? = null,
    val trash: TrashInfo? = null,
    val space: Pair<Long, Long>? = null,
    val sizeError: String? = null,
)

enum class ExtractTarget { HERE, NEW_FOLDER, OTHER_PANE }

sealed interface WsDialog {
    data class NewItem(val folder: Boolean, val suggested: String) : WsDialog
    data class Rename(val item: FileItem) : WsDialog
    data class BatchRename(val items: List<FileItem>) : WsDialog
    /** Вопрос сравнивается по ссылке. До окончания проверки count равен нулю. */
    class ConfirmDelete(
        val emptyTrash: Boolean,
        val count: Int = 0,
        val names: List<String> = emptyList(),
        val unavailable: Int = 0,
    ) : WsDialog
    data class Properties(val ui: PropertiesUi) : WsDialog
    data class Compress(val paths: List<String>, val suggested: String) : WsDialog
    /** [selection] — записи архива (при просмотре архива) или null — весь архив. */
    data class Extract(val archive: String, val selection: List<String>?, val base: String, val otherPane: String?) : WsDialog
    data class OpenAs(val item: FileItem) : WsDialog
    data object ViewOptions : WsDialog
    data object StorageReview : WsDialog
    data class FavoriteFiles(val opening: String? = null, val error: String? = null) : WsDialog
    data class Duplicates(
        val request: Long,
        val root: String,
        val progress: DuplicateProgress = DuplicateProgress(),
        val report: DuplicateReport? = null,
        val error: String? = null,
        val selected: Set<String> = emptySet(),
        val confirmation: Long? = null,
    ) : WsDialog {
        val selectedBytes: Long by lazy(LazyThreadSafetyMode.PUBLICATION) {
            report?.groups.orEmpty().sumOf { group ->
                group.copies.sumOf { if (it.path in selected) it.sizeBytes else 0L }
            }
        }
    }
    /** [openAfter] — запись, которую открыть, когда пароль введут (иначе архив просто перечитывается). */
    data class ArchivePassword(
        val archive: String,
        val wrong: Boolean,
        val openAfter: String? = null,
        val shareAfter: List<String>? = null,
    ) : WsDialog
    data object Operations : WsDialog
    data class RecoveryFiles(val id: String, val files: List<RecoveryFile>? = null, val error: String? = null) : WsDialog
    data class ItemMenu(val items: List<FileItem>) : WsDialog
    data object Shortcuts : WsDialog
    /**
     * Добавить или изменить сетевую папку; [server] null — новая. [draft] — заготовка новой
     * (из «Найти в сети»), [shares] — общие папки SMB, если их запросили кнопкой.
     */
    data class ServerEdit(val server: RemoteServer?, val draft: RemoteServer? = null, val shares: SharesUi? = null) : WsDialog

    /** «Найти в сети». */
    data class Discover(val ui: DiscoverUi) : WsDialog
}

/** Ход поиска серверов в локальной сети. */
data class DiscoverUi(
    /** «Wi-Fi · 192.168.1.0/24». */
    val network: String? = null,
    val scanning: Boolean = true,
    val progress: Float = 0f,
    /** В порядке нахождения: новые — внизу, список не прыгает. */
    val found: List<FoundServer> = emptyList(),
    val error: String? = null,
    /** Android 17+: искать можно только с разрешением на локальную сеть — ждём его. */
    val needsPermission: Boolean = false,
)

/** Общие папки SMB-сервера для выбора в диалоге подключения. */
sealed interface SharesUi {
    data object Loading : SharesUi
    data class Loaded(val shares: List<SmbShare>) : SharesUi
    data class Failed(val message: String) : SharesUi
}

// ------------------------------------------------------------------ состояние экрана

data class WorkspaceUi(
    val tabs: List<TabUi>,
    val activeTabId: Long,
    val panes: Map<Long, PaneUi>,
    val clipboard: Clipboard? = null,
    val settings: AppSettings = AppSettings(),
    val places: PlacesUi = PlacesUi(),
    val operations: List<OpSnapshot> = emptyList(),
    val interrupted: List<RecoveryNotice> = emptyList(),
    val dialog: WsDialog? = null,
    val search: SearchUi? = null,
    /** Текст в поле адреса; null — показываются хлебные крошки. */
    val pathEdit: String? = null,
    val undoLabel: String? = null,
    /** Корни для хлебных крошек: путь → подпись. */
    val roots: Map<String, String> = emptyMap(),
    val pick: PickRequest? = null,
    val incoming: IncomingShare? = null,
    /** Собственная папка приложения при работе без полного доступа. */
    val limitedHome: String? = null,
) {
    val prefs: ViewPrefs get() = settings.view
    val activeTab: TabUi get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
    val activePane: PaneUi get() = panes[activeTab.activePane] ?: activeTab.panes.firstNotNullOfOrNull { panes[it] } ?: panes.values.first()
    val split: Boolean get() = activeTab.panes.size > 1

    /** Из обычной папки сравниваем только её дерево. Из подборки предлагаем основной том. */
    val duplicateRoot: String?
        get() {
            if (limitedHome != null || pick != null || incoming != null) return null
            val path = (activePane.location as? Location.Folder)?.path
            val volumes = places.volumes.filter { it.kind != app.glassfm.core.model.VolumeKind.ROOT }
            if (path != null && volumes.any { app.glassfm.core.model.Paths.isSameOrInside(path, it.path) }) return path
            return volumes.firstOrNull()?.path
        }

    /** Вторая панель вкладки (для «в другую панель»). */
    val otherPane: PaneUi? get() = activeTab.panes.firstOrNull { it != activeTab.activePane }?.let { panes[it] }
}

// ------------------------------------------------------------------ действия

sealed interface WsAction {
    // навигация
    data class Open(val location: Location, val newTab: Boolean = false) : WsAction
    data class OpenItem(val paneId: Long, val item: FileItem) : WsAction
    data object Back : WsAction
    data object Forward : WsAction
    data object Up : WsAction
    data object Refresh : WsAction
    data class FocusPane(val paneId: Long) : WsAction
    data class EditPath(val text: String?) : WsAction
    data object SubmitPath : WsAction

    // выделение и жесты
    data class Tap(val paneId: Long, val item: FileItem) : WsAction
    data class DoubleTap(val paneId: Long, val item: FileItem) : WsAction
    data class LongPress(val paneId: Long, val item: FileItem) : WsAction
    data class SecondaryClick(val paneId: Long, val item: FileItem) : WsAction
    data object SelectAll : WsAction
    data object InvertSelection : WsAction
    data object SelectRange : WsAction
    data object ClearSelection : WsAction

    // вкладки и панели
    data class NewTab(val location: Location? = null) : WsAction
    data class CloseTab(val tabId: Long) : WsAction
    data class SelectTab(val tabId: Long) : WsAction
    data object ToggleSplit : WsAction
    data object SwapPanes : WsAction

    // вид
    data class SetViewMode(val mode: ViewMode) : WsAction
    data class SetSort(val sort: SortSpec) : WsAction
    data object ToggleHidden : WsAction
    data object ToggleThumbnails : WsAction
    data class SetTheme(val mode: app.glassfm.core.model.ThemeMode) : WsAction
    data class SetFilter(val text: String?, val paneId: Long? = null) : WsAction

    // поиск
    data object OpenSearch : WsAction
    data object CloseSearch : WsAction
    data class UpdateSearch(val query: SearchQuery, val scope: SearchScope) : WsAction
    data object ToggleSearchFilters : WsAction

    // буфер и операции
    data class Copy(val paths: List<String>? = null) : WsAction
    data class Cut(val paths: List<String>? = null) : WsAction
    data object Paste : WsAction
    data object ClearClipboard : WsAction
    data class ToOtherPane(val move: Boolean) : WsAction
    data class Trash(val paths: List<String>? = null) : WsAction
    data class Delete(val paths: List<String>? = null) : WsAction
    data class ConfirmDeletion(val question: WsDialog.ConfirmDelete) : WsAction
    data class Restore(val paths: List<String>? = null) : WsAction
    data object EmptyTrash : WsAction
    data class Rename(val path: String, val newName: String) : WsAction
    data class RenameMany(val pairs: List<Pair<String, String>>) : WsAction
    data class Create(val folder: Boolean, val name: String) : WsAction
    data class Duplicate(val paths: List<String>? = null) : WsAction
    data class FindDuplicates(val root: String) : WsAction
    /** null переключает выбор всех копий, кроме оставляемой в каждой группе. */
    data class SelectCopies(val request: Long, val path: String? = null) : WsAction
    data class TrashCopies(val request: Long, val confirmation: Long? = null) : WsAction
    data class Compress(val paths: List<String>, val name: String, val format: ArchiveFormat, val level: CompressionLevel, val password: String?) : WsAction {
        override fun toString() = "Compress(count=${paths.size}, format=$format, level=$level)"
    }
    data class Extract(val archive: String, val selection: List<String>?, val base: String, val target: ExtractTarget) : WsAction
    data class ArchivePassword(val archive: String, val password: String?, val openAfter: String? = null) : WsAction {
        override fun toString() = "ArchivePassword"
    }
    data object Undo : WsAction

    // операции в работе
    data class AnswerPrompt(val opId: Long, val promptId: Long, val answer: Answer) : WsAction
    data class CancelOp(val opId: Long) : WsAction
    data class PauseOp(val opId: Long) : WsAction
    data class ResumeOp(val opId: Long) : WsAction
    data class DismissOp(val opId: Long) : WsAction
    data class RecoverOperation(val id: String) : WsAction
    data class ShowRecoveryFiles(val id: String) : WsAction
    data class OpenRecoveryFolder(val id: String) : WsAction
    data class ForgetRecovery(val id: String) : WsAction

    // диалоги
    data class ShowDialog(val dialog: WsDialog) : WsAction
    data object DismissDialog : WsAction
    data class ShowProperties(val paths: List<String>? = null) : WsAction
    data object ComputeChecksums : WsAction
    data class AskRename(val paths: List<String>? = null) : WsAction
    data class AskCompress(val paths: List<String>? = null) : WsAction
    data class AskExtract(val archive: String? = null) : WsAction
    data class AskNew(val folder: Boolean) : WsAction

    // во внешний мир
    data class Share(val paths: List<String>? = null) : WsAction
    data class OpenWith(val path: String, val mime: String? = null) : WsAction
    data class CopyPath(val paths: List<String>? = null) : WsAction
    data class ShowInFolder(val path: String) : WsAction
    data class PinShortcut(val path: String) : WsAction
    data class ToggleBookmark(val path: String) : WsAction
    data class MarkFiles(val paths: List<String>, val favorite: Boolean) : WsAction
    data class OpenFavorite(val path: String) : WsAction
    data class RemoveBookmark(val path: String) : WsAction
    data class Analyze(val path: String? = null) : WsAction
    data class Edit(val path: String) : WsAction
    data object OpenSettings : WsAction
    data object RequestShizuku : WsAction
    data object RequestStorageAccess : WsAction
    data class Pick(val paths: List<String>? = null) : WsAction
    data object CancelPick : WsAction
    data object SaveIncoming : WsAction
    data object CancelIncoming : WsAction

    // сеть
    data object AddServer : WsAction
    /** Быстрый просмотр (Пробел, «Просмотр» в меню): [paths] null — выделенное в панели. */
    data class QuickLook(val paths: List<String>? = null) : WsAction
    /** Открыть «Найти в сети» и начать поиск (или начать заново). */
    data object DiscoverServers : WsAction
    /** Подключиться к найденному: диалог с заготовкой. */
    data class ConnectFound(val server: FoundServer, val service: FoundService) : WsAction
    /** Показать общие папки SMB-сервера (с именем и паролем из диалога). */
    data class LoadShares(val draft: RemoteServer) : WsAction
    data class EditServer(val id: String) : WsAction
    data class SaveServer(val server: RemoteServer, val connect: Boolean) : WsAction
    /** Открыть сетевую папку: без указанной папки — домашнюю папку пользователя, как Dolphin. */
    data class OpenServer(val server: RemoteServer, val newTab: Boolean = false) : WsAction
    data class DeleteServer(val id: String) : WsAction
}

/** Побочные действия, которые выполняет Android-слой. */
sealed interface WsEvent {
    data class OpenFile(val path: String, val mime: String? = null, val chooser: Boolean = false, val readOnly: Boolean = false) : WsEvent
    data class Share(val paths: List<String>) : WsEvent
    data class CopyText(val text: String) : WsEvent
    data class InstallApk(val path: String) : WsEvent
    data class PinShortcut(val path: String, val label: String) : WsEvent
    data class OpenEditor(val path: String) : WsEvent
    /** Встроенный просмотр: что листать и с какого начать. */
    data class OpenViewer(val paths: List<String>, val index: Int) : WsEvent
    data class OpenAnalytics(val path: String) : WsEvent
    data object OpenSettings : WsEvent
    data object RequestShizuku : WsEvent
    data object RequestStorageAccess : WsEvent
    data class Snack(val text: String, val undo: Boolean = false, val details: Boolean = false) : WsEvent
    data class Picked(val paths: List<String>) : WsEvent
    data object PickCancelled : WsEvent
    data class SaveIncoming(val destDir: String) : WsEvent
    data object IncomingCancelled : WsEvent
    data object OperationStarted : WsEvent
    /** Android 17+: спросить разрешение на локальную сеть («Устройства поблизости»). */
    data object RequestLocalNetwork : WsEvent
}
