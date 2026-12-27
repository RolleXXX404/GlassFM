package app.glassfm.feature.viewer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.Paths
import app.glassfm.core.model.ViewKind
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.formatFullDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Просмотр списка файлов: какая страница открыта, что из файлов уже готово к показу.
 * Текущая страница и соседние готовятся заранее (листание без ожидания); файл из сети или
 * архива сначала копируется — с долей готовности. Дальние недокачанные — отменяются.
 */
class ViewerViewModel(private val env: ViewerEnv, items: List<ViewerItem>, start: Int) : ViewModel() {
    private val _state = MutableStateFlow(caps(ViewerUi(items, start.coerceIn(0, (items.size - 1).coerceAtLeast(0)))))
    val state: StateFlow<ViewerUi> = _state

    private val _events = Channel<ViewerEvent>(Channel.BUFFERED)
    val events: Flow<ViewerEvent> = _events.receiveAsFlow()

    private val jobs = HashMap<String, Job>()
    private var infoJob: Job? = null

    init {
        prepareAround()
    }

    fun onAction(a: ViewerAction) {
        val current = _state.value.current
        when (a) {
            is ViewerAction.Page -> goTo(a.index)
            ViewerAction.ToggleChrome -> _state.update { it.copy(chrome = !it.chrome) }
            ViewerAction.Back -> if (_state.value.info != null) closeInfo() else emit(ViewerEvent.Close)
            ViewerAction.Share -> current?.let { emit(ViewerEvent.Share(it.path)) }
            ViewerAction.OpenWith -> current?.let { emit(ViewerEvent.OpenWith(it.path)) }
            ViewerAction.ShowInFolder -> current?.takeIf { _state.value.canLocate }?.let { emit(ViewerEvent.ShowInFolder(it.path)) }
            ViewerAction.Trash -> trash()
            ViewerAction.Info -> loadInfo()
            ViewerAction.CloseInfo -> closeInfo()
            ViewerAction.Retry -> current?.let {
                if (jobs[it.path]?.isActive == true) return
                _state.update { s -> s.copy(pages = s.pages - it.path) }
                prepare(it)
            }
            ViewerAction.Ended -> {
                // Музыка — подряд по списку; последняя доиграла — остаёмся на ней.
                val s = _state.value
                if (current?.kind == ViewKind.AUDIO && s.index < s.items.size - 1 && s.items[s.index + 1].kind == ViewKind.AUDIO) goTo(s.index + 1)
            }
        }
    }

    private fun emit(e: ViewerEvent) {
        _events.trySend(e)
    }

    private fun goTo(index: Int) {
        val s = _state.value
        if (s.items.isEmpty()) return
        val i = index.coerceIn(0, s.items.size - 1)
        if (i == s.index) return
        closeInfo()
        _state.update { caps(it.copy(index = i)) }
        prepareAround()
    }

    /** Что можно с текущим: в корзину — только локальный при включённой корзине; «в папке» — не для записи архива. */
    private fun caps(s: ViewerUi): ViewerUi {
        val path = s.current?.path ?: return s.copy(canTrash = false, canLocate = false)
        return s.copy(
            canTrash = env.canTrash(path),
            canLocate = ArchivePaths.split(path) == null,
            // У аудио нет полноэкранного жеста, который вернул бы спрятанные на фото кнопки.
            chrome = s.chrome || s.current?.kind == ViewKind.AUDIO || s.pages[path] is PageState.Failed,
        )
    }

    /** Готовим текущую и соседние; дальние недокачанные копии отменяем — сеть нужна текущей. */
    private fun prepareAround() {
        val s = _state.value
        val near = listOfNotNull(s.items.getOrNull(s.index), s.items.getOrNull(s.index + 1), s.items.getOrNull(s.index - 1))
        val keep = near.mapTo(HashSet()) { it.path }
        for (path in jobs.keys.filter { it !in keep }) jobs.remove(path)?.cancel()
        // На каждом обновлении прогресса копируется карта страниц. Оставляем
        // небольшой запас для обратного движения, независимо от длины альбома.
        val window = (s.index - 4..s.index + 4).mapNotNullTo(HashSet()) { s.items.getOrNull(it)?.path }
        _state.update { state ->
            val retained = state.pages.filter { (path, page) ->
                if (page is PageState.Preparing) path in keep else path in window
            }
            if (retained.size == state.pages.size) state else state.copy(pages = retained)
        }
        near.forEach(::prepare)
    }

