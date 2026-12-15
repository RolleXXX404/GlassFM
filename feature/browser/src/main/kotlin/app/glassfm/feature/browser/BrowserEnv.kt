package app.glassfm.feature.browser

import app.glassfm.core.archive.ArchiveOperations
import app.glassfm.core.fs.DirectoryWatcher
import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.MediaDetails
import app.glassfm.core.fs.MediaLibrary
import app.glassfm.core.fs.OperationQueue
import app.glassfm.core.fs.StorageAnalyzer
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.Transfer
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.SavedTabs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Всё, что обозревателю нужно от приложения. В тестах и на стенде — подделки. */
interface BrowserEnv {
    val resolver: VfsResolver
    val ops: FileOperations
    val archives: ArchiveOperations
    val queue: OperationQueue
    val analyzer: StorageAnalyzer
    val trash: TrashStore
    val media: MediaLibrary
    val details: MediaDetails
    val watcher: DirectoryWatcher
    val settings: StateFlow<AppSettings>
    fun updateSettings(transform: (AppSettings) -> AppSettings)
    val places: StateFlow<PlacesUi>
    fun refreshPlaces()
    /** Свободно и всего на томе пути. */
    fun space(path: String): Pair<Long, Long>?
    fun savedTabs(): SavedTabs?
    fun saveTabs(tabs: SavedTabs)
    /** Папка «Память устройства». */
    val homePath: String
    /** Путь доступен только через Shizuku, а он не готов. */
    fun needsShizuku(path: String): Boolean

    /** Сохранить сетевую папку (новую или изменённую) и разорвать старое подключение. */
    fun saveServer(server: app.glassfm.core.model.RemoteServer)
    fun deleteServer(id: String)

    /** Поиск серверов в локальной сети телефона; null — телефон не в локальной сети (нет Wi-Fi). */
    fun discover(): Discovery?

    /** Android 17+: в локальную сеть — только с разрешением «Устройства поблизости»; раньше — всегда. */
    val localNetworkAllowed: StateFlow<Boolean>

    /** Общие папки SMB-сервера с этими учётными данными (для выбора в диалоге подключения). */
    suspend fun smbShares(server: app.glassfm.core.model.RemoteServer): List<app.glassfm.core.model.SmbShare>
}

/** Поиск в сети: где ищем («Wi-Fi · 192.168.1.0/24») и поток находок. */
class Discovery(val network: String, val events: Flow<app.glassfm.core.model.DiscoveryEvent>)

/** Отмена последнего действия — как Ctrl+Z в Dolphin и Проводнике. */
sealed interface UndoAction {
    val label: String

    /** Вернуть объекты на прежние места (отмена переноса и переименования). */
    data class Relocate(override val label: String, val pairs: List<Transfer>) : UndoAction

    /**
     * Вернуть прежние имена после пакетного переименования — тоже пакетом (через временные
     * имена): обмен «a↔b» по одному упёрся бы сам в себя и спросил бы «заменить?».
     */
    data class RenameBack(override val label: String, val pairs: List<Transfer>) : UndoAction

    /** Убрать созданное (копии, архивы, распакованное) — в корзину, не безвозвратно. */
    data class TrashCreated(override val label: String, val paths: List<String>) : UndoAction

    /** Вернуть удалённое в корзину. */
    data class RestoreTrashed(override val label: String, val trashedPaths: List<String>) : UndoAction
}
