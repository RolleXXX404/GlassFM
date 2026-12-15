package app.glassfm.feature.browser

import app.glassfm.core.archive.PasswordRequiredException
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.SortKey
import app.glassfm.core.model.SortSpec
import app.glassfm.core.model.ViewPrefs
import app.glassfm.core.model.arrange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class Listing(val items: List<FileItem>, val truncated: Boolean = false)

/** Что панели нужно от мира: содержимое мест, родитель, наблюдение за папкой, место на томе. */
interface PaneEnv {
    suspend fun list(location: Location): Listing
    fun parentOf(location: Location): Location?
    fun changes(location: Location): Flow<Unit>?
    fun space(location: Location): Pair<Long, Long>?
    fun errorKind(location: Location, error: Throwable): ErrorKind
}

/**
 * Одна панель: место, история «назад/вперёд», содержимое, выделение, фильтр.
 * Как в Dolphin, «назад» — по истории, «вверх» — к родителю; выделение переживает обновление.
 */
class PaneController(
    val id: Long,
    initial: Location,
    private val scope: CoroutineScope,
    private val env: PaneEnv,
    private val prefs: () -> ViewPrefs,
) {
    private val _state = MutableStateFlow(PaneUi(id, initial))
    val state: StateFlow<PaneUi> = _state.asStateFlow()
    val location: Location get() = _state.value.location

    private val backStack = ArrayList<Location>()
    private val forwardStack = ArrayList<Location>()
    private var raw: List<FileItem> = emptyList()
    private var loadJob: Job? = null
    private var watchJob: Job? = null
    private var arrangeJob: Job? = null

    /** За каким местом сейчас следит наблюдатель (объявлено до init: load() пишет сюда сразу). */
    private var watchedKey: String? = null

    /** Выделенный последним — начало диапазона. */
    private var anchor: String? = null

    /** Выделить после загрузки («Показать в папке», только что созданный объект). */
    private var pendingSelect: String? = null

    /** Изменилось, пока панель была не видна: обновить при показе. */
    var stale = false

    init {
        load(initial, keepSelection = false)
    }

    fun open(target: Location) {
        if (target == location) {
            refresh()
            return
        }
        backStack += location
        forwardStack.clear()
        load(target, keepSelection = false)
    }

    /** Смена места без записи в историю (уточнение поиска). */
    fun replace(target: Location) {
        if (target != location) load(target, keepSelection = false)
    }

    fun back(): Boolean {
        val previous = backStack.removeLastOrNull() ?: return false
        forwardStack += location
        load(previous, keepSelection = false)
        return true
    }

    fun forward(): Boolean {
        val next = forwardStack.removeLastOrNull() ?: return false
        backStack += location
        load(next, keepSelection = false)
        return true
    }

    fun up(): Boolean {
        val parent = env.parentOf(location) ?: return false
        open(parent)
        return true
    }

    fun refresh(keepSelection: Boolean = true) {
        stale = false
        load(location, keepSelection)
    }

    private fun load(target: Location, keepSelection: Boolean) {
        loadJob?.cancel()
        // Сортировка прежнего места не должна лечь поверх нового.
        arrangeJob?.cancel()
        val same = target == _state.value.location
        if (!same) anchor = null
        _state.update {
            it.copy(
                location = target,
                items = if (same) it.items else null,
                loading = true,
                error = null,
                selected = if (same && keepSelection) it.selected else emptySet(),
                selectionMode = same && keepSelection && it.selectionMode,
                filter = if (same) it.filter else null,
                canBack = backStack.isNotEmpty(),
                canForward = forwardStack.isNotEmpty(),
                canUp = env.parentOf(target) != null,
                truncated = if (same) it.truncated else false,
                // Свободное место — своё у каждого места: в сетевой папке нельзя показывать память телефона.
                space = if (same) it.space else null,
            )
        }
        loadJob = scope.launch {
            try {
                val listing = env.list(target)
                raw = listing.items
                val space = withContext(Dispatchers.IO) { env.space(target) }
                publish { it.copy(loading = false, truncated = listing.truncated, space = space) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PasswordRequiredException) {
                raw = emptyList()
                _state.update { it.copy(items = emptyList(), loading = false, error = PaneError(e.humanMessage(), ErrorKind.PASSWORD)) }
            } catch (e: Throwable) {
                raw = emptyList()
                val kind = env.errorKind(target, e)
                val message = if (e is IOException || e is SecurityException) e.humanMessage() else "Ошибка: ${e.humanMessage()}"
                _state.update { it.copy(items = emptyList(), total = 0, hidden = 0, loading = false, space = null, error = PaneError(message, kind)) }
            }
        }
        // Наблюдатель за папкой — один на место: обновление из-за события его не пересоздаёт.
        if (target.key != watchedKey || watchJob?.isActive != true) {
            watchJob?.cancel()
            watchJob = null
            watchedKey = target.key
            @OptIn(FlowPreview::class)
            env.changes(target)?.let { flow ->
                watchJob = scope.launch { flow.debounce(400).collect { refresh(keepSelection = true) } }
            }
        }
    }

    /**
     * Убрать из списка то, чего больше нет (после удаления или переноса), не повторяя поиск:
     * поиск по содержимому всего хранилища на каждую операцию — слишком дорого.
     */
    fun pruneMissing(exists: (String) -> Boolean) {
        val current = raw
        scope.launch {
            val kept = withContext(Dispatchers.IO) { current.filter { exists(it.path) } }
            if (kept.size != current.size && raw === current) {
                raw = kept
                publish { it }
            }
        }
    }

    /** Пересобрать видимый список (сортировка/скрытые/фильтр) — вне главного потока. */
    fun rearrange() = publish { it }

    private fun publish(extra: (PaneUi) -> PaneUi) {
        arrangeJob?.cancel()
        val source = raw
        val filter = _state.value.filter.orEmpty()
        val p = prefs()
        // Недавние и корзина — в своём порядке (по времени), остальное — как настроено.
        val sort = when (location) {
            Location.Recent, Location.Trash -> null
            else -> p.sort
        }
        arrangeJob = scope.launch {
            val visible = withContext(Dispatchers.Default) {
                if (sort == null) arrange(source, SortSpec(SortKey.NAME), p.showHidden, filter).let { arranged ->
                    val keep = arranged.map { it.path }.toHashSet()
                    source.filter { it.path in keep }
                } else arrange(source, sort, p.showHidden, filter)
            }
            val hidden = if (p.showHidden) 0 else source.count { it.isHidden }
            val paths = visible.map { it.path }.toHashSet()
            val pending = pendingSelect?.takeIf { it in paths }
            if (pending != null) pendingSelect = null
            _state.update {
                val selected = if (pending != null) hashSetOf(pending) else it.selected.filterTo(HashSet()) { s -> s in paths }
                extra(it).copy(
                    items = visible,
                    appear = if (it.items == null) it.appear + 1 else it.appear,
                    total = source.size,
                    hidden = hidden,
                    selected = selected,
                    selectionMode = it.selectionMode && selected.isNotEmpty(),
                )
            }
        }
    }

    // ------------------------------------------------------------------ выделение

    private val visible: List<FileItem> get() = _state.value.items.orEmpty()

    fun select(item: FileItem) {
        anchor = item.path
        _state.update { it.copy(selected = setOf(item.path)) }
    }

    fun toggle(item: FileItem) {
        anchor = item.path
        _state.update {
            val next = if (item.path in it.selected) it.selected - item.path else it.selected + item.path
            it.copy(selected = next, selectionMode = next.isNotEmpty())
        }
    }

    fun startSelection(item: FileItem) {
        anchor = item.path
        _state.update { it.copy(selectionMode = true, selected = it.selected + item.path) }
    }

    fun selectAll() = _state.update { it.copy(selected = visible.map { i -> i.path }.toSet(), selectionMode = visible.isNotEmpty()) }

    fun invert() = _state.update {
        val next = visible.map { i -> i.path }.filterTo(HashSet()) { p -> p !in it.selected }
        it.copy(selected = next, selectionMode = next.isNotEmpty())
    }

    /** Всё между крайними выделенными (или от начала диапазона до последнего выделенного). */
    fun selectRange() = _state.update { s ->
        val indices = visible.withIndex().filter { it.value.path in s.selected }.map { it.index }
        if (indices.isEmpty()) return@update s
        val from = indices.min()
        val to = indices.max()
        s.copy(selected = s.selected + visible.subList(from, to + 1).map { it.path }, selectionMode = true)
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet(), selectionMode = false) }

    fun selectPaths(paths: Collection<String>) = _state.update {
        val set = paths.toSet()
        it.copy(selected = set, selectionMode = set.size > 1)
    }

    /** Открыть место (или обновить текущее) и выделить в нём объект. */
    fun openAndSelect(target: Location, path: String) {
        pendingSelect = path
        if (target == location) refresh() else open(target)
    }

    fun setFilter(text: String?) {
        _state.update { it.copy(filter = text) }
        publish { it }
    }

    fun dispose() {
        loadJob?.cancel()
        watchJob?.cancel()
        arrangeJob?.cancel()
    }
}
