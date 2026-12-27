package app.glassfm.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.DeletionPlan
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpKind
import app.glassfm.core.fs.OpSummary
import app.glassfm.core.fs.Operation
import app.glassfm.core.fs.OperationPlan
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.RecoveryAction
import app.glassfm.core.fs.RecoveryNotice
import app.glassfm.core.fs.Transfer
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.DiscoveryEvent
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.FileTypes
import app.glassfm.core.model.FoundServer
import app.glassfm.core.model.Location
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.SavedTabs
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.ViewKind
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.folderPath
import app.glassfm.core.model.objectsLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** С чем открыт обозреватель: место из ярлыка/интента, выбор файла для другого приложения, входящие файлы. */
data class WorkspaceStart(
    val location: Location? = null,
    val pick: PickRequest? = null,
    val incoming: IncomingShare? = null,
    val limitedHome: String? = null,
) {
    /** Ограниченный сеанс, выбор файла и приём файлов не трогают сохранённые вкладки. */
    val persistTabs: Boolean get() = pick == null && incoming == null && limitedHome == null

    fun limited(home: String, media: Boolean): WorkspaceStart {
        val initial = when {
            location is Location.Folder && Paths.isRemote(location.path) -> location
            media && incoming == null -> Location.Recent
            else -> Location.Folder(home)
        }
        return copy(location = initial, limitedHome = home)
    }
}

/**
 * Рабочая область: вкладки, в каждой — одна или две панели (разделённое окно Dolphin),
 * буфер обмена, операции, отмена, диалоги. Экран получает одно состояние [state]
 * и шлёт действия в [onAction]; всё Android-специфичное уходит событиями [events].
 */
class WorkspaceViewModel(private val env: BrowserEnv, start: WorkspaceStart = WorkspaceStart()) : ViewModel() {
    private val limitedHome = start.limitedHome
    private val ids = AtomicLong(1)
    private val controllers = HashMap<Long, PaneController>()
    private val collectors = HashMap<Long, Job>()
    private val paneStates = MutableStateFlow<Map<Long, PaneUi>>(emptyMap())
    private val tabs = MutableStateFlow<List<TabUi>>(emptyList())
    private val activeTab = MutableStateFlow(0L)
    private val clipboard = MutableStateFlow<Clipboard?>(null)
    private val dialog = MutableStateFlow<WsDialog?>(null)
    private val search = MutableStateFlow<SearchUi?>(null)
    private val pathEdit = MutableStateFlow<String?>(null)
    private val undoStack = MutableStateFlow<List<UndoAction>>(emptyList())
    private val pick = MutableStateFlow(start.pick)
    private val incoming = MutableStateFlow(start.incoming)

    private val _events = Channel<WsEvent>(Channel.BUFFERED)
    val events: Flow<WsEvent> = _events.receiveAsFlow()

    private var searchJob: Job? = null
    private var propertiesJob: Job? = null
    private var checksumJob: Job? = null
    private var duplicateJob: Job? = null
    private var deletionJob: Job? = null
    private var favoriteJob: Job? = null
    private var recoveryFilesJob: Job? = null
    private var pendingDeletion: PendingDeletion? = null

    private class PendingDeletion(
        val owner: PaneController,
        val location: Location,
        val question: WsDialog.ConfirmDelete,
        val plan: DeletionPlan,
    )

    private val operations = env.queue.snapshots.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val roots: StateFlow<Map<String, String>> = env.places
        .combine(env.settings) { places, _ -> rootsOf(places) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, rootsOf(env.places.value))

    // Объявлено до init: панели создаются уже там.
    private val paneEnv = object : PaneEnv {
        override suspend fun list(location: Location): Listing = withContext(Dispatchers.IO) {
            when (location) {
                is Location.Folder -> Listing(
                    env.resolver.vfsFor(location.path).listForDisplay(location.path, env.settings.value.folderCounts),
                )
                is Location.Search -> {
                    capped(env.analyzer.search(location.root, location.query, SEARCH_LIMIT + 1), SEARCH_LIMIT)
                }
                Location.Recent -> capped(env.media.recent(RECENT_LIMIT + 1), RECENT_LIMIT)
                is Location.Category -> capped(env.media.category(location.category, COLLECTION_LIMIT + 1), COLLECTION_LIMIT)
                is Location.Review -> capped(env.media.review(location.kind, COLLECTION_LIMIT + 1), COLLECTION_LIMIT)
                Location.Trash -> Listing(env.trash.list())
                is Location.Archive -> Listing(env.archives.list(location.archivePath, location.inner))
            }
        }

        override fun parentOf(location: Location): Location? = when (location) {
            is Location.Folder -> if (location.path in roots.value || location.path.trimEnd('/') in roots.value) null else Paths.parent(location.path)?.let { Location.Folder(it) }
            is Location.Archive ->
                if (location.inner.isEmpty()) Paths.parent(location.archivePath)?.let { Location.Folder(it) }
                else Location.Archive(location.archivePath, location.inner.substringBeforeLast('/', ""))
            else -> null
        }

        override fun changes(location: Location): Flow<Unit>? =
            (location as? Location.Folder)?.path?.takeUnless { Paths.isRemote(it) }?.let { env.watcher.changes(it) }

        override fun space(location: Location): Pair<Long, Long>? = location.folderPath?.takeUnless { Paths.isRemote(it) }?.let { env.space(it) }

        override fun errorKind(location: Location, error: Throwable): ErrorKind =
            if (location is Location.Folder && env.needsShizuku(location.path)) ErrorKind.NEEDS_SHIZUKU else ErrorKind.GENERIC
    }

    private data class Layout(val tabs: List<TabUi>, val active: Long, val panes: Map<Long, PaneUi>)
    private data class Extras(val clipboard: Clipboard?, val dialog: WsDialog?, val search: SearchUi?, val pathEdit: String?, val undo: List<UndoAction>)
    private data class Modes(val pick: PickRequest?, val incoming: IncomingShare?, val interrupted: List<RecoveryNotice>)

    private fun visibleRecords(pick: PickRequest?, incoming: IncomingShare?, records: List<RecoveryNotice>): List<RecoveryNotice> =
        when {
            pick != null || incoming != null -> emptyList()
            limitedHome == null -> records
            else -> records.filter { it.visibleIn(limitedHome) }
        }

    val state: StateFlow<WorkspaceUi>

    init {
        val saved = if (start.location == null && start.persistTabs && env.settings.value.restoreTabs) env.savedTabs() else null
        if (saved != null && saved.paths.isNotEmpty()) {
            val active = saved.active.takeIf { it in saved.paths.indices } ?: 0
            val restored = saved.paths.mapIndexed { i, path -> newTab(Location.Folder(path), visible = i == active) }
            tabs.value = restored
            activeTab.value = restored[active].id
        } else {
            val tab = newTab(start.location ?: Location.Folder(env.homePath))
            tabs.value = listOf(tab)
            activeTab.value = tab.id
        }

        val layout = combine(tabs, activeTab, paneStates) { t, a, p -> Layout(t, a, p) }
        val extras = combine(clipboard, dialog, search, pathEdit, undoStack) { c, d, s, e, u -> Extras(c, d, s, e, u) }
        val modes = combine(pick, incoming, env.queue.interrupted) { p, i, records -> Modes(p, i, visibleRecords(p, i, records)) }
        state = combine(layout, extras, env.settings, env.places, operations) { l, x, settings, places, ops ->
            WorkspaceUi(
                tabs = l.tabs,
                activeTabId = l.active,
                panes = l.panes,
                clipboard = x.clipboard,
                settings = settings,
                places = places,
                limitedHome = limitedHome,
                operations = ops,
                dialog = x.dialog,
                search = x.search,
                pathEdit = x.pathEdit,
                undoLabel = x.undo.lastOrNull()?.label,
            )
        }.combine(roots) { ui, r -> ui.copy(roots = r) }
            .combine(modes) { ui, m -> ui.copy(pick = m.pick, incoming = m.incoming, interrupted = m.interrupted) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, initialUi())

        // Смена сетки и миниатюр не меняет порядок строк. Счётчики папок, напротив,
        // приходят из файловой системы и при переключении требуют нового листинга.
        var last = env.settings.value
        viewModelScope.launch {
            env.settings.collect { s ->
                val counts = s.folderCounts != last.folderCounts
                val order = s.view.sort != last.view.sort || s.view.showHidden != last.view.showHidden
                last = s
                if (counts || order) for (controller in controllers.values) {
                    val folder = controller.location as? Location.Folder
                    if (counts && folder != null && !Paths.isRemote(folder.path)) controller.invalidate()
                    else if (order) controller.rearrange()
                }
            }
        }
        // Вкладки запоминаются (Dolphin: «Открывать папки с прошлого раза»).
        @OptIn(FlowPreview::class)
        if (start.persistTabs) viewModelScope.launch {
            combine(tabs, activeTab, paneStates) { t, a, p -> Triple(t, a, p) }.debounce(800).collect { (t, a, p) ->
                val paths = t.map { tab -> (p[tab.activePane]?.location as? Location.Folder)?.path ?: env.homePath }
                env.saveTabs(SavedTabs(paths, t.indexOfFirst { it.id == a }.coerceAtLeast(0)))
            }
        }
        // Корзина сама забывает старое (как в Files by Google: 30 дней по умолчанию).
        if (limitedHome == null) viewModelScope.launch(Dispatchers.IO) {
            val control = app.glassfm.core.fs.SilentControl()
            try {
                env.ops.purgeExpired(control) { env.settings.value.trashRetentionDays }
                if (control.last.doneItems > 0) env.refreshPlaces()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Повтор возможен только после нового чтения корзины при следующем запуске.
            }
        }
    }