    private fun prepare(item: ViewerItem) {
        val page = _state.value.pages[item.path]
        if (page is PageState.Ready || page is PageState.Failed || jobs[item.path]?.isActive == true) return
        setPage(item.path, PageState.Preparing(null))
        jobs[item.path] = viewModelScope.launch {
            val owner = currentCoroutineContext().job
            val result = try {
                PageState.Ready(env.localFile(item.path) { p ->
                    setPage(item.path, PageState.Preparing(p.takeIf { it.isFinite() }?.coerceIn(0f, 1f)), owner)
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PageState.Failed(e.humanMessage())
            }
            setPage(item.path, result, owner)
        }
    }

    private fun setPage(path: String, page: PageState, owner: Job? = null) = _state.update {
        if (owner != null && (!owner.isActive || it.pages[path] !is PageState.Preparing)) return@update it
        if (it.pages[path] == page) return@update it
        it.copy(
            pages = it.pages + (path to page),
            chrome = it.chrome || (page is PageState.Failed && it.current?.path == path),
        )
    }

    private fun trash() {
        val s = _state.value
        val item = s.current ?: return
        if (!s.canTrash || s.pendingTrash != null) return
        _state.update { it.copy(pendingTrash = item.path) }
        emit(ViewerEvent.Trash(item.path))
    }

    /** Пока работала очередь, пользователь мог перейти на другой снимок. */
    fun onTrashResult(path: String, moved: Boolean) {
        val s = _state.value
        if (s.pendingTrash != path) return
        _state.update { it.copy(pendingTrash = null) }
        val item = s.items.firstOrNull { it.path == path } ?: return
        if (!moved) {
            _state.update { it.copy(chrome = true) }
            emit(ViewerEvent.Message("Не удалось переместить «${item.name}» в корзину. Повторите из папки."))
            return
        }
        val rest = s.items - item
        jobs.remove(path)?.cancel()
        if (rest.isEmpty()) {
            closeInfo()
            _state.update { caps(it.copy(items = emptyList(), index = 0, pages = emptyMap())) }
            emit(ViewerEvent.Close)
            return
        }
        val current = s.current
        val index = if (current == item || current == null) {
            closeInfo()
            s.index.coerceAtMost(rest.lastIndex)
        } else rest.indexOf(current).coerceAtLeast(0)
        _state.update { caps(it.copy(items = rest, index = index, pages = it.pages - path)) }
        emit(ViewerEvent.Message("«${item.name}» в корзине"))
        prepareAround()
    }

    private fun closeInfo() {
        infoJob?.cancel()
        if (_state.value.info != null) _state.update { it.copy(info = null) }
    }

    private fun loadInfo() {
        val item = _state.value.current ?: return
        infoJob?.cancel()
        infoJob = viewModelScope.launch {
            val stat = try {
                env.stat(item.path)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            ensureActive()
            val rows = buildList {
                if (stat != null) {
                    add("Размер" to if (stat.sizeKnown && stat.sizeBytes >= 0) formatBytes(stat.sizeBytes) else "Неизвестен")
                    if (stat.modifiedMs > 0) add("Изменён" to formatFullDate(stat.modifiedMs))
                }
                Paths.parent(item.path)?.let { add("Папка" to it) }
            }
            // Размеры, камера, длительность — по готовому локальному файлу (копии из сети — тоже).
            val local = (_state.value.pages[item.path] as? PageState.Ready)?.file
            val media = if (local != null && stat != null) {
                try {
                    env.details.details(stat.copy(path = local))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }
            ensureActive()
            if (_state.value.current == item) _state.update { it.copy(info = FileInfo(item.name, media + rows)) }
        }
    }
}
