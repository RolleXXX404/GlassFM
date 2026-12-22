package app.glassfm.feature.viewer

import app.glassfm.core.fs.MediaDetails
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.FileTypes
import app.glassfm.core.model.Paths
import app.glassfm.core.model.ViewKind

/** Что показываем: путь (может быть сетевым или внутри архива), имя, чем показывать. */
data class ViewerItem(val path: String, val name: String, val kind: ViewKind) {
    companion object {
        /** null — встроенный просмотр такой файл не покажет. */
        fun of(path: String): ViewerItem? {
            val name = Paths.name(path)
            return FileTypes.viewKind(name)?.let { ViewerItem(path, name, it) }
        }
    }
}

/** Готовность страницы: файл ещё копируется (из сети, архива), готов (путь, который читается напрямую) или не вышло. */
sealed interface PageState {
    /** [progress] — доля скопированного; null — неизвестно (или ещё не началось). */
    data class Preparing(val progress: Float?) : PageState
    data class Ready(val file: String) : PageState
    data class Failed(val message: String) : PageState
}

/** Сведения о файле на листе «Подробнее». */
data class FileInfo(val name: String, val rows: List<Pair<String, String>>)

data class ViewerUi(
    val items: List<ViewerItem>,
    val index: Int,
    val pages: Map<String, PageState> = emptyMap(),
    /** Панели поверх (имя, кнопки); нажатие по фото прячет их — смотреть без рамок. */
    val chrome: Boolean = true,
    val info: FileInfo? = null,
    /** Можно ли текущий в корзину (локальный файл, корзина включена) и показать в папке (не запись архива). */
    val canTrash: Boolean = false,
    val canLocate: Boolean = true,
    val pendingTrash: String? = null,
) {
    val current: ViewerItem? get() = items.getOrNull(index)
}

sealed interface ViewerAction {
    data class Page(val index: Int) : ViewerAction
    data object ToggleChrome : ViewerAction
    data object Back : ViewerAction
    data object Share : ViewerAction
    data object OpenWith : ViewerAction
    data object ShowInFolder : ViewerAction
    data object Trash : ViewerAction
    data object Info : ViewerAction
    data object CloseInfo : ViewerAction
    data object Retry : ViewerAction
    /** Трек доиграл — дальше по списку (музыка). */
    data object Ended : ViewerAction
}

sealed interface ViewerEvent {
    data object Close : ViewerEvent
    data class Share(val path: String) : ViewerEvent
    data class OpenWith(val path: String) : ViewerEvent
    data class ShowInFolder(val path: String) : ViewerEvent
    data class Trash(val path: String) : ViewerEvent
    data class Message(val text: String) : ViewerEvent
}

/** Что просмотру нужно от приложения. В тестах и на стенде — подделки. */
interface ViewerEnv {
    /** Путь, который читается напрямую: сам файл или копия (сеть, архив, Android/data); [progress] — доля скопированного. */
    suspend fun localFile(path: String, progress: (Float) -> Unit): String

    suspend fun stat(path: String): FileItem?

    /** Размеры, камера, длительность — по локальному файлу. */
    val details: MediaDetails

    /** Файл уйдёт в корзину без вопросов: локальный и корзина включена (иначе — только из обозревателя). */
    fun canTrash(path: String): Boolean
}

/** Состояние плеера видео и музыки — для экранов (сам плеер — в android/). */
data class PlayerUi(
    val ready: Boolean = false,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** Размер кадра видео (для пропорций поверхности). */
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val error: String? = null,
    /** Из тегов: название, исполнитель, альбом. */
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
)