    private fun initialUi(): WorkspaceUi = WorkspaceUi(
        tabs = tabs.value,
        activeTabId = activeTab.value,
        panes = paneStates.value,
        settings = env.settings.value,
        places = env.places.value,
        limitedHome = limitedHome,
        roots = roots.value,
        pick = pick.value,
        incoming = incoming.value,
        interrupted = visibleRecords(pick.value, incoming.value, env.queue.interrupted.value),
    )

    private fun rootsOf(places: PlacesUi): Map<String, String> = buildMap {
        places.volumes.forEach { put(it.path, it.label.ifEmpty { Paths.name(it.path) }) }
        if (env.homePath !in this) put(env.homePath, "Память устройства")
        limitedHome?.let { put(it, "Папка Glass FM") }
        places.servers.forEach {
            put(it.rootUrl, it.title)
            put(it.rootUrl.trimEnd('/'), it.title)
        }
    }

    // ------------------------------------------------------------------ панели и вкладки

    private fun newPane(location: Location, visible: Boolean = true): Long {
        val id = ids.getAndIncrement()
        val controller = PaneController(id, location, viewModelScope, paneEnv, visible) { env.settings.value.view }
        controllers[id] = controller
        collectors[id] = viewModelScope.launch { controller.state.collect { s -> paneStates.update { it + (id to s) } } }
        paneStates.update { it + (id to controller.state.value) }
        return id
    }

    private fun disposePane(id: Long) {
        controllers.remove(id)?.dispose()
        collectors.remove(id)?.cancel()
        paneStates.update { it - id }
    }

    private fun newTab(location: Location, visible: Boolean = true): TabUi {
        val pane = newPane(location, visible)
        return TabUi(ids.getAndIncrement(), listOf(pane), pane)
    }

    private val tab: TabUi get() = tabs.value.first { it.id == activeTab.value }
    private val pane: PaneController get() = controllers.getValue(tab.activePane)
    private val otherPane: PaneController? get() = tab.panes.firstOrNull { it != tab.activePane }?.let { controllers[it] }
    private val paneUi: PaneUi get() = pane.state.value

    private fun selection(paths: List<String>?): List<String> = paths ?: paneUi.selectedItems.map { it.path }

    private fun currentFolder(): String? = (pane.location as? Location.Folder)?.path

    private fun snack(text: String, undo: Boolean = false, details: Boolean = false) {
        _events.trySend(WsEvent.Snack(text, undo, details))
    }

    private fun emit(e: WsEvent) {
        _events.trySend(e)
    }

    // ------------------------------------------------------------------ действия

    /** Системная кнопка «назад»: true — обработана внутри. */
    fun handleBack(): Boolean {
        val ui = paneUi
        when {
            dialog.value != null -> dismissDialog()
            pathEdit.value != null -> pathEdit.value = null
            ui.selected.isNotEmpty() -> pane.clearSelection()
            search.value?.showFilters == true -> search.update { it?.copy(showFilters = false) }
            search.value != null -> closeSearch()
            ui.filter != null -> pane.setFilter(null)
            pane.back() -> Unit
            pane.up() -> Unit
            tabs.value.size > 1 -> closeTab(tab.id)
            else -> return false
        }
        return true
    }

