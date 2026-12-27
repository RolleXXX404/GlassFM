package app.glassfm.feature.browser

import app.glassfm.core.archive.PasswordRequiredException
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.SortSpec
import app.glassfm.core.model.ViewPrefs
import app.glassfm.core.model.arrange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    initiallyVisible: Boolean = true,
    private val prefs: () -> ViewPrefs,
) {
    private val _state = MutableStateFlow(PaneUi(id, initial))
    val state: StateFlow<PaneUi> = _state.asStateFlow()
    val location: Location get() = _state.value.location

    private val backStack = ArrayList<Location>()
    private val forwardStack = ArrayList<Location>()
    // Данные для повторной сортировки принадлежат конкретной загрузке. Даже если фильтр
    // прервёт первую сортировку, следующая опубликует и список, и состояние этой загрузки.
    private data class Content(
        val listing: Listing,
        val space: Pair<Long, Long>?,
        val refreshing: Boolean = false,
    ) {
        // Ровно один порядок на снимок папки. При новом листинге или удалении
        // строк copy создаёт чистый снимок без ссылок на старые объекты.
        var order: Order? = null
    }

    private class Order(val sort: SortSpec?, val showHidden: Boolean, val rows: List<FileItem>)

    private var content: Content? = null
    private var pruneJob: Job? = null
    private var loadJob: Job? = null
    private var watchJob: Job? = null
    private var arrangeJob: Job? = null

    /** За каким местом сейчас следит наблюдатель (объявлено до init: load() пишет сюда сразу). */
    private var watchedKey: String? = null

    /** Выделить после загрузки («Показать в папке», только что созданный объект). */
    private var pendingSelect: String? = null

    // У восстановленной фоновой вкладки сразу есть путь, но до первого показа
    // ей не нужны ни список, ни наблюдатель, ни подключение к серверу.
    private var visibleTab = initiallyVisible
    private var stale = !initiallyVisible
    private var pendingArrange = false

    init {
        if (initiallyVisible) load(initial, keepSelection = false)
    }

    fun setVisible(visible: Boolean) {
        visibleTab = visible
        if (!visible) return
        if (stale) refresh() else if (pendingArrange) publish()
    }

    /** Несколько изменений скрытой папки требуют одного чтения при возврате. */
    fun invalidate() {
        if (visibleTab) refresh() else stale = true
    }

    fun open(target: Location) = open(target, select = null)

    private fun open(target: Location, select: String?) {
        val same = target == location
        if (!same) {
            backStack += location
            forwardStack.clear()
        }
        load(target, keepSelection = same, select = select)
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
        load(location, keepSelection, select = pendingSelect)
    }

    private fun load(target: Location, keepSelection: Boolean, select: String? = null) {
        stale = false
        pendingArrange = false
        pendingSelect = select
        loadJob?.cancel()
        pruneJob?.cancel()
        // Сортировка прежнего места не должна лечь поверх нового.
        arrangeJob?.cancel()
        val same = target == _state.value.location
        content = if (same) content?.copy(refreshing = true) else null
        _state.update {
            it.copy(
                location = target,
                items = if (same) it.items else null,
                total = if (same) it.total else 0,
                hidden = if (same) it.hidden else 0,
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
                currentCoroutineContext().ensureActive()
                val space = withContext(Dispatchers.IO) {
                    try {
                        env.space(target)
                    } catch (_: IOException) {
                        null
                    } catch (_: SecurityException) {
                        null
                    }
                }
                currentCoroutineContext().ensureActive()
                content = Content(listing, space)
                publish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Блокирующий поставщик может ответить ошибкой уже после перехода.
                currentCoroutineContext().ensureActive()
                arrangeJob?.cancel()
                content = null
                pendingSelect = null
                val kind = if (e is PasswordRequiredException) ErrorKind.PASSWORD else env.errorKind(target, e)
                val message = if (e is IOException || e is SecurityException) e.humanMessage() else "Ошибка: ${e.humanMessage()}"
                _state.update {
                    it.copy(
                        items = emptyList(), total = 0, hidden = 0, loading = false, truncated = false,
                        space = null, selected = emptySet(), selectionMode = false, error = PaneError(message, kind),
                    )
                }
            }
        }
        // Наблюдатель за папкой — один на место: обновление из-за события его не пересоздаёт.
        if (target.key != watchedKey || watchJob?.isActive != true) {
            watchJob?.cancel()
            watchJob = null
            watchedKey = target.key
            @OptIn(FlowPreview::class)
            env.changes(target)?.let { flow ->
                watchJob = scope.launch { flow.debounce(400).collect { invalidate() } }
            }
        }
    }

    /**
     * Убрать из списка то, чего больше нет (после удаления или переноса), не повторяя поиск:
     * поиск по содержимому всего хранилища на каждую операцию — слишком дорого.
     */
    fun pruneMissing(exists: (String) -> Boolean) {
        val current = content ?: return
        pruneJob?.cancel()
        pruneJob = scope.launch {
            val kept = withContext(Dispatchers.IO) {
                current.listing.items.filter {
                    currentCoroutineContext().ensureActive()
                    exists(it.path)
                }
            }
            if (kept.size != current.listing.items.size && content === current) {
                content = current.copy(listing = current.listing.copy(items = kept))
                publish()
            }
        }
    }

    /** Пересобрать видимый список (сортировка/скрытые/фильтр) — вне главного потока. */
    fun rearrange() {
        if (visibleTab) publish() else pendingArrange = true
    }

    private fun publish() {
        pendingArrange = false
        val current = content ?: return
        arrangeJob?.cancel()
        val source = current.listing.items
        val before = _state.value
        val pending = pendingSelect.takeUnless { current.refreshing }
        val p = prefs()
        val showHidden = (before.location as? Location.Search)?.query?.includeHidden ?: p.showHidden
        val sort = when (before.location) {
            Location.Recent, Location.Trash -> null
            else -> p.sort
        }
        val prepared = current.order?.takeIf { it.sort == sort && it.showHidden == showHidden }
        arrangeJob = scope.launch {
            val (order, visible, retained) = withContext(Dispatchers.Default) {
                val order = prepared ?: Order(sort, showHidden, arrange(source, sort, showHidden))
                currentCoroutineContext().ensureActive()
                // Фильтр только отбирает строки. Их относительный порядок уже известен.
                val visible = arrange(order.rows, sort = null, showHidden = true, filter = before.filter.orEmpty())
                currentCoroutineContext().ensureActive()
                Triple(order, visible, keepVisible(visible, before.selected, pending))
            }
            if (content !== current) return@launch
            current.order = order
            if (!current.refreshing) pendingSelect = null
            _state.update {
                // Выбор мог измениться, пока большая папка сортировалась в фоне.
                val selected = if (it.selected === before.selected) retained else keepVisible(visible, it.selected, null)
                it.copy(
                    items = visible,
                    appear = if (it.items == null) it.appear + 1 else it.appear,
                    total = source.size,
                    hidden = source.size - order.rows.size,
                    loading = current.refreshing,
                    truncated = current.listing.truncated,
                    space = current.space,
                    selected = selected,
                    selectionMode = it.selectionMode && selected.isNotEmpty(),
                )
            }
        }
    }

    /** Не создаём множество путей всей папки ради одного выделения. */
    private fun keepVisible(items: List<FileItem>, selected: Set<String>, pending: String?): Set<String> {
        if (pending != null && items.any { it.path == pending }) return setOf(pending)
        if (selected.isEmpty()) return emptySet()
        val kept = HashSet<String>()
        for (item in items) {
            if (item.path in selected) kept.add(item.path)
            if (kept.size == selected.size) return selected
        }
        return kept
    }

    // ------------------------------------------------------------------ выделение

    private val visible: List<FileItem> get() = _state.value.items.orEmpty()

    fun select(item: FileItem) {
        _state.update { it.copy(selected = setOf(item.path)) }
    }

    fun toggle(item: FileItem) {
        _state.update {
            val next = if (item.path in it.selected) it.selected - item.path else it.selected + item.path
            it.copy(selected = next, selectionMode = next.isNotEmpty())
        }
    }

    fun startSelection(item: FileItem) {
        _state.update { it.copy(selectionMode = true, selected = it.selected + item.path) }
    }

    fun selectAll() = _state.update { state ->
        state.copy(selected = visible.mapTo(LinkedHashSet()) { it.path }, selectionMode = visible.isNotEmpty())
    }

    fun invert() = _state.update { state ->
        val next = HashSet<String>()
        for (item in visible) if (item.path !in state.selected) next.add(item.path)
        state.copy(selected = next, selectionMode = next.isNotEmpty())
    }

    /** Всё между крайними выделенными. */
    fun selectRange() = _state.update { state ->
        val from = visible.indexOfFirst { it.path in state.selected }
        if (from < 0) return@update state
        val to = visible.indexOfLast { it.path in state.selected }
        val range = visible.subList(from, to + 1).mapTo(LinkedHashSet()) { it.path }
        state.copy(selected = range, selectionMode = true)
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet(), selectionMode = false) }

    fun selectPaths(paths: Collection<String>) = _state.update {
        val set = paths.toSet()
        it.copy(selected = set, selectionMode = set.size > 1)
    }

    /** Открыть место (или обновить текущее) и выделить в нём объект. */
    fun openAndSelect(target: Location, path: String) = open(target, select = path)

    fun setFilter(text: String?) {
        if (_state.value.filter == text) return
        _state.update { it.copy(filter = text) }
        publish()
    }

    fun dispose() {
        content = null
        pruneJob?.cancel()
        loadJob?.cancel()
        watchJob?.cancel()
        arrangeJob?.cancel()
    }
}