    fun onAction(a: WsAction) {
        when (a) {
            is WsAction.Open -> if (a.newTab) addTab(a.location) else { closeSearchUi(); pane.open(a.location) }
            is WsAction.OpenItem -> controllers[a.paneId]?.let { openItem(it, a.item) }
            WsAction.Back -> if (!pane.back()) pane.up()
            WsAction.Forward -> pane.forward()
            WsAction.Up -> pane.up()
            WsAction.Refresh -> { pane.refresh(); env.refreshPlaces() }
            is WsAction.FocusPane -> focusPane(a.paneId)
            is WsAction.EditPath -> pathEdit.value = a.text
            WsAction.SubmitPath -> submitPath()

            is WsAction.Tap -> tap(a.paneId, a.item)
            is WsAction.DoubleTap -> doubleTap(a.paneId, a.item)
            is WsAction.LongPress -> { focusPane(a.paneId); controllers[a.paneId]?.startSelection(a.item) }
            is WsAction.SecondaryClick -> {
                focusPane(a.paneId)
                val c = controllers[a.paneId] ?: return
                if (a.item.path !in c.state.value.selected) c.select(a.item)
                dialog.value = WsDialog.ItemMenu(c.state.value.selectedItems.ifEmpty { listOf(a.item) })
            }
            WsAction.SelectAll -> pane.selectAll()
            WsAction.InvertSelection -> pane.invert()
            WsAction.SelectRange -> pane.selectRange()
            WsAction.ClearSelection -> pane.clearSelection()

            is WsAction.NewTab -> addTab(a.location ?: pane.location)
            is WsAction.CloseTab -> closeTab(a.tabId)
            is WsAction.SelectTab -> selectTab(a.tabId)
            WsAction.ToggleSplit -> toggleSplit()
            WsAction.SwapPanes -> tabs.update { list -> list.map { if (it.id == tab.id) it.copy(panes = it.panes.reversed()) else it } }

            is WsAction.SetViewMode -> env.updateSettings { it.copy(view = it.view.copy(mode = a.mode)) }
            is WsAction.SetSort -> env.updateSettings { it.copy(view = it.view.copy(sort = a.sort)) }
            WsAction.ToggleHidden -> env.updateSettings { it.copy(view = it.view.copy(showHidden = !it.view.showHidden)) }
            WsAction.ToggleThumbnails -> env.updateSettings { it.copy(view = it.view.copy(thumbnails = !it.view.thumbnails)) }
            is WsAction.SetTheme -> env.updateSettings { it.copy(theme = a.mode) }
            is WsAction.SetFilter -> {
                val target = a.paneId ?: tab.activePane
                if (target in tab.panes) {
                    focusPane(target)
                    controllers[target]?.setFilter(a.text)
                }
            }

            WsAction.OpenSearch -> openSearch()
            WsAction.CloseSearch -> closeSearch()
            is WsAction.UpdateSearch -> updateSearch(a.query, a.scope)
            WsAction.ToggleSearchFilters -> search.update { it?.copy(showFilters = !it.showFilters) }

            is WsAction.Copy -> toClipboard(selection(a.paths), cut = false)
            is WsAction.Cut -> toClipboard(selection(a.paths), cut = true)
            WsAction.Paste -> paste()
            WsAction.ClearClipboard -> clipboard.value = null
            is WsAction.ToOtherPane -> toOtherPane(a.move)
            is WsAction.Trash -> trash(selection(a.paths))
            is WsAction.Delete -> delete(selection(a.paths))
            is WsAction.ConfirmDeletion -> confirmDeletion(a.question)
            is WsAction.Restore -> restore(selection(a.paths))
            WsAction.EmptyTrash -> if (pane.location == Location.Trash) askDeletion(emptyTrash = true)
            is WsAction.Rename -> rename(a.path, a.newName)
            is WsAction.RenameMany -> renameMany(a.pairs)
            is WsAction.Create -> create(a.folder, a.name)
            is WsAction.Duplicate -> duplicate(selection(a.paths))
            is WsAction.Compress -> compress(a)
            is WsAction.Extract -> extract(a)
            is WsAction.ArchivePassword -> {
                val request = dialog.value as? WsDialog.ArchivePassword ?: return
                if (request.archive != a.archive || request.openAfter != a.openAfter) return
                closeDialog()
                if (a.password != null) {
                    env.archives.rememberPassword(a.archive, a.password)
                    when {
                        request.shareAfter != null -> share(request.shareAfter)
                        a.openAfter != null -> openArchiveEntry(a.archive, a.openAfter)
                        else -> pane.refresh()
                    }
                }
            }
            WsAction.Undo -> undo()

            is WsAction.AnswerPrompt -> env.queue.answer(a.opId, a.promptId, a.answer)
            is WsAction.CancelOp -> env.queue.cancel(a.opId)
            is WsAction.PauseOp -> env.queue.pause(a.opId)
            is WsAction.ResumeOp -> env.queue.resume(a.opId)
            is WsAction.DismissOp -> env.queue.dismiss(a.opId)
            is WsAction.RecoverOperation -> recoverOperation(a.id)
            is WsAction.ShowRecoveryFiles -> showRecoveryFiles(a.id)
            is WsAction.OpenRecoveryFolder -> openRecoveryFolder(a.id)
            is WsAction.ForgetRecovery -> forgetRecovery(a.id)

            is WsAction.ShowDialog -> dialog.value = a.dialog
            WsAction.DismissDialog -> dismissDialog()
            is WsAction.FindDuplicates -> findDuplicates(a.root)
            is WsAction.SelectCopies -> selectCopies(a)
            is WsAction.TrashCopies -> trashCopies(a)
            is WsAction.ShowProperties -> showProperties(selection(a.paths).ifEmpty { listOfNotNull(currentFolder()) })
            WsAction.ComputeChecksums -> computeChecksums()
            is WsAction.AskRename -> askRename(selection(a.paths))
            is WsAction.AskCompress -> askCompress(selection(a.paths))
            is WsAction.AskExtract -> askExtract(a.archive ?: selection(null).singleOrNull())
            is WsAction.AskNew -> askNew(a.folder)

            is WsAction.Share -> share(selection(a.paths))
            is WsAction.OpenWith -> {
                closeDialog()
                emit(WsEvent.OpenFile(a.path, a.mime, chooser = true, readOnly = pane.location == Location.Trash))
            }
            is WsAction.CopyPath -> {
                val paths = selection(a.paths).ifEmpty { listOfNotNull(pane.location.folderPath) }
                if (paths.isNotEmpty()) {
                    emit(WsEvent.CopyText(paths.joinToString("\n")))
                    snack(if (paths.size == 1) "Путь скопирован" else "Пути скопированы: ${paths.size}")
                }
            }
            is WsAction.ShowInFolder -> showInFolder(a.path)
            is WsAction.PinShortcut -> emit(WsEvent.PinShortcut(a.path, Paths.name(a.path)))
            is WsAction.ToggleBookmark -> toggleBookmark(a.path)
            is WsAction.MarkFiles -> markFiles(a)
            is WsAction.OpenFavorite -> openFavorite(a.path)
            is WsAction.RemoveBookmark -> env.updateSettings { s -> s.copy(bookmarks = s.bookmarks.filterNot { it.path == a.path }) }
            is WsAction.Analyze -> (a.path ?: pane.location.folderPath)?.let {
                if (Paths.isRemote(it)) snack("Анализ места — только для памяти устройства и карт") else emit(WsEvent.OpenAnalytics(it))
            }
            is WsAction.Edit -> emit(WsEvent.OpenEditor(a.path))
            WsAction.OpenSettings -> emit(WsEvent.OpenSettings)
            WsAction.RequestShizuku -> emit(WsEvent.RequestShizuku)
            WsAction.RequestStorageAccess -> emit(WsEvent.RequestStorageAccess)
            is WsAction.Pick -> {
                val paths = (a.paths ?: selection(null)).filter { p ->
                    paneUi.items.orEmpty().any { it.path == p && !it.isDirectory }
                }
                if (paths.isNotEmpty()) emit(WsEvent.Picked(paths))
            }
            WsAction.CancelPick -> { pick.value = null; emit(WsEvent.PickCancelled) }
            WsAction.SaveIncoming -> {
                if (incoming.value == null) return
                val dest = currentFolder()
                if (dest == null) snack("Откройте папку, куда сохранить") else {
                    incoming.value = null
                    emit(WsEvent.SaveIncoming(dest))
                }
            }
            WsAction.CancelIncoming -> if (incoming.value != null) {
                incoming.value = null
                emit(WsEvent.IncomingCancelled)
            }

            WsAction.AddServer -> dialog.value = WsDialog.ServerEdit(null)
            is WsAction.EditServer -> env.places.value.servers.firstOrNull { it.id == a.id }?.let { dialog.value = WsDialog.ServerEdit(it) }
            is WsAction.SaveServer -> {
                closeDialog()
                env.saveServer(a.server)
                if (a.connect) openServer(a.server, newTab = false)
            }
            is WsAction.OpenServer -> openServer(a.server, a.newTab)
            is WsAction.DeleteServer -> {
                closeDialog()
                env.deleteServer(a.id)
                snack("Сервер удалён")
            }
            WsAction.DiscoverServers -> startDiscovery()
            is WsAction.ConnectFound -> {
                discoverJob?.cancel()
                dialog.value = WsDialog.ServerEdit(null, draft = a.service.draft(a.server))
            }
            is WsAction.LoadShares -> loadShares(a.draft)
            is WsAction.QuickLook -> {
                closeDialog()
                quickLook(selection(a.paths))
            }
        }
    }

    // ------------------------------------------------------------------ поиск в сети

    private var discoverJob: Job? = null
    private var sharesJob: Job? = null

    private fun updateDiscover(change: (DiscoverUi) -> DiscoverUi) =
        dialog.update { d -> if (d is WsDialog.Discover) d.copy(ui = change(d.ui)) else d }

    private fun startDiscovery() {
        discoverJob?.cancel()
        if (!env.localNetworkAllowed.value) {
            // Android 17+: без разрешения поиск не увидит ни одного устройства — сначала спросить.
            dialog.value = WsDialog.Discover(DiscoverUi(scanning = false, needsPermission = true))
            emit(WsEvent.RequestLocalNetwork)
            discoverJob = viewModelScope.launch {
                env.localNetworkAllowed.first { it }
                if ((dialog.value as? WsDialog.Discover)?.ui?.needsPermission == true) startDiscovery()
            }
            return
        }
        val discovery = env.discover()
        if (discovery == null) {
            dialog.value = WsDialog.Discover(DiscoverUi(scanning = false, error = "Телефон не в локальной сети — подключитесь к Wi-Fi, где ваш компьютер или NAS"))
            return
        }
        dialog.value = WsDialog.Discover(DiscoverUi(network = discovery.network))
        discoverJob = viewModelScope.launch {
            val found = LinkedHashMap<String, FoundServer>()
            try {
                discovery.events.collect { e ->
                    when (e) {
                        is DiscoveryEvent.Found -> {
                            found[e.server.address] = e.server
                            val list = found.values.toList()
                            updateDiscover { it.copy(found = list) }
                        }
                        is DiscoveryEvent.Progress -> updateDiscover { it.copy(progress = e.fraction) }
                    }
                }
                updateDiscover { it.copy(scanning = false, progress = 1f) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateDiscover { it.copy(scanning = false, error = e.message ?: "Поиск не удался") }
            }
        }
    }

    private fun loadShares(draft: RemoteServer) {
        val editor = dialog.value as? WsDialog.ServerEdit ?: return
        sharesJob?.cancel()
        if (isLanHost(draft.host) && !env.localNetworkAllowed.value) emit(WsEvent.RequestLocalNetwork)
        dialog.value = editor.copy(shares = SharesUi.Loading)
        // StateFlow сохраняет старый экземпляр при равных значениях. Запоминаем именно опубликованный.
        val waiting = dialog.value as? WsDialog.ServerEdit ?: return
        sharesJob = viewModelScope.launch {
            val shares = try {
                SharesUi.Loaded(withContext(Dispatchers.IO) { env.smbShares(draft) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SharesUi.Failed(e.message ?: "Список общих папок не получен")
            }
            ensureActive()
            dialog.update { d -> if (d === waiting) waiting.copy(shares = shares) else d }
        }
    }

    /**
     * Адрес в локальной сети: частный IPv4, имя без точки или .local/.lan/.home. Для них на
     * Android 17+ нужно разрешение; для серверов в интернете (Яндекс.Диск) — нет.
     */
    private fun isLanHost(host: String): Boolean {
        val h = host.lowercase().trim()
        val ip = h.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 && h.count { c -> c == '.' } == 3 }
        if (ip != null) {
            return ip[0] == 10 || (ip[0] == 172 && ip[1] in 16..31) || (ip[0] == 192 && ip[1] == 168) || (ip[0] == 169 && ip[1] == 254)
        }
        return '.' !in h || LAN_SUFFIXES.any { h.endsWith(it) }
    }

    private fun focusPane(id: Long) {
        if (id !in tab.panes || id == tab.activePane) return
        tabs.update { list -> list.map { if (it.id == tab.id) it.copy(activePane = id) else it } }
        if (search.value != null && search.value?.paneId != id) closeSearchUi()
    }

    private fun addTab(location: Location) {
        val t = newTab(location)
        tabs.update { it + t }
        selectTab(t.id)
    }

    private fun closeTab(id: Long) {
        val list = tabs.value
        if (list.size <= 1) return
        val index = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        val rest = list.filterIndexed { i, _ -> i != index }
        // Порядок важен: сначала активная вкладка и список, потом панели — экран не должен
        // увидеть вкладку, которой уже нет, или панель, которую уже убрали.
        if (activeTab.value == id) selectTab(rest[(index - 1).coerceAtLeast(0)].id)
        tabs.value = rest
        list[index].panes.forEach(::disposePane)
    }

    private fun selectTab(id: Long) {
        if (id == activeTab.value) return
        val next = tabs.value.firstOrNull { it.id == id } ?: return
        closeSearchUi()
        pathEdit.value = null
        tab.panes.forEach { controllers[it]?.setVisible(false) }
        activeTab.value = id
        next.panes.forEach { controllers[it]?.setVisible(true) }
    }

    private fun toggleSplit() {
        val t = tab
        if (t.panes.size > 1) {
            val keep = t.activePane
            tabs.update { list -> list.map { if (it.id == t.id) it.copy(panes = listOf(keep), activePane = keep) else it } }
            t.panes.filter { it != keep }.forEach(::disposePane)
        } else {
            val second = newPane(pane.location)
            tabs.update { list -> list.map { if (it.id == t.id) it.copy(panes = it.panes + second) else it } }
        }
    }

    private fun tap(paneId: Long, item: FileItem) {
        focusPane(paneId)
        val c = controllers[paneId] ?: return
        val s = c.state.value
        val picking = pick.value
        when {
            s.selectionMode -> c.toggle(item)
            // Как в системном диалоге выбора: папка открывается, файл выбирается одним касанием.
            picking != null && item.isDirectory -> openItem(c, item)
            picking != null && !picking.multiple -> emit(WsEvent.Picked(listOf(item.path)))
            env.settings.value.singleTapOpen -> openItem(c, item)
            else -> c.select(item)
        }
    }

    private fun doubleTap(paneId: Long, item: FileItem) {
        focusPane(paneId)
        val c = controllers[paneId] ?: return
        if (c.state.value.selectionMode) c.toggle(item) else openItem(c, item)
    }

    private fun openItem(c: PaneController, item: FileItem) {
        when (val loc = c.location) {
            is Location.Archive -> {
                val inner = ArchivePaths.split(item.path)?.second ?: return
                if (item.isDirectory) c.open(Location.Archive(loc.archivePath, inner)) else openArchiveEntry(loc.archivePath, inner)
            }
            else -> if (item.isDirectory) {
                closeSearchUi()
                c.open(Location.Folder(item.path))
            } else {
                openFile(c, item)
            }
        }
    }

    private fun openFile(c: PaneController, item: FileItem) {
        val p = pick.value
        when {
            p != null -> emit(WsEvent.Picked(listOf(item.path)))
            item.trash != null -> emit(WsEvent.OpenFile(item.path, readOnly = true))
            item.extension == "apk" -> emit(WsEvent.InstallApk(item.path))
            ArchiveFormat.detect(item.name) != null && item.category != app.glassfm.core.model.FileCategory.APPS -> {
                closeSearchUi()
                c.open(Location.Archive(item.path, ""))
            }
            env.settings.value.builtInEditor && FileTypes.isText(item.name) -> emit(WsEvent.OpenEditor(item.path))
            env.settings.value.builtInViewer && FileTypes.viewKind(item.name) != null -> openViewer(c.state.value.items.orEmpty(), item.path)
            else -> emit(WsEvent.OpenFile(item.path))
        }
    }

    /**
     * Просмотр с соседями по папке, в её порядке: фото и видео листаются вместе, музыка — своим
     * списком (подряд, как плейлист), PDF — один.
     */
    private fun openViewer(siblings: List<FileItem>, start: String) {
        val kind = FileTypes.viewKind(Paths.name(start)) ?: return
        val group = when (kind) {
            ViewKind.IMAGE, ViewKind.VIDEO -> setOf(ViewKind.IMAGE, ViewKind.VIDEO)
            ViewKind.AUDIO -> setOf(ViewKind.AUDIO)
            ViewKind.PDF -> emptySet()
        }
        val list = siblings.filter { !it.isDirectory && it.trash == null && FileTypes.viewKind(it.name) in group }.map { it.path }
            .ifEmpty { listOf(start) }
            .let { if (start in it) it else listOf(start) }
        emit(WsEvent.OpenViewer(list, list.indexOf(start)))
    }

    /** Пробел или «Просмотр»: один файл — с соседями по папке; несколько — именно они. */
    private fun quickLook(paths: List<String>) {
        val items = paneUi.items.orEmpty()
        val requested = paths.toHashSet()
        val chosen = items.filter { it.path in requested && !it.isDirectory && FileTypes.viewKind(it.name) != null }
        when {
            chosen.isEmpty() -> snack("Это встроенный просмотр не покажет — откройте файл в другом приложении")
            chosen.size == 1 -> openViewer(items, chosen.single().path)
            else -> emit(WsEvent.OpenViewer(chosen.map { it.path }, 0))
        }
    }

    private fun openArchiveEntry(archive: String, inner: String) {
        viewModelScope.launch {
            try {
                val file = env.archives.extractForOpen(archive, inner)
                // Записи архива листаются в просмотре так же, как файлы папки (пароль, если нужен, уже введён).
                val entry = ArchivePaths.of(archive, inner)
                if (env.settings.value.builtInViewer && FileTypes.viewKind(Paths.name(inner)) != null) {
                    openViewer(paneUi.items.orEmpty(), entry)
                } else {
                    emit(WsEvent.OpenFile(file.path, readOnly = true))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: app.glassfm.core.archive.PasswordRequiredException) {
                // Заголовки открыты, данные зашифрованы: список виден, а файл — только с паролем.
                dialog.value = WsDialog.ArchivePassword(archive, e.wrong, openAfter = inner)
            } catch (e: Exception) {
                snack(e.humanMessage())
            }
        }
    }

    private fun showInFolder(path: String) {
        val parent = Paths.parent(path) ?: return
        if (dialog.value is WsDialog.Duplicates) closeDialog()
        closeSearchUi()
        pane.openAndSelect(Location.Folder(parent), path)
    }

    private fun submitPath() {
        val text = pathEdit.value?.trim().orEmpty()
        pathEdit.value = null
        if (text.isEmpty()) return
        val path = Paths.normalize(text, env.homePath, base = pane.location.folderPath ?: env.homePath)
        viewModelScope.launch {
            val item = withContext(Dispatchers.IO) { runCatching { env.resolver.vfsFor(path).stat(path) }.getOrNull() }
            when {
                item == null -> snack("Путь не найден: $path")
                item.isDirectory -> pane.open(Location.Folder(path))
                else -> showInFolder(path)
            }
        }
    }

    // ------------------------------------------------------------------ поиск

    private fun openSearch() {
        val origin = pane.location.folderPath ?: (pane.location as? Location.Search)?.root ?: env.homePath
        search.value = SearchUi(paneId = pane.id, query = (pane.location as? Location.Search)?.query ?: SearchQuery(""), origin = origin)
    }

    private fun updateSearch(query: SearchQuery, scope: SearchScope) {
        val s = search.value ?: return
        search.value = s.copy(query = query, scope = scope)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(350)
            val c = controllers[s.paneId] ?: return@launch
            if (!query.isRunnable) {
                if (c.location is Location.Search) c.back()
                return@launch
            }
            val root = if (scope == SearchScope.VOLUME) volumeRootOf(s.origin) else s.origin
            val target = Location.Search(root, query)
            if (c.location is Location.Search) c.replace(target) else c.open(target)
        }
    }

    private fun volumeRootOf(path: String): String = roots.value.keys.filter { Paths.isSameOrInside(path, it) }.maxByOrNull { it.length } ?: path

    private fun closeSearch() {
        val s = search.value ?: return
        closeSearchUi()
        val c = controllers[s.paneId] ?: return
        if (c.location is Location.Search) c.back()
    }

    private fun closeSearchUi() {
        searchJob?.cancel()
        search.value = null
    }

    // ------------------------------------------------------------------ операции

    private fun launchOp(
        kind: OpKind,
        title: String,
        undo: ((OpSummary) -> UndoAction?)? = null,
        message: ((OpSummary) -> String?)? = null,
        plan: OperationPlan = OperationPlan.review(),
        block: suspend (OpControl) -> OpSummary,
    ) {
        observeOperation(env.queue.start(kind, title, plan, block), undo, message)
    }

    private fun observeOperation(op: Operation, undo: ((OpSummary) -> UndoAction?)?, message: ((OpSummary) -> String?)?) {
        emit(WsEvent.OperationStarted)
        viewModelScope.launch {
            val summary = op.result.await()
            refreshAfterOp()
            if (summary == null) return@launch
            if (op.kind == OpKind.MOVE || op.kind == OpKind.RENAME) updateFavoritePaths(summary.transfers)
            val u = undo?.invoke(summary)
            if (u != null) pushUndo(u)
            val text = message?.invoke(summary)
            val errors = summary.errors.size
            when {
                errors > 0 -> snack(listOfNotNull(text, "ошибок: $errors").joinToString(", "), undo = u != null, details = true)
                text != null -> snack(text, undo = u != null)
            }
        }
    }

    private fun recoveryRecord(id: String): RecoveryNotice? {
        if (dialog.value != WsDialog.Operations || pick.value != null || incoming.value != null) return null
        return env.queue.interrupted.value.firstOrNull { it.id == id && !it.busy && it.visibleIn(limitedHome) }
    }

    private fun recoverOperation(id: String) {
        val record = recoveryRecord(id) ?: return
        val operation = env.queue.recover(id, env.ops) ?: return
        observeOperation(operation, undo = null) { result ->
            when {
                result.errors.isNotEmpty() -> "Проверьте результат"
                record.action == RecoveryAction.COPY_MISSING ->
                    "Добавлено ${result.recovered} · пропущено ${result.skipped}"
                result.transfers.isEmpty() -> "Имена уже на месте"
                record.action == RecoveryAction.RESTORE_BACKUP ->
                    "Возвращено «${Paths.name(result.transfers.first().to)}»"
                else -> "Прежние имена возвращены"
            }
        }
    }

    private fun openRecoveryFolder(id: String) {
        val folder = recoveryRecord(id)?.folder ?: return
        closeDialog()
        closeSearchUi()
        pane.open(Location.Folder(folder))
    }

    private fun showRecoveryFiles(id: String) {
        if (recoveryRecord(id)?.hasFileList != true) return
        val loading = WsDialog.RecoveryFiles(id)
        dialog.value = loading
        recoveryFilesJob?.cancel()
        recoveryFilesJob = viewModelScope.launch {
            val result = try {
                loading.copy(files = env.queue.recoveryFiles(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading.copy(error = e.humanMessage())
            }
            if (dialog.value === loading) dialog.value = result
        }
    }

    private fun forgetRecovery(id: String) {
        recoveryRecord(id) ?: return
        viewModelScope.launch {
            try {
                env.queue.forget(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Не удалось убрать запись · ${e.humanMessage()}")
            }
        }
    }

    private fun refreshAfterOp() {
        controllers.values.forEach { c ->
            when {
                // Поиск не перезапускаем (по содержимому всего хранилища это долго) — только убираем исчезнувшее.
                c.location is Location.Search -> c.pruneMissing { p -> Paths.isRemote(p) || runCatching { env.resolver.vfsFor(p).stat(p) != null }.getOrDefault(true) }
                else -> c.invalidate()
            }
        }
        env.refreshPlaces()
    }

    private fun pushUndo(u: UndoAction) {
        undoStack.update { (it + u).takeLast(30) }
    }

    private fun openServer(server: RemoteServer, newTab: Boolean) {
        if (isLanHost(server.host) && !env.localNetworkAllowed.value) emit(WsEvent.RequestLocalNetwork)
        viewModelScope.launch {
            // Корень сервера редко то, что нужно (на Android-сервере, например в Termux, он почти пуст).
            val start = if (server.path.isNotBlank()) server.startUrl else withContext(Dispatchers.IO) {
                runCatching { env.resolver.vfsFor(server.rootUrl).home(server.rootUrl) }.getOrNull() ?: server.rootUrl
            }
            if (newTab) addTab(Location.Folder(start)) else {
                closeSearchUi()
                pane.open(Location.Folder(start))
            }
        }
    }

    private fun destination(): String? = currentFolder()

    /**
     * Менять объекты можно не везде: в корзине переименование оторвало бы объект от записи
     * о происхождении, а «Сжать» положило бы архив внутрь корзины; архив открыт только для чтения.
     */
    private fun canModifyHere(): Boolean = when (pane.location) {
        Location.Trash -> {
            snack("Сначала восстановите объекты из корзины")
            false
        }
        is Location.Archive -> {
            snack("Архив открыт только для чтения")
            false
        }
        else -> true
    }

    private fun count(n: Int) = objectsLabel(n.toLong())

    private fun toClipboard(paths: List<String>, cut: Boolean) {
        if (paths.isEmpty()) return
        val loc = pane.location
        clipboard.value = when (loc) {
            is Location.Archive -> {
                if (cut) {
                    snack("Из архива можно только копировать")
                    return
                }
                Clipboard(paths.mapNotNull { ArchivePaths.split(it)?.second }, cut = false, archive = loc.archivePath, base = loc.inner)
            }
            Location.Trash -> {
                snack("Сначала восстановите объекты из корзины")
                return
            }
            else -> Clipboard(paths, cut)
        }
        pane.clearSelection()
        snack(if (cut) "Вырезано: ${count(paths.size)} — откройте папку и вставьте" else "Скопировано: ${count(paths.size)} — откройте папку и вставьте")
    }

    private fun paste() {
        val clip = clipboard.value ?: return
        val dest = destination() ?: return snack("Сюда вставить нельзя — откройте папку")
        val destName = Paths.name(dest)
        when {
            clip.archive != null -> launchOp(
                OpKind.EXTRACT, "Распаковка в «$destName»",
                plan = OperationPlan.review(listOf(clip.archive), dest, clip.paths.size),
                undo = { s -> s.created.takeIf { it.isNotEmpty() }?.let { UndoAction.TrashCreated("Отменить распаковку", it) } },
                message = { s -> "Распаковано: ${count(s.created.size.coerceAtLeast(1))}" },
            ) { env.archives.extract(clip.archive, dest, clip.paths, clip.base, it) }
            clip.cut -> {
                clipboard.value = null
                launchOp(
                    OpKind.MOVE, "Перемещение ${count(clip.paths.size)} в «$destName»",
                    plan = OperationPlan.transfer(clip.paths, dest),
                    undo = { s -> s.transfers.takeIf { it.isNotEmpty() }?.let { UndoAction.Relocate("Отменить перемещение", it.map { t -> Transfer(t.to, t.from) }) } },
                    message = { s -> "Перемещено: ${count(s.transfers.size)}" },
                ) { env.ops.move(clip.paths, dest, it) }
            }
            else -> launchOp(
                OpKind.COPY, "Копирование ${count(clip.paths.size)} в «$destName»",
                plan = OperationPlan.transfer(clip.paths, dest),
                undo = { s -> s.transfers.takeIf { it.isNotEmpty() }?.let { UndoAction.TrashCreated("Отменить копирование", it.map { t -> t.to }) } },
                message = { s -> "Скопировано: ${count(s.transfers.size)}" },
            ) { env.ops.copy(clip.paths, dest, it) }
        }
    }

    private fun toOtherPane(move: Boolean) {
        if (pane.location == Location.Trash) return snack("Сначала восстановите объекты из корзины")
        val paths = selection(null)
        val target = (otherPane?.location as? Location.Folder)?.path ?: return snack("Во второй панели должна быть открыта папка")
        if (paths.isEmpty()) return
        val loc = pane.location
        if (loc is Location.Archive) {
            val inner = paths.mapNotNull { ArchivePaths.split(it)?.second }
            launchOp(
                OpKind.EXTRACT, "Распаковка в «${Paths.name(target)}»",
                plan = OperationPlan.review(listOf(loc.archivePath), target, inner.size),
                undo = { s -> s.created.takeIf { it.isNotEmpty() }?.let { UndoAction.TrashCreated("Отменить распаковку", it) } },
                message = { "Распаковано" },
            ) { env.archives.extract(loc.archivePath, target, inner, loc.inner, it) }
            return
        }
        pane.clearSelection()
        if (move) {
            launchOp(
                OpKind.MOVE, "Перемещение ${count(paths.size)} в «${Paths.name(target)}»",
                plan = OperationPlan.transfer(paths, target),
                undo = { s -> s.transfers.takeIf { it.isNotEmpty() }?.let { UndoAction.Relocate("Отменить перемещение", it.map { t -> Transfer(t.to, t.from) }) } },
                message = { s -> "Перемещено: ${count(s.transfers.size)}" },
            ) { env.ops.move(paths, target, it) }
        } else {
            launchOp(
                OpKind.COPY, "Копирование ${count(paths.size)} в «${Paths.name(target)}»",
                plan = OperationPlan.transfer(paths, target),
                undo = { s -> s.transfers.takeIf { it.isNotEmpty() }?.let { UndoAction.TrashCreated("Отменить копирование", it.map { t -> t.to }) } },
                message = { s -> "Скопировано: ${count(s.transfers.size)}" },
            ) { env.ops.copy(paths, target, it) }
        }
    }

    /**
     * Просмотрщик предлагает только перемещение в корзину. Диалоги обозревателя под ним
     * не видны, поэтому при недоступности корзины пропускаем файл без удаления.
     * Службу запускает видимый экран, отмена остаётся доступной после возврата.
     */
    fun trashFromViewer(path: String, onResult: (Boolean) -> Unit): Boolean {
        if (!env.settings.value.useTrash || Paths.isRemote(path) || ArchivePaths.split(path) != null ||
            pane.location == Location.Trash || pane.location is Location.Archive
        ) {
            onResult(false)
            return false
        }
        val op = env.queue.start(OpKind.TRASH, "В корзину · ${Paths.name(path)}", OperationPlan.review(listOf(path))) { control ->
            env.ops.moveToTrash(listOf(path), object : OpControl by control {
                override suspend fun ask(prompt: Prompt) = Answer(Choice.SKIP)
            })
        }
        viewModelScope.launch {
            val entry = op.result.await()?.trashed?.singleOrNull { it.original == path }
            if (entry != null) {
                if (paneUi.selected == setOf(path)) pane.clearSelection()
                pushUndo(UndoAction.RestoreTrashed("Вернуть из корзины", listOf(entry.trashedPath)))
                snack("«${Paths.name(path)}» в корзине", undo = true)
            }
            refreshAfterOp()
            onResult(entry != null)
        }
        return true
    }

    private fun trash(paths: List<String>) {
        if (paths.isEmpty()) return
        when {
            pane.location == Location.Trash -> delete(paths)
            pane.location is Location.Archive -> snack("Архив открыт только для чтения")
            !env.settings.value.useTrash -> delete(paths)
            else -> {
                pane.clearSelection()
                launchOp(
                    OpKind.TRASH, "Удаление ${count(paths.size)} в корзину",
                    plan = OperationPlan.review(paths),
                    undo = { s -> s.trashed.takeIf { it.isNotEmpty() }?.let { UndoAction.RestoreTrashed("Вернуть из корзины", it.map { e -> e.trashedPath }) } },
                    message = { s ->
                        buildList {
                            if (s.trashed.isNotEmpty()) add("В корзине: ${count(s.trashed.size)}")
                            if (s.permanentlyDeleted > 0) add("Удалено безвозвратно: ${count(s.permanentlyDeleted)}")
                            if (s.skipped > 0) add("Пропущено: ${objectsLabel(s.skipped)}")
                        }.joinToString(", ").ifEmpty { "Нет удалённых объектов" }
                    },
                ) { env.ops.moveToTrash(paths, it) }
            }
        }
    }

    private fun delete(paths: List<String>) {
        if (paths.isEmpty()) return
        if (pane.location is Location.Archive) return snack("Архив открыт только для чтения")
        if (env.settings.value.confirmPermanentDelete || pane.location is Location.Review) {
            askDeletion(emptyTrash = false, paths = paths.toList())
            return
        }
        val selection = paths.toList()
        val known = selectedRows(selection)
        closeDialog()
        pane.clearSelection()
        launchOp(OpKind.DELETE, "Удаление ${count(selection.size)}", message = ::deletedMessage, plan = OperationPlan.review(selection)) { control ->
            env.ops.delete(env.ops.planDelete(selection, known), control)
        }
    }

    private fun deletedMessage(summary: OpSummary) = "Удалено безвозвратно: ${count(summary.permanentlyDeleted)}"

    private fun askDeletion(emptyTrash: Boolean, paths: List<String> = emptyList()) {
        closeDialog()
        val owner = pane
        val location = owner.location
        val shown = selectedRows(paths)
        val waiting = WsDialog.ConfirmDelete(emptyTrash)
        dialog.value = waiting
        deletionJob = viewModelScope.launch {
            try {
                val plan = if (emptyTrash) env.ops.planEmptyTrash() else env.ops.planDelete(paths, shown)
                ensureActive()
                if (dialog.value !== waiting) return@launch
                if (pane !== owner || owner.location != location) {
                    dialog.value = null
                    return@launch
                }
                if (plan.count == 0) {
                    dialog.value = null
                    snack(plan.firstError ?: "В корзине нет доступных объектов")
                    return@launch
                }
                val question = WsDialog.ConfirmDelete(emptyTrash, plan.count, plan.examples, plan.unavailable)
                pendingDeletion = PendingDeletion(owner, location, question, plan)
                dialog.value = question
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (dialog.compareAndSet(waiting, null)) snack("Не удалось проверить файлы: ${e.humanMessage()}")
            }
        }
    }

    private fun confirmDeletion(question: WsDialog.ConfirmDelete) {
        val pending = pendingDeletion ?: return
        if (dialog.value !== question || pending.question !== question) return
        closeDialog()
        if (pane !== pending.owner || pane.location != pending.location) return
        pane.clearSelection()
        val kind = if (question.emptyTrash) OpKind.EMPTY_TRASH else OpKind.DELETE
        val title = if (question.emptyTrash) "Очистка корзины" else "Удаление ${count(question.count)}"
        val hint = OperationPlan.review(folder = (pending.location as? Location.Folder)?.path, count = question.count)
        launchOp(kind, title, message = ::deletedMessage, plan = hint) { env.ops.delete(pending.plan, it) }
    }

    private fun restore(paths: List<String>) {
        if (paths.isEmpty()) return
        pane.clearSelection()
        launchOp(
            OpKind.RESTORE, "Восстановление ${count(paths.size)}",
            plan = OperationPlan.review(count = paths.size),
            undo = { s -> s.transfers.takeIf { it.isNotEmpty() }?.let { UndoAction.TrashCreated("Снова в корзину", it.map { t -> t.to }) } },
            message = { s -> "Восстановлено: ${count(s.transfers.size)}" },
        ) { env.ops.restore(paths, it) }
    }

    private fun rename(path: String, newName: String) {
        closeDialog()
        val c = pane
        viewModelScope.launch {
            try {
                val t = env.ops.rename(path, newName)
                updateFavoritePaths(listOf(t))
                if (t.from != t.to) pushUndo(UndoAction.Relocate("Отменить переименование", listOf(Transfer(t.to, t.from))))
                c.openAndSelect(c.location, t.to)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack(e.humanMessage())
            }
        }
    }

    private fun renameMany(pairs: List<Pair<String, String>>) {
        closeDialog()
        pane.clearSelection()
        launchOp(
            OpKind.RENAME, "Переименование ${count(pairs.size)}",
            plan = OperationPlan.review(pairs.take(1).map { it.first }, count = pairs.size),
            undo = { s -> s.transfers.takeIf { it.isNotEmpty() }?.let { UndoAction.RenameBack("Отменить переименование", it) } },
            message = { s -> "Переименовано: ${count(s.transfers.size)}" },
        ) { env.ops.renameMany(pairs, it) }
    }

    private fun create(folder: Boolean, name: String) {
        closeDialog()
        val parent = destination() ?: return snack("Создавать можно только в папке")
        val c = pane
        viewModelScope.launch {
            try {
                val path = if (folder) env.ops.createFolder(parent, name) else env.ops.createFile(parent, name)
                pushUndo(UndoAction.TrashCreated(if (folder) "Отменить создание папки" else "Отменить создание файла", listOf(path)))
                c.openAndSelect(c.location, path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack(e.humanMessage())
            }
        }
    }

    private fun duplicate(paths: List<String>) {
        if (paths.isEmpty() || !canModifyHere()) return
        pane.clearSelection()
        launchOp(
            OpKind.COPY, "Дублирование ${count(paths.size)}",
            plan = OperationPlan.review(paths),
            undo = { s -> s.transfers.takeIf { it.isNotEmpty() }?.let { UndoAction.TrashCreated("Отменить дублирование", it.map { t -> t.to }) } },
            message = { s -> "Создано копий: ${s.transfers.size}" },
        ) { env.ops.duplicate(paths, it) }
    }

    private fun compress(a: WsAction.Compress) {
        closeDialog()
        if (!canModifyHere()) return
        val parent = destination() ?: Paths.parent(a.paths.first()) ?: return
        val name = if (a.name.lowercase().endsWith(a.format.extension)) a.name else a.name + a.format.extension
        Names.validate(name)?.let { return snack(it) }
        val target = Paths.join(parent, name)
        pane.clearSelection()
        launchOp(
            OpKind.COMPRESS, "Сжатие в «$name»",
            plan = OperationPlan.review(a.paths, parent),
            undo = { s -> s.created.takeIf { it.isNotEmpty() }?.let { UndoAction.TrashCreated("Удалить архив", it) } },
            message = { s -> s.created.firstOrNull()?.let { "Архив «${Paths.name(it)}» готов" } },
        ) { env.archives.compress(a.paths, target, a.format, a.level, a.password?.takeIf { it.isNotEmpty() }, it) }
    }

    private fun extract(a: WsAction.Extract) {
        closeDialog()
        val archiveFolder = Paths.parent(a.archive) ?: return
        val here = currentFolder() ?: archiveFolder
        val other = (otherPane?.location as? Location.Folder)?.path
        val undo: (OpSummary) -> UndoAction? = { s -> s.created.takeIf { it.isNotEmpty() }?.let { UndoAction.TrashCreated("Отменить распаковку", it) } }
        val message: (OpSummary) -> String? = { s -> if (s.created.size == 1) "Распаковано в «${Paths.name(s.created.single())}»" else "Распаковано" }
        when (a.target) {
            ExtractTarget.HERE -> launchOp(OpKind.EXTRACT, "Распаковка «${Paths.name(a.archive)}»", undo, message, OperationPlan.review(listOf(a.archive), here)) {
                if (a.selection == null) env.archives.extractHere(a.archive, here, it) else env.archives.extract(a.archive, here, a.selection, a.base, it)
            }
            ExtractTarget.NEW_FOLDER -> launchOp(OpKind.EXTRACT, "Распаковка «${Paths.name(a.archive)}»", undo, message, OperationPlan.review(listOf(a.archive), here)) { ctl ->
                val base = Names.split(Paths.name(a.archive), isDirectory = false).first
                val v = env.resolver.vfsFor(here)
                val folderName = Names.unique(base, isDirectory = true) { v.stat(Paths.join(here, it)) != null }
                val folder = env.ops.createFolder(here, folderName)
                val s = env.archives.extract(a.archive, folder, a.selection, a.base, ctl)
                s.copy(created = listOf(folder))
            }
            ExtractTarget.OTHER_PANE -> if (other == null) snack("Во второй панели должна быть открыта папка") else
                launchOp(OpKind.EXTRACT, "Распаковка в «${Paths.name(other)}»", undo, message, OperationPlan.review(listOf(a.archive), other)) {
                    env.archives.extract(a.archive, other, a.selection, a.base, it)
                }
        }
    }

    private fun undo() {
        val u = undoStack.value.lastOrNull() ?: return snack("Отменять нечего")
        undoStack.update { it.dropLast(1) }
        when (u) {
            is UndoAction.Relocate -> launchOp(OpKind.MOVE, u.label, message = { "Отменено" }) { env.ops.relocate(u.pairs, it) }
            is UndoAction.RenameBack -> launchOp(OpKind.RENAME, u.label, message = { "Отменено" }) {
                env.ops.renameMany(u.pairs.map { t -> t.to to Paths.name(t.from) }, it)
            }
            is UndoAction.TrashCreated -> launchOp(OpKind.TRASH, u.label, message = { "Отменено" }) { env.ops.moveToTrash(u.paths, it) }
            is UndoAction.RestoreTrashed -> launchOp(OpKind.RESTORE, u.label, message = { "Отменено" }) { env.ops.restore(u.trashedPaths, it) }
        }
    }

    // ------------------------------------------------------------------ диалоги

    private fun dismissDialog() {
        val d = dialog.value
        when {
            d is WsDialog.RecoveryFiles -> {
                recoveryFilesJob?.cancel()
                recoveryFilesJob = null
                dialog.value = WsDialog.Operations
            }
            d is WsDialog.Duplicates && d.confirmation != null -> dialog.value = d.copy(confirmation = null)
            else -> closeDialog()
        }
    }

    private fun closeDialog() {
        recoveryFilesJob?.cancel()
        recoveryFilesJob = null
        favoriteJob?.cancel()
        favoriteJob = null
        deletionJob?.cancel()
        deletionJob = null
        pendingDeletion = null
        duplicateJob?.cancel()
        duplicateJob = null
        propertiesJob?.cancel()
        checksumJob?.cancel()
        discoverJob?.cancel()
        sharesJob?.cancel()
        dialog.value = null
    }

    private fun findDuplicates(root: String) {
        if (root != state.value.duplicateRoot) return
        closeDialog()
        val request = ids.getAndIncrement()
        dialog.value = WsDialog.Duplicates(request, root)
        fun update(change: (WsDialog.Duplicates) -> WsDialog.Duplicates) {
            dialog.update { d -> if (d is WsDialog.Duplicates && d.request == request) change(d) else d }
        }
        duplicateJob = viewModelScope.launch {
            try {
                val report = env.ops.findDuplicates(root) { progress -> update { it.copy(progress = progress) } }
                ensureActive()
                update { it.copy(report = report, progress = report.progress) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                update { it.copy(error = e.humanMessage()) }
            }
        }
    }

    private fun selectCopies(action: WsAction.SelectCopies) {
        val d = dialog.value as? WsDialog.Duplicates ?: return
        if (d.request != action.request || d.confirmation != null || !env.settings.value.useTrash) return
        val report = d.report ?: return
        val path = action.path
        val selected = when {
            path == null -> {
                val all = report.groups.flatMap { it.copies }.mapTo(LinkedHashSet()) { it.path }
                if (all == d.selected) emptySet() else all
            }
            path in d.selected -> d.selected - path
            report.groups.any { group -> group.copies.any { it.path == path } } -> d.selected + path
            else -> return
        }
        dialog.value = d.copy(selected = selected)
    }

    private fun trashCopies(action: WsAction.TrashCopies) {
        val d = dialog.value as? WsDialog.Duplicates ?: return
        val report = d.report ?: return
        if (d.request != action.request || d.selected.isEmpty() || !env.settings.value.useTrash) return
        if (action.confirmation == null) {
            if (d.confirmation == null) dialog.value = d.copy(confirmation = ids.getAndIncrement())
            return
        }
        if (d.confirmation != action.confirmation) return
        closeDialog()
        launchOp(
            OpKind.TRASH, "В корзину · ${count(d.selected.size)}",
            plan = OperationPlan.review(d.selected.take(1), count = d.selected.size),
            undo = { result ->
                result.trashed.takeIf { it.isNotEmpty() }?.let { UndoAction.RestoreTrashed("Вернуть копии", it.map { file -> file.trashedPath }) }
            },
            message = { result -> "В корзине: ${count(result.trashed.size)}" },
        ) { ctl -> env.ops.trashCopies(report, d.selected, ctl) }
    }

    private fun askRename(paths: List<String>) {
        val items = selectedRows(paths).values.toList()
        if (items.isEmpty() || !canModifyHere()) return
        dialog.value = if (items.size == 1) WsDialog.Rename(items.single()) else WsDialog.BatchRename(items)
    }

    private fun askCompress(paths: List<String>) {
        if (paths.isEmpty() || !canModifyHere()) return
        val items = selectedRows(paths).values.toList()
        val base = when {
            items.size == 1 -> Names.split(items.single().name, items.single().isDirectory).first
            else -> (pane.location as? Location.Folder)?.path?.let(Paths::name)?.takeIf { it != "/" } ?: "Архив"
        }
        val taken = paneUi.items.orEmpty().map { it.name }.toSet()
        val name = Names.unique("$base.zip", false) { it in taken }.removeSuffix(".zip")
        dialog.value = WsDialog.Compress(paths, name)
    }

    private fun askExtract(archive: String?) {
        val loc = pane.location
        val other = (otherPane?.location as? Location.Folder)?.path
        if (loc is Location.Archive) {
            val inner = selection(null).mapNotNull { ArchivePaths.split(it)?.second }.ifEmpty { null }
            dialog.value = WsDialog.Extract(loc.archivePath, inner, loc.inner, other)
            return
        }
        val path = archive ?: return
        if (ArchiveFormat.detect(Paths.name(path)) == null) return snack("Это не архив")
        dialog.value = WsDialog.Extract(path, null, "", other)
    }

    private fun askNew(folder: Boolean) {
        if (destination() == null) return snack("Создавать можно только в папке")
        val taken = paneUi.items.orEmpty().map { it.name.lowercase() }.toSet()
        val base = if (folder) "Новая папка" else "Новый документ.txt"
        dialog.value = WsDialog.NewItem(folder, Names.unique(base, folder) { it.lowercase() in taken })
    }

    /** Один проход по панели без полного индекса каталога и повторного поиска для каждого пути. */
    private fun selectedRows(paths: List<String>): Map<String, FileItem> {
        if (paths.isEmpty()) return emptyMap()
        val wanted = paths.toHashSet()
        val rows = LinkedHashMap<String, FileItem>()
        for (row in paneUi.items.orEmpty()) {
            if (row.path in wanted) rows[row.path] = row
            if (rows.size == wanted.size) break
        }
        return rows
    }

    private fun share(paths: List<String>) {
        if (paths.isEmpty()) return
        val rows = selectedRows(paths)
        val files = paths.distinct().filter { path ->
            val row = rows[path] ?: return snack("Список изменился — выберите файлы заново")
            !row.isDirectory
        }
        if (files.isEmpty()) return snack("Папки нельзя отправить — сожмите их в архив")
        val source = pane
        val loc = source.location as? Location.Archive ?: return emit(WsEvent.Share(files))
        val entries = files.map { path ->
            val entry = ArchivePaths.split(path)
            if (entry == null || entry.first != loc.archivePath) return snack("Откройте архив и выберите файлы заново")
            entry.second
        }
        viewModelScope.launch {
            try {
                val local = env.archives.extractForShare(loc.archivePath, entries)
                emit(WsEvent.Share(local.map { it.path }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: app.glassfm.core.archive.PasswordRequiredException) {
                if (pane === source && source.location == loc && dialog.value == null) {
                    dialog.value = WsDialog.ArchivePassword(loc.archivePath, e.wrong, shareAfter = files)
                } else {
                    snack("Для отправки вернитесь к архиву и введите пароль")
                }
            } catch (e: Exception) {
                snack("Не удалось подготовить файлы. ${e.humanMessage()}")
            }
        }
    }

    private fun canUseFileFavorites() = limitedHome == null && pick.value == null && incoming.value == null

    private fun markFiles(action: WsAction.MarkFiles) {
        if (!canUseFileFavorites() || action.paths.isEmpty()) return
        val paths = action.paths.toSet()
        if (action.favorite) {
            if (pane.location == Location.Trash || pane.location is Location.Archive) return
            val rows = selectedRows(action.paths)
            if (paths.any { rows[it]?.canMarkFavorite != true }) return
        }
        val before = env.settings.value.favoriteFiles
        val next = if (action.favorite) before + paths else before - paths
        if (next == before) return
        env.updateSettings { it.copy(favoriteFiles = next) }
        if (dialog.value is WsDialog.FavoriteFiles) {
            dialog.value = WsDialog.FavoriteFiles()
        } else {
            pane.clearSelection()
            snack(if (action.favorite) "Добавлено в избранное" else "Убрано из избранного")
        }
    }

    private fun updateFavoritePaths(transfers: List<Transfer>) {
        val current = env.settings.value.favoriteFiles
        if (current.isEmpty() || transfers.isEmpty()) return
        val next = followFavorites(current, transfers)
        if (next != current) env.updateSettings { it.copy(favoriteFiles = next) }
    }

    private fun openFavorite(path: String) {
        val sheet = dialog.value as? WsDialog.FavoriteFiles ?: return
        if (!canUseFileFavorites() || sheet.opening != null || path !in env.settings.value.favoriteFiles || !isFavoritePath(path)) return
        val owner = pane
        val location = owner.location
        val pending = WsDialog.FavoriteFiles(opening = path)
        dialog.value = pending
        favoriteJob?.cancel()
        favoriteJob = viewModelScope.launch {
            val item = try {
                withContext(Dispatchers.IO) { env.resolver.vfsFor(path).stat(path) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            ensureActive()
            if (dialog.value !== pending) return@launch
            if (!canUseFileFavorites() || owner !== pane || owner.location != location || path !in env.settings.value.favoriteFiles) {
                dialog.value = null
            } else if (item == null || item.path != path || !item.canMarkFavorite) {
                dialog.value = WsDialog.FavoriteFiles(error = "«${Paths.name(path)}» недоступен. Проверьте накопитель и путь к файлу.")
            } else {
                dialog.value = null
                openFile(owner, item)
            }
        }
    }

    private fun toggleBookmark(path: String) {
        val exists = env.settings.value.bookmarks.any { it.path == path }
        env.updateSettings { s ->
            s.copy(bookmarks = if (exists) s.bookmarks.filterNot { it.path == path } else s.bookmarks + app.glassfm.core.model.Bookmark(path, Paths.name(path)))
        }
        snack(if (exists) "Убрано из избранного" else "Добавлено в избранное")
    }

    private fun showProperties(paths: List<String>) {
        if (paths.isEmpty()) return
        propertiesJob?.cancel()
        checksumJob?.cancel()
        val visible = paneUi.items.orEmpty()
        propertiesJob = viewModelScope.launch {
            // Не строим на главном потоке индекс всего каталога ради одного файла.
            val base = withContext(Dispatchers.IO) {
                val requested = paths.toSet()
                val known = HashMap<String, FileItem>()
                for (file in visible) {
                    if (file.path in requested) known[file.path] = file
                    if (known.size == requested.size) break
                }
                val items = requested.mapNotNull { p ->
                    ensureActive()
                    known[p] ?: try {
                        env.resolver.vfsFor(p).stat(p)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                if (items.size == requested.size) Properties.base(items) else null
            }
            if (base == null) {
                snack("Не все выбранные объекты доступны — обновите список и повторите")
                return@launch
            }
            dialog.value = WsDialog.Properties(base)
            try {
                mergeProperties(Properties.compute(base.items, base, env, ::mergeProperties))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.humanMessage().takeUnless { it == e.javaClass.simpleName }
                mergeProperties(base.copy(computing = false, sizeError = message ?: "Не удалось подсчитать размер. Проверьте доступ к файлам."))
            }
        }
    }

    /**
     * Подсчёт размера и контрольные суммы идут параллельно и обновляют один диалог: подсчёт
     * не трогает поля сумм, суммы — только свои. Обновление — атомарное, над текущим значением.
     */
    private fun mergeProperties(partial: PropertiesUi) {
        dialog.update { d ->
            if (d is WsDialog.Properties && d.ui.items == partial.items) {
                WsDialog.Properties(partial.copy(checksums = d.ui.checksums, checksumProgress = d.ui.checksumProgress))
            } else d
        }
    }

    private fun editChecksums(item: FileItem, change: (PropertiesUi) -> PropertiesUi) {
        dialog.update { d -> if (d is WsDialog.Properties && d.ui.items.singleOrNull()?.path == item.path) WsDialog.Properties(change(d.ui)) else d }
    }

    private fun computeChecksums() {
        val d = dialog.value as? WsDialog.Properties ?: return
        val item = d.ui.items.singleOrNull()?.takeIf { !it.isDirectory } ?: return
        checksumJob?.cancel()
        checksumJob = viewModelScope.launch {
            try {
                editChecksums(item) { it.copy(checksumProgress = 0f) }
                val sums = Properties.checksums(item, env) { f -> editChecksums(item) { it.copy(checksumProgress = f) } }
                editChecksums(item) { it.copy(checksums = sums, checksumProgress = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                editChecksums(item) { it.copy(checksumProgress = null) }
                snack(e.humanMessage())
            }
        }
    }

    override fun onCleared() {
        controllers.values.forEach { it.dispose() }
    }

    companion object {
        const val SEARCH_LIMIT = 2000
        private const val RECENT_LIMIT = 300
        private const val COLLECTION_LIMIT = 3000
        private fun capped(rows: List<FileItem>, limit: Int) =
            if (rows.size > limit) Listing(rows.take(limit), truncated = true) else Listing(rows)
        private val LAN_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".localdomain", ".home.arpa")
    }
}

/** Для экранов: вид панели по настройке. */
val WorkspaceUi.viewMode: ViewMode get() = prefs.mode
