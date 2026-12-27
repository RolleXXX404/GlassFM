package app.glassfm.feature.browser

import androidx.lifecycle.viewModelScope
import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.archive.ArchiveOperations
import app.glassfm.core.archive.CompressionLevel
import app.glassfm.core.fs.DirectoryWatcher
import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.MediaDetails
import app.glassfm.core.fs.MediaLibrary
import app.glassfm.core.fs.OpKind
import app.glassfm.core.fs.OpPhase
import app.glassfm.core.fs.OperationJournal
import app.glassfm.core.fs.OperationPlan
import app.glassfm.core.fs.OperationQueue
import app.glassfm.core.fs.RecoveryAction
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.StorageAnalyzer
import app.glassfm.core.fs.Transfer
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.NameMatcher
import app.glassfm.core.model.Paths
import app.glassfm.core.model.ReviewKind
import app.glassfm.core.model.SavedTabs
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.StorageAnalysis
import app.glassfm.core.model.StorageVolume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceViewModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var root: File
    private lateinit var env: FakeEnv
    private val models = mutableListOf<WorkspaceViewModel>()
    private var vm: WorkspaceViewModel
        get() = models.last()
        set(value) { models += value }

    private class FakeEnv(root: File, cache: File, scope: CoroutineScope, log: File? = null) : BrowserEnv {
        private val vfs = LocalVfs(trashRootFor = { p -> if (Paths.isSameOrInside(p, root.path)) root.path else null })
        override val resolver = object : VfsResolver {
            override fun vfsFor(path: String) = vfs
            override val journal = log?.let { OperationJournal(it, this) }
        }
        override val trash = TrashStore(resolver, { listOf(root.path) })
        override val ops = FileOperations(resolver, trash)
        override val archives = ArchiveOperations(resolver, cache)
        override val queue = OperationQueue(scope, journal = resolver.journal)
        @Volatile var searchHits: List<FileItem>? = null
        override val analyzer = object : StorageAnalyzer {
            override suspend fun analyze(root: String, topFiles: Int): StorageAnalysis = throw UnsupportedOperationException()
            override suspend fun search(root: String, query: SearchQuery, limit: Int): List<FileItem> {
                searchHits?.let { return it.take(limit) }
                val tokens = NameMatcher.tokens(query.text)
                return File(root).walkTopDown().drop(1).filter { NameMatcher.matches(it.name, tokens) }
                    .map { FileItem(it.path, it.name, it.isDirectory, it.length(), it.lastModified()) }.toList()
            }
        }
        @Volatile var reviewRows = emptyList<FileItem>()
        override val media = object : MediaLibrary {
            override suspend fun recent(limit: Int) = emptyList<FileItem>()
            override suspend fun category(category: FileCategory, limit: Int) = emptyList<FileItem>()
            override suspend fun review(kind: ReviewKind, limit: Int) = reviewRows.take(limit)
        }
        override val details = MediaDetails.None
        override val watcher = DirectoryWatcher.None
        override val settings = MutableStateFlow(AppSettings(confirmPermanentDelete = false, restoreTabs = false))
        override fun updateSettings(transform: (AppSettings) -> AppSettings) = settings.update(transform)
        override val places = MutableStateFlow(PlacesUi(volumes = listOf(StorageVolume(root.path, 0, 0, "Память"))))
        override fun refreshPlaces() = Unit
        override fun space(path: String): Pair<Long, Long>? = null
        override fun savedTabs(): SavedTabs? = null
        override fun saveTabs(tabs: SavedTabs) = Unit
        override val homePath = root.path
        override fun needsShizuku(path: String) = false
        override fun saveServer(server: app.glassfm.core.model.RemoteServer) = places.update { it.copy(servers = it.servers.filterNot { s -> s.id == server.id } + server) }
        override fun deleteServer(id: String) = places.update { it.copy(servers = it.servers.filterNot { s -> s.id == id }) }

        /** Что «найдёт» поиск в сети; null — телефон не в сети. */
        var lan: Discovery? = null
        override fun discover(): Discovery? = lan
        override val localNetworkAllowed = MutableStateFlow(true)
        var shares: (app.glassfm.core.model.RemoteServer) -> List<app.glassfm.core.model.SmbShare> = { emptyList() }
        override suspend fun smbShares(server: app.glassfm.core.model.RemoteServer) = shares(server)
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        root = tmp.newFolder("storage")
        File(root, "Docs").mkdirs()
        File(root, "Docs/report.txt").writeText("report")
        File(root, "Music").mkdirs()
        File(root, "b.txt").writeText("b")
        File(root, "A.txt").writeText("a")
        File(root, ".hidden").writeText("h")
        env = FakeEnv(root, tmp.newFolder("cache"), appScope)
        vm = runBlocking(main) { WorkspaceViewModel(env) }
    }

    @After
    fun tearDown() {
        runBlocking {
            for (model in models) model.viewModelScope.coroutineContext.job.cancelAndJoin()
            appScope.coroutineContext.job.cancelAndJoin()
        }
        Dispatchers.resetMain()
        main.close()
    }

    private fun p(rel: String) = File(root, rel).path

    private fun act(a: WsAction) = runBlocking(main) { vm.onAction(a) }

    private fun await(what: String, condition: (WorkspaceUi) -> Boolean): WorkspaceUi = runBlocking {
        try {
            withTimeout(5000) { vm.state.first(condition) }
        } catch (e: Exception) {
            throw AssertionError("не дождались: $what; состояние: ${vm.state.value.activePane}", e)
        }
    }

    private fun names(ui: WorkspaceUi) = ui.activePane.items.orEmpty().map { it.name }

    private fun ready(ui: WorkspaceUi) = !ui.activePane.loading && ui.activePane.items != null

    private fun item(name: String) = vm.state.value.activePane.items.orEmpty().first { it.name == name }

    private fun restartWorkspace(log: File, start: WorkspaceStart = WorkspaceStart()) {
        env = FakeEnv(root, tmp.newFolder(), appScope, log)
        vm = runBlocking(main) { WorkspaceViewModel(env, start) }
        await("начальная папка", ::ready)
    }

    @Test
    fun `paste survives restart as an explicit action that keeps occupied names`() {
        val log = tmp.newFolder()
        val snapshot = tmp.newFolder()
        val occupied = File(root, "Music/A.txt").apply { writeText("правка") }
        val missing = File(root, "Music/b.txt")
        restartWorkspace(log)
        act(WsAction.Copy(listOf(p("A.txt"), p("b.txt"))))
        act(WsAction.Open(Location.Folder(p("Music"))))
        await("назначение") { it.activePane.location == Location.Folder(p("Music")) && ready(it) }
        act(WsAction.Paste)
        val question = await("конфликт") { it.operations.any { op -> op.progress.phase == OpPhase.WAITING } }
        val record = log.listFiles()!!.single { it.extension == "op" }
        record.copyTo(File(snapshot, record.name))
        act(WsAction.CancelOp(question.operations.single().id))
        runBlocking { withTimeout(5_000) { env.queue.operations.value.singleOrNull()?.result?.await() } }
        assertFalse(missing.exists())
        restartWorkspace(snapshot)
        val notice = await("журнал") { it.interrupted.isNotEmpty() }.interrupted.single()
        assertEquals(RecoveryAction.COPY_MISSING, notice.action)
        assertEquals(p("Music"), notice.folder)
        act(WsAction.RecoverOperation(notice.id)) // закрытый лист
        assertTrue(env.queue.operations.value.isEmpty())
        act(WsAction.ShowDialog(WsDialog.Operations))
        act(WsAction.ShowRecoveryFiles(notice.id))
        val details = await("состав операции") { (it.dialog as? WsDialog.RecoveryFiles)?.files != null }
        val viewed = (details.dialog as WsDialog.RecoveryFiles).files!!
        assertEquals(listOf(p("A.txt"), p("b.txt")), viewed.map { it.source })
        act(WsAction.RecoverOperation(notice.id)) // просмотр состава не даёт выполнить старую команду
        assertTrue(env.queue.operations.value.isEmpty())
        assertFalse(missing.exists())
        act(WsAction.DismissDialog)
        await("назад к операциям") { it.dialog == WsDialog.Operations }
        act(WsAction.OpenRecoveryFolder(notice.id))
        await("папка из журнала") { it.dialog == null && it.activePane.location == Location.Folder(p("Music")) && ready(it) }
        act(WsAction.ShowDialog(WsDialog.Operations))
        act(WsAction.RecoverOperation(notice.id))
        act(WsAction.RecoverOperation(notice.id))
        await("копия после перезапуска") { it.interrupted.isEmpty() && "b.txt" in names(it) }
        assertEquals("правка", occupied.readText())
        assertEquals("b", missing.readText())
        assertEquals("b", File(root, "b.txt").readText())
        assertTrue(snapshot.list()!!.isEmpty())
        assertTrue(env.queue.operations.value.count { it.kind == OpKind.RECOVERY } <= 1)
    }

    @Test
    fun `review is hidden outside the workspace and forgetting it preserves the file`() {
        val log = tmp.newFolder()
        val snapshot = tmp.newFolder()
        restartWorkspace(log)
        val entered = CompletableDeferred<Unit>()
        val op = env.queue.start(OpKind.DELETE, "удаление", OperationPlan.review(listOf(p("b.txt")))) {
            entered.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        }
        runBlocking { withTimeout(5_000) { entered.await() } }
        val record = log.listFiles()!!.single { it.extension == "op" }
        record.copyTo(File(snapshot, record.name))
        env.queue.cancel(op.id)
        runBlocking { withTimeout(5_000) { op.result.await() } }
        for (start in listOf(
            WorkspaceStart(pick = PickRequest(false, "*/*")),
            WorkspaceStart(incoming = IncomingShare(1)),
            WorkspaceStart(limitedHome = p("Docs"), location = Location.Folder(p("Docs"))),
        )) {
            restartWorkspace(snapshot, start)
            val id = runBlocking { withTimeout(5_000) { env.queue.interrupted.first { it.isNotEmpty() }.single().id } }
            act(WsAction.ShowDialog(WsDialog.Operations))
            assertTrue(await("лист операций") { it.dialog == WsDialog.Operations }.interrupted.isEmpty())
            act(WsAction.ShowRecoveryFiles(id))
            act(WsAction.ForgetRecovery(id))
            act(WsAction.RecoverOperation(id))
            assertTrue(env.queue.operations.value.isEmpty())
            assertEquals(1, snapshot.list()!!.size)
        }
        restartWorkspace(snapshot)
        val notice = await("проверка удаления") { it.interrupted.isNotEmpty() }.interrupted.single()
        assertEquals(null, notice.action)
        act(WsAction.ShowDialog(WsDialog.Operations))
        act(WsAction.RecoverOperation(notice.id))
        assertTrue(env.queue.operations.value.isEmpty())
        act(WsAction.ForgetRecovery(notice.id))
        await("запись убрана") { it.interrupted.isEmpty() }
        assertTrue(snapshot.list()!!.isEmpty())
        assertEquals("b", File(root, "b.txt").readText())
    }

    @Test
    fun `restore opens only the active tab and closing it starts the previously hidden one`() {
        val saved = listOf(root.path, p("Docs"), p("Music"), p("Missing"), p("Music"), root.path, p("Docs"))
        val observed = CopyOnWriteArrayList<String>()
        val restored = object : BrowserEnv by env {
            override val settings = MutableStateFlow(AppSettings(restoreTabs = true))
            override fun savedTabs() = SavedTabs(saved, 1)
            override val watcher = DirectoryWatcher { path ->
                observed += path
                kotlinx.coroutines.flow.emptyFlow()
            }
        }
        vm = runBlocking(main) { WorkspaceViewModel(restored) }
        val first = await("активная вкладка") { ready(it) && it.tabs.size == saved.size }
        assertEquals(saved.map { Location.Folder(it) }, first.tabs.map { first.panes.getValue(it.activePane).location })
        assertEquals(listOf(p("Docs")), observed.toList())
        assertEquals(listOf("report.txt"), names(first))
        act(WsAction.CloseTab(first.activeTabId))
        await("закрытие активировало соседнюю вкладку") { ready(it) && it.tabs.size == saved.size - 1 && "Docs" in names(it) }
        act(WsAction.SelectTab(first.tabs[2].id))
        await("явный переход") { ready(it) && it.activePane.location == Location.Folder(p("Music")) }
        assertEquals(listOf(p("Docs"), root.path, p("Music")), observed.toList())
        act(WsAction.SelectTab(first.tabs[0].id))
        await("уже загруженная вкладка") { ready(it) && it.activeTabId == first.tabs[0].id }
        assertEquals(3, observed.size)
    }

    @Test
    fun `late selection of a closed tab cannot orphan the active pane`() {
        val original = await("корневая вкладка", ::ready).activeTabId
        act(WsAction.NewTab(Location.Folder(p("Docs"))))
        val second = await("вторая вкладка") { ready(it) && it.activeTabId != original }.activeTabId
        act(WsAction.CloseTab(second))
        act(WsAction.SelectTab(second))
        act(WsAction.Open(Location.Folder(p("Music"))))
        await("вкладка осталась активной") { ready(it) && it.activeTabId == original && it.activePane.location == Location.Folder(p("Music")) }
    }

    @Test
    fun `folder count preference updates rows immediately and preserves the selection`() {
        val ui = await("число элементов") { ready(it) && it.activePane.items!!.any { row -> row.name == "Docs" && row.childCount == 1 } }
        act(WsAction.Tap(ui.activePane.id, item("Docs")))
        env.updateSettings { it.copy(folderCounts = false) }
        val hidden = await("без подсчёта") { ready(it) && it.activePane.items!!.all { row -> row.childCount == -1 } }
        assertEquals(setOf(p("Docs")), hidden.activePane.selected)
        env.updateSettings { it.copy(folderCounts = true) }
        await("снова считаем") { ready(it) && it.activePane.items!!.any { row -> row.name == "Docs" && row.childCount == 1 } }
    }

    @Test
    fun `two presses on save and a late dismissal consume an incoming share once`() {
        val start = WorkspaceStart(incoming = IncomingShare(3))
        vm = runBlocking(main) { WorkspaceViewModel(env, start) }
        await("сохранение входящих файлов") { ready(it) && it.incoming?.count == 3 }
        act(WsAction.SaveIncoming)
        act(WsAction.SaveIncoming)
        act(WsAction.CancelIncoming)
        act(WsAction.RequestStorageAccess)
        val first = runBlocking { withTimeout(5_000) { vm.events.first() } }
        val second = runBlocking { withTimeout(5_000) { vm.events.first() } }
        assertEquals(WsEvent.SaveIncoming(root.path), first)
        assertEquals(WsEvent.RequestStorageAccess, second)
        assertEquals(null, vm.state.value.incoming)
    }

    @Test
    fun `limited TV sessions have a usable root and can return to access settings`() {
        val own = p("Docs")
        val limited = WorkspaceStart().limited(own, media = false)
        assertFalse(limited.persistTabs)
        vm = runBlocking(main) { WorkspaceViewModel(env, limited) }
        val ui = await("собственная папка приложения") { ready(it) && it.roots.containsKey(own) }
        assertEquals(own, ui.limitedHome)
        assertEquals(Location.Folder(own), ui.activePane.location)
        assertFalse(ui.activePane.canUp)
        assertEquals(listOf("report.txt"), names(ui))
        act(WsAction.RequestStorageAccess)
        assertEquals(WsEvent.RequestStorageAccess, runBlocking { withTimeout(5_000) { vm.events.first() } })
    }

    @Test
    fun `media grants and incoming shares preserve their own TV entry mode`() {
        val own = p("Docs")
        val pick = PickRequest(multiple = true, mime = "image/*")
        val incoming = IncomingShare(1)
        val network = Location.Folder("smb://nas/share/")
        for (media in listOf(false, true)) {
            val chosen = WorkspaceStart(pick = pick).limited(own, media)
            assertEquals(pick, chosen.pick)
            assertEquals(if (media) Location.Recent else Location.Folder(own), chosen.location)
            val share = WorkspaceStart(incoming = incoming).limited(own, media)
            assertEquals(incoming, share.incoming)
            assertEquals(Location.Folder(own), share.location)
            assertEquals(network, WorkspaceStart(location = network).limited(own, media).location)
            assertFalse(share.persistTabs)
        }
        assertTrue(WorkspaceStart().persistTabs)
    }

    @Test
    fun `duplicates protect the keeper bind confirmation to this selection and support undo`() {
        val source = File(root, "A.txt").apply { check(setLastModified(1_650_000_000_000L)) }
        val copy = File(root, "Docs/a2.txt").apply { writeText("a") }
        await("папка", ::ready)
        fun report(ui: WorkspaceUi) = ui.dialog as? WsDialog.Duplicates
        fun selection() = report(vm.state.value)!!
        act(WsAction.FindDuplicates(root.path))
        await("подборка дубликатов") { report(it)?.report != null }
        val first = selection()
        val group = first.report!!.groups.single()
        assertEquals(source.path, group.keep.path)
        assertTrue(first.selected.isEmpty())
        act(WsAction.SelectCopies(first.request, group.keep.path))
        assertTrue(selection().selected.isEmpty())
        act(WsAction.SelectCopies(first.request))
        await("выделена только копия") { report(it)?.selected == setOf(copy.path) }
        assertEquals(1L, selection().selectedBytes)
        act(WsAction.TrashCopies(first.request))
        await("первое подтверждение") { report(it)?.confirmation != null }
        val old = selection().confirmation!!
        act(WsAction.DismissDialog)
        await("отменили перенос") { report(it)?.confirmation == null }
        assertTrue(copy.exists())
        act(WsAction.TrashCopies(first.request))
        await("повторное подтверждение") { report(it)?.confirmation != null }
        val current = selection().confirmation!!
        assertTrue(current != old)
        act(WsAction.TrashCopies(first.request, old))
        act(WsAction.SelectCopies(first.request, copy.path))
        assertTrue(copy.exists())
        assertEquals(setOf(copy.path), selection().selected)
        act(WsAction.TrashCopies(first.request, current))
        act(WsAction.TrashCopies(first.request, current))
        await("копия в корзине") { it.dialog == null && it.undoLabel == "Вернуть копии" }
        assertTrue(source.exists() && !copy.exists())
        assertEquals(1, env.trash.list().size)
        act(WsAction.Undo)
        await("копия восстановлена") { it.undoLabel == null && copy.exists() }
        assertEquals(source.readText(), copy.readText())
    }

    @Test
    fun `a different folder or a stale scan cannot supply duplicate actions`() {
        fileForDuplicate()
        await("папка", ::ready)
        act(WsAction.FindDuplicates(p("Music")))
        assertEquals(null, vm.state.value.dialog)
        act(WsAction.FindDuplicates(root.path))
        fun session(ui: WorkspaceUi) = ui.dialog as? WsDialog.Duplicates
        val a = session(await("первый запрос") { session(it)?.report != null })!!
        act(WsAction.FindDuplicates(root.path))
        val b = session(await("обновлённый запрос") { session(it)?.let { s -> s.report != null && s.request != a.request } == true })!!
        act(WsAction.SelectCopies(a.request))
        act(WsAction.TrashCopies(a.request))
        assertTrue(session(vm.state.value)!!.selected.isEmpty())
        val file = b.report!!.groups.single().copies.single()
        act(WsAction.ShowInFolder(file.path))
        await("показать совпадение") { it.dialog == null && ready(it) && it.activePane.selected == setOf(file.path) }
        assertTrue(File(file.path).exists())
        assertTrue(env.trash.list().isEmpty())
    }

    @Test
    fun `the duplicate screen cannot permanently delete with trash disabled`() {
        fileForDuplicate()
        env.updateSettings { it.copy(useTrash = false, confirmPermanentDelete = false) }
        await("папка", ::ready)
        act(WsAction.FindDuplicates(root.path))
        val d = await("совпадение") { (it.dialog as? WsDialog.Duplicates)?.report != null }.dialog as WsDialog.Duplicates
        act(WsAction.SelectCopies(d.request))
        act(WsAction.TrashCopies(d.request))
        assertEquals(null, (vm.state.value.dialog as WsDialog.Duplicates).confirmation)
        assertTrue(runBlocking(main) { vm.handleBack() })
        await("выход") { it.dialog == null }
        assertTrue(File(p("A.txt")).exists() && File(p("Docs/a2.txt")).exists())
    }

    private fun fileForDuplicate() {
        File(root, "Docs/a2.txt").writeText("a")
    }

    @Test
    fun fileFavoritesAreIdempotentAndUnavailableEntriesCanBeRemovedWithoutIO() {
        await("папка") { ready(it) && "A.txt" in names(it) }
        val a = p("A.txt")
        val b = p("b.txt")
        val mark = WsAction.MarkFiles(listOf(a, b, a), true)
        act(mark)
        act(mark)
        await("две уникальные отметки") { it.settings.favoriteFiles == setOf(a, b) }
        assertTrue(env.settings.value.bookmarks.isEmpty())
        vm = runBlocking(main) { WorkspaceViewModel(env) }
        await("повторное открытие") { ready(it) && it.settings.favoriteFiles == setOf(a, b) }
        act(WsAction.ShowDialog(WsDialog.FavoriteFiles()))
        act(WsAction.OpenFavorite(a))
        val event = runBlocking { withTimeout(5000) { vm.events.first { it is WsEvent.OpenEditor } } }
        assertEquals(WsEvent.OpenEditor(a), event)
        val other = tmp.newFile().apply { writeText("перемещено") }
        Files.move(File(b).toPath(), other.toPath(), StandardCopyOption.REPLACE_EXISTING)
        act(WsAction.ShowDialog(WsDialog.FavoriteFiles()))
        act(WsAction.OpenFavorite(b))
        await("недоступный файл") { (it.dialog as? WsDialog.FavoriteFiles)?.error != null }
        act(WsAction.MarkFiles(listOf(b), false))
        act(WsAction.MarkFiles(listOf(a), false))
        await("отметки сняты") { it.settings.favoriteFiles.isEmpty() }
        assertEquals("a", File(a).readText())
        assertEquals("b", other.readText())
        assertTrue(env.trash.list().isEmpty())
    }

    @Test
    fun fileMarksFollowLocalRenamesMovesAndUndoWithoutAffectingCopies() {
        await("папка") { ready(it) && "A.txt" in names(it) }
        act(WsAction.MarkFiles(listOf(p("A.txt")), true))
        act(WsAction.Rename(p("A.txt"), "новый.txt"))
        await("переименовано") { it.settings.favoriteFiles == setOf(p("новый.txt")) && "новый.txt" in names(it) }
        act(WsAction.Undo)
        await("переименование отменено") { it.settings.favoriteFiles == setOf(p("A.txt")) && "A.txt" in names(it) }
        act(WsAction.Copy(listOf(p("A.txt"))))
        act(WsAction.Paste)
        await("копия") { "A (1).txt" in names(it) }
        assertEquals(setOf(p("A.txt")), env.settings.value.favoriteFiles)
        act(WsAction.Cut(listOf(p("A.txt"))))
        act(WsAction.Open(Location.Folder(p("Docs"))))
        await("docs") { ready(it) && "report.txt" in names(it) }
        act(WsAction.Paste)
        await("перемещено") { it.settings.favoriteFiles == setOf(p("Docs/A.txt")) && "A.txt" in names(it) }
        act(WsAction.Undo)
        await("перемещение отменено") { it.settings.favoriteFiles == setOf(p("A.txt")) && "A.txt" !in names(it) }
        assertEquals("a", File(p("A.txt")).readText())
    }

    @Test
    fun fileFavoritePathsUseOneMappingAndDoNotFollowSimilarNames() {
        val files = setOf("/A/x", "/A/sub/z", "/AB/same", "/B/y", "/C/local")
        val moves = listOf(
            Transfer("/A", "/B"), Transfer("/B", "/A"), Transfer("/A/sub", "/D"),
            Transfer("/C", "sftp://server/archive"),
        )
        val expected = setOf("/B/x", "/D/z", "/AB/same", "/A/y", "/C/local")
        assertEquals(expected, followFavorites(files, moves))
        assertEquals(expected, followFavorites(files, moves.reversed()))
    }

    @Test
    fun fileFavoritesRejectLinksFoldersUnlistedAndRemotePaths() {
        await("папка") { ready(it) && "A.txt" in names(it) }
        val original = item("A.txt")
        for (path in listOf("smb://nas/share/book", "/book.zip!/file.txt", "/data/.Trash-glassfm/files/a", "/a/../b")) {
            assertFalse(original.copy(path = path).canMarkFavorite)
        }
        assertFalse(original.copy(isSymlink = true).canMarkFavorite)
        assertFalse(original.copy(isDirectory = true).canMarkFavorite)
        act(WsAction.MarkFiles(listOf(p("A.txt"), p("Docs")), true))
        act(WsAction.MarkFiles(listOf(p("not-here")), true))
        assertTrue(env.settings.value.favoriteFiles.isEmpty())
        vm = runBlocking(main) { WorkspaceViewModel(env, WorkspaceStart(limitedHome = root.path)) }
        await("ограниченный режим") { ready(it) }
        act(WsAction.MarkFiles(listOf(p("A.txt")), true))
        assertTrue(env.settings.value.favoriteFiles.isEmpty())
    }

    @Test
    fun `a review never selects files automatically or bypasses permanent delete confirmation`() {
        val path = p("A.txt")
        val row = env.resolver.vfsFor(path).stat(path)!!
        env.reviewRows = listOf(row)
        env.updateSettings { it.copy(useTrash = false, confirmPermanentDelete = false) }
        for (kind in ReviewKind.entries) {
            val loc = Location.Review(kind)
            act(WsAction.Open(loc))
            val review = await("подборка ${kind.label}") { ready(it) && it.activePane.location == loc }
            assertEquals(listOf(row), review.activePane.items)
            assertTrue(review.activePane.selected.isEmpty())
            act(WsAction.Trash(listOf(path)))
            await("отдельное подтверждение") { it.dialog is WsDialog.ConfirmDelete }
            act(WsAction.DismissDialog)
            assertEquals("a", File(path).readText())
            act(WsAction.ShowInFolder(path))
            await("возврат к файлу") { ready(it) && it.activePane.selected == setOf(path) }
        }
    }

    @Test
    fun `a review distinguishes a complete index page from a truncated one`() {
        val rows = List(3001) { FileItem("/Download/$it", "$it", false, 1, 1) }
        env.reviewRows = rows.take(3000)
        val loc = Location.Review(ReviewKind.DOWNLOADS)
        act(WsAction.Open(loc))
        val all = await("ровно 3000") { ready(it) && it.activePane.location == loc }
        assertEquals(3000, all.activePane.total)
        assertFalse(all.activePane.truncated)
        env.reviewRows = rows
        act(WsAction.Refresh)
        val more = await("есть продолжение") { ready(it) && it.activePane.truncated }
        assertEquals(3000, more.activePane.total)
        assertTrue(more.activePane.items!!.none { it.path == "/Download/3000" })
    }

    @Test
    fun `home lists folders first and hides dotfiles`() {
        val ui = await("листинг") { ready(it) && names(it).isNotEmpty() }
        assertEquals(listOf("Docs", "Music", "A.txt", "b.txt"), names(ui))
        assertEquals(1, ui.activePane.hidden)
    }

    @Test
    fun `back forward and up follow history`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.DoubleTap(vm.state.value.activePane.id, item("Docs")))
        await("Docs") { (it.activePane.location as? Location.Folder)?.path == p("Docs") && ready(it) }
        act(WsAction.Back)
        await("назад") { (it.activePane.location as? Location.Folder)?.path == root.path && it.activePane.canForward }
        act(WsAction.Forward)
        await("вперёд") { (it.activePane.location as? Location.Folder)?.path == p("Docs") }
        act(WsAction.Up)
        val ui = await("вверх") { (it.activePane.location as? Location.Folder)?.path == root.path }
        assertFalse("выше тома не поднимаемся", ui.activePane.canUp)
    }

    @Test
    fun `copy paste and undo`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.Copy(listOf(p("A.txt"))))
        await("в буфере") { it.clipboard != null }
        act(WsAction.Open(Location.Folder(p("Music"))))
        await("Music") { (it.activePane.location as? Location.Folder)?.path == p("Music") && ready(it) }
        act(WsAction.Paste)
        await("вставлено") { names(it) == listOf("A.txt") && it.undoLabel != null }
        assertEquals("a", File(root, "Music/A.txt").readText())
        assertTrue("копия не очищает буфер", vm.state.value.clipboard != null)

        act(WsAction.Undo)
        await("отменено") { ready(it) && names(it).isEmpty() && it.undoLabel == null }
        assertFalse(File(root, "Music/A.txt").exists())
        assertTrue("оригинал на месте", File(root, "A.txt").exists())
    }

    @Test
    fun `cut paste moves and clears the clipboard`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.Cut(listOf(p("b.txt"))))
        act(WsAction.Open(Location.Folder(p("Docs"))))
        await("Docs") { (it.activePane.location as? Location.Folder)?.path == p("Docs") && ready(it) }
        act(WsAction.Paste)
        await("перемещено") { "b.txt" in names(it) && it.clipboard == null }
        assertFalse(File(root, "b.txt").exists())
        act(WsAction.Undo)
        await("вернулось") { ready(it) && "b.txt" !in names(it) }
        assertTrue(File(root, "b.txt").exists())
    }

    private fun deleteQuestion(): WsDialog.ConfirmDelete =
        await("проверены объекты") { (it.dialog as? WsDialog.ConfirmDelete)?.count?.let { n -> n > 0 } == true }
            .dialog as WsDialog.ConfirmDelete

    private fun deletedResult(): WsEvent.Snack = runBlocking {
        withTimeout(5000) { vm.events.first { it is WsEvent.Snack && "Удалено безвозвратно" in it.text } as WsEvent.Snack }
    }

    @Test
    fun aPreviousConfirmationCannotDeleteAReplacementOrOverstateTheCount() {
        await("листинг") { ready(it) && "A.txt" in names(it) }
        env.updateSettings { it.copy(confirmPermanentDelete = true) }
        val request = WsAction.Delete(listOf(p("A.txt"), p("b.txt")))
        act(request)
        val previous = deleteQuestion()
        act(WsAction.DismissDialog)
        await("закрыт вопрос") { it.dialog == null }
        act(request)
        val current = deleteQuestion()
        assertEquals(2, current.count)
        act(WsAction.ConfirmDeletion(previous))
        assertTrue(vm.state.value.dialog === current)
        val path = File(p("b.txt"))
        val next = tmp.newFile().apply { writeText("x"); check(setLastModified(path.lastModified())) }
        Files.move(next.toPath(), path.toPath(), StandardCopyOption.REPLACE_EXISTING)
        act(WsAction.ConfirmDeletion(current))
        act(WsAction.ConfirmDeletion(current))
        val message = deletedResult()
        assertTrue(message.details)
        assertEquals("Удалено безвозвратно: 1 объект, ошибок: 1", message.text)
        assertFalse(File(p("A.txt")).exists())
        assertEquals("x", path.readText())
    }

    @Test
    fun emptyTrashKeepsEntriesThatArriveAfterTheQuestion() {
        await("листинг") { ready(it) && "A.txt" in names(it) }
        fun trash(name: String) = runBlocking {
            env.ops.moveToTrash(listOf(p(name)), SilentControl()).trashed.single()
        }
        val first = trash("A.txt")
        act(WsAction.Open(Location.Trash))
        await("корзина") { it.activePane.location == Location.Trash && ready(it) && "A.txt" in names(it) }
        act(WsAction.EmptyTrash)
        val question = deleteQuestion()
        assertTrue(question.emptyTrash)
        assertEquals(listOf("A.txt"), question.names)
        val later = trash("b.txt")
        act(WsAction.ConfirmDeletion(question))
        val message = deletedResult()
        assertEquals("Удалено безвозвратно: 1 объект", message.text)
        await("поздняя запись") { it.activePane.location == Location.Trash && ready(it) && names(it) == listOf("b.txt") }
        assertFalse(File(first.trashedPath).exists())
        assertEquals("b", File(later.trashedPath).readText())
        assertEquals(p("b.txt"), env.trash.infoFor(later.trashedPath)!!.originalPath)
    }

    @Test
    fun dismissedPreparationCannotPublishAnotherQuestionOrDeleteAnything() {
        val target = p("A.txt")
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val real = env.resolver.vfsFor(target)
        val slow = object : Vfs by real {
            override fun stat(path: String): FileItem? {
                if (path == target) {
                    entered.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                    finished.countDown()
                }
                return real.stat(path)
            }
        }
        val browser = object : BrowserEnv by env {
            override val ops = FileOperations(VfsResolver { slow }, env.trash)
        }
        env.updateSettings { it.copy(confirmPermanentDelete = true) }
        vm = runBlocking(main) { WorkspaceViewModel(browser) }
        await("листинг") { ready(it) && "A.txt" in names(it) }
        try {
            act(WsAction.Delete(listOf(target)))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val waiting = await("проверка") { it.dialog is WsDialog.ConfirmDelete }.dialog as WsDialog.ConfirmDelete
            assertEquals(0, waiting.count)
            act(WsAction.ConfirmDeletion(waiting))
            act(WsAction.DismissDialog)
            act(WsAction.ShowDialog(WsDialog.ViewOptions))
        } finally {
            resume.countDown()
        }
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        await("выбранный диалог сохранён") { it.dialog == WsDialog.ViewOptions }
        assertEquals("a", File(target).readText())
    }

    private fun viewerTrash(path: String) = runBlocking(main) {
        val result = CompletableDeferred<Boolean>()
        vm.trashFromViewer(path) { result.complete(it) }
        withTimeout(5000) { result.await() }
    }

    @Test
    fun `viewer reports success only after moving to trash and supports undo`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        assertTrue(viewerTrash(p("A.txt")))
        assertFalse(File(p("A.txt")).exists())
        await("удалено") { ready(it) && it.undoLabel != null && "A.txt" !in names(it) }
        act(WsAction.Undo)
        await("возврат из корзины") { ready(it) && "A.txt" in names(it) }
        assertEquals("a", File(p("A.txt")).readText())
    }

    @Test
    fun `unavailable or disabled trash cannot delete a file from viewer`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        val outside = tmp.newFile("outside.jpg").apply { writeText("photo") }
        assertFalse(viewerTrash(outside.path))
        assertEquals("photo", outside.readText())
        env.updateSettings { it.copy(useTrash = false, confirmPermanentDelete = false) }
        assertFalse(viewerTrash(p("A.txt")))
        assertEquals("a", File(p("A.txt")).readText())
    }

    @Test
    fun `trash shows the item in the trash and undo restores it`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.Trash(listOf(p("A.txt"))))
        await("удалено") { ready(it) && "A.txt" !in names(it) && it.undoLabel != null }
        act(WsAction.Open(Location.Trash))
        val trash = await("корзина") { it.activePane.location == Location.Trash && ready(it) && names(it).isNotEmpty() }
        assertEquals(p("A.txt"), trash.activePane.items!!.single().trash!!.originalPath)
        act(WsAction.Undo)
        await("восстановлено") { it.activePane.location == Location.Trash && ready(it) && names(it).isEmpty() }
        assertEquals("a", File(root, "A.txt").readText())
    }

    @Test
    fun `search opens results and closing returns to the folder`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.OpenSearch)
        act(WsAction.UpdateSearch(SearchQuery("report"), SearchScope.HERE))
        val found = await("найдено") { it.activePane.location is Location.Search && ready(it) && names(it).isNotEmpty() }
        assertEquals(listOf("report.txt"), names(found))
        act(WsAction.CloseSearch)
        await("назад к папке") { (it.activePane.location as? Location.Folder)?.path == root.path && it.search == null }
    }

    @Test
    fun `back clears selection and closes filters before leaving search`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.OpenSearch)
        act(WsAction.ToggleSearchFilters)
        act(WsAction.UpdateSearch(SearchQuery("report"), SearchScope.HERE))
        val found = await("найдено") { it.activePane.location is Location.Search && ready(it) && names(it).isNotEmpty() }
        act(WsAction.Tap(found.activePane.id, item("report.txt")))
        await("выделение") { it.activePane.selected.isNotEmpty() }
        assertTrue(runBlocking(main) { vm.handleBack() })
        await("фильтры остаются") { it.activePane.selected.isEmpty() && it.search?.showFilters == true }
        assertTrue(runBlocking(main) { vm.handleBack() })
        await("результаты остаются") { it.search?.showFilters == false && names(it) == listOf("report.txt") }
        assertTrue(runBlocking(main) { vm.handleBack() })
        await("исходная папка") { (it.activePane.location as? Location.Folder)?.path == root.path && it.search == null }
    }

    @Test
    fun `include hidden belongs to the search and never changes the folder preference`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        val search = Location.Search(root.path, SearchQuery("hidden", includeHidden = true))
        act(WsAction.Open(search))
        val found = await("скрытые в поиске") { it.activePane.location == search && ready(it) }
        assertEquals(listOf(".hidden"), names(found))
        assertEquals(0, found.activePane.hidden)
        assertFalse(found.prefs.showHidden)
        act(WsAction.Back)
        val back = await("назад из поиска") { it.activePane.location == Location.Folder(root.path) && ready(it) }
        assertFalse(".hidden" in names(back))
    }

    @Test
    fun `the exact search limit is a complete list and a larger result is indicated`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        for (size in listOf(1999, 2000, 2001)) {
            env.searchHits = List(size) { FileItem("/a/$it", "$it", false, 1, 0) }
            val search = Location.Search(root.path, SearchQuery("поиск $size"))
            act(WsAction.Open(search))
            val found = await("граница поиска $size") { it.activePane.location == search && ready(it) }.activePane
            assertEquals(size.coerceAtMost(2000), found.items!!.size)
            assertEquals(size > 2000, found.truncated)
            assertEquals(found.items.size, found.total)
        }
    }

    @Test
    fun `a filter action is bound to the pane which rendered it`() {
        val first = await("листинг") { ready(it) && names(it).isNotEmpty() }.activePane.id
        act(WsAction.ToggleSplit)
        val second = await("две панели") { it.split && it.panes.values.all { p -> p.items != null } }.activeTab.panes.last()
        act(WsAction.SetFilter("отсутствует", first))
        await("пустой список слева") { it.activePane.id == first && names(it).isEmpty() }
        act(WsAction.SetFilter("b.txt", second))
        await("фильтр справа") { it.activePane.id == second && names(it) == listOf("b.txt") }
        act(WsAction.SetFilter(null, first))
        val ui = await("сброс слева") { it.activePane.id == first && "A.txt" in names(it) }
        assertEquals("b.txt", ui.panes.getValue(second).filter)
        assertEquals(listOf("b.txt"), ui.panes.getValue(second).items!!.map { it.name })
        act(WsAction.SetFilter("не применять", -1L))
        act(WsAction.FocusPane(second))
        val after = await("повторный выбор правой панели") { it.activePane.id == second }
        assertEquals(null, after.panes.getValue(first).filter)
    }

    @Test
    fun `a missing item cannot silently reduce the total in a properties request`() {
        await("листинг") { ready(it) && "A.txt" in names(it) }
        act(WsAction.ShowProperties(listOf(p("A.txt"), p("нет"))))
        val event = runBlocking { withTimeout(5_000) { vm.events.first { it is WsEvent.Snack } } }
        assertTrue("Не все выбранные объекты доступны" in (event as WsEvent.Snack).text)
        assertEquals(null, vm.state.value.dialog)
    }

    @Test
    fun `a failed storage analysis leaves a usable properties dialog with no fictional size`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.ShowProperties(listOf(p("Docs"))))
        val ui = await("ошибка анализа папки") { (it.dialog as? WsDialog.Properties)?.ui?.computing == false }
        val props = (ui.dialog as WsDialog.Properties).ui
        assertEquals("Docs", props.title)
        assertEquals(null, props.sizeBytes)
        assertFalse(props.sizeError.isNullOrBlank())
    }

    @Test
    fun `properties stop at foreign paths and keep an unknown remote size unknown`() = runBlocking {
        val folder = FileItem("/сетевой", "сетевой", true, 0, 0)
        val file = FileItem("/сетевой/а", "а", false, 0, 0, sizeKnown = false)
        val local = LocalVfs()
        for (invalid in listOf(true, false)) {
            val remote = object : Vfs by local {
                override fun localFile(path: String): File? = null
                override fun list(path: String): List<FileItem> {
                    assertEquals(folder.path, path)
                    return if (invalid) listOf(folder.copy(path = "/чужой", name = "чужой")) else listOf(file)
                }
            }
            val browser = object : BrowserEnv by env { override val resolver = VfsResolver { remote } }
            val items = listOf(folder)
            val result = runCatching { Properties.compute(items, Properties.base(items), browser) {} }
            if (invalid) {
                assertTrue(result.exceptionOrNull() is java.io.IOException)
            } else {
                val props = result.getOrThrow()
                assertFalse(props.computing)
                assertEquals(1L, props.files)
                assertEquals(null, props.sizeBytes)
            }
        }
    }

    @Test
    fun `a checksum is returned only for the complete unchanged file`() = runBlocking {
        val local = LocalVfs()
        for (kind in listOf("short", "long", "changed", "stalled", "unknown", "ok")) {
            val src = tmp.newFile().apply { writeText("data") }
            val file = local.stat(src.path)!!.let { if (kind == "unknown") it.copy(sizeKnown = false, sizeBytes = 0) else it }
            val v = object : Vfs by local {
                override fun stat(path: String) = if (kind == "unknown") file else local.stat(path)
                override fun openRead(path: String): java.io.InputStream {
                    if (kind == "changed") src.writeText("longer")
                    val data = when (kind) {
                        "short" -> "dat"
                        "long" -> "data!"
                        else -> "data"
                    }
                    return object : java.io.ByteArrayInputStream(data.toByteArray()) {
                        private var first = true
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            if (first && kind == "stalled") {
                                first = false
                                return 0
                            }
                            return super.read(b, off, len)
                        }
                    }
                }
            }
            val browser = object : BrowserEnv by env { override val resolver = VfsResolver { v } }
            val progress = mutableListOf<Float>()
            val result = runCatching { Properties.checksums(file, browser) { progress += it } }
            assertTrue(progress.all { it in 0f..1f })
            if (kind in listOf("ok", "unknown")) {
                assertEquals(3, result.getOrThrow().size)
            } else {
                assertTrue(kind, result.exceptionOrNull() is java.io.IOException)
                assertFalse(1f in progress)
            }
        }
    }

    @Test
    fun `split view copies to the other pane`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.ToggleSplit)
        val split = await("две панели") { it.split }
        val second = split.activeTab.panes.last()
        act(WsAction.FocusPane(second))
        act(WsAction.Open(Location.Folder(p("Music"))))
        await("вторая в Music") { it.activeTab.activePane == second && (it.activePane.location as? Location.Folder)?.path == p("Music") && ready(it) }
        val first = split.activeTab.panes.first()
        act(WsAction.FocusPane(first))
        act(WsAction.Tap(first, vm.state.value.panes.getValue(first).items!!.first { it.name == "A.txt" }))
        act(WsAction.ToOtherPane(move = false))
        await("скопировано во вторую") { ui -> ui.panes[second]?.items.orEmpty().any { it.name == "A.txt" } }
        assertTrue(File(root, "Music/A.txt").exists())
    }

    @Test
    fun `rename selects the new name and can be undone`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.Rename(p("b.txt"), "c.txt"))
        val renamed = await("переименовано") { "c.txt" in names(it) && p("c.txt") in it.activePane.selected }
        assertEquals(setOf(p("c.txt")), renamed.activePane.selected)
        act(WsAction.Undo)
        await("имя вернулось") { "b.txt" in names(it) && "c.txt" !in names(it) }
    }

    @Test
    fun `archives open as folders`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        runBlocking {
            env.archives.compress(listOf(p("Docs")), p("docs.zip"), ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, app.glassfm.core.fs.SilentControl())
        }
        act(WsAction.Refresh)
        await("архив в списке") { "docs.zip" in names(it) }
        act(WsAction.DoubleTap(vm.state.value.activePane.id, item("docs.zip")))
        val inside = await("внутри архива") { it.activePane.location is Location.Archive && ready(it) && names(it).isNotEmpty() }
        assertEquals(listOf("Docs"), names(inside))
        act(WsAction.DoubleTap(inside.activePane.id, item("Docs")))
        await("папка архива") { names(it) == listOf("report.txt") }
        act(WsAction.Up)
        await("корень архива") { names(it) == listOf("Docs") }
    }

    @Test
    fun `sharing an archive keeps the chosen order and opens a prepared copy read only`() {
        val archive = p("файлы.zip")
        runBlocking {
            env.archives.compress(listOf(p("A.txt"), p("b.txt"), p("Docs")), archive, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, app.glassfm.core.fs.SilentControl())
        }
        act(WsAction.Open(Location.Archive(archive)))
        val state = await("файлы архива") { ready(it) && it.activePane.location == Location.Archive(archive) }
        val a = item("A.txt")
        val b = item("b.txt")
        act(WsAction.Share(listOf(b.path, item("Docs").path, a.path, b.path)))
        val shared = runBlocking { withTimeout(5_000) { vm.events.first() } } as WsEvent.Share
        assertEquals(listOf("b", "a"), shared.paths.map { File(it).readText() })
        act(WsAction.DoubleTap(state.activePane.id, a))
        val opened = runBlocking { withTimeout(5_000) { vm.events.first() } } as WsEvent.OpenFile
        assertTrue(opened.readOnly)
        assertEquals("a", File(opened.path).readText())
    }

    @Test
    fun `sharing a missing archive or stale row reports the failure and leaves the workspace usable`() {
        val archive = p("файлы.zip")
        runBlocking {
            env.archives.compress(listOf(p("A.txt"), p("b.txt")), archive, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, app.glassfm.core.fs.SilentControl())
        }
        act(WsAction.Open(Location.Archive(archive)))
        await("записи архива") { ready(it) && it.activePane.location == Location.Archive(archive) }
        val a = item("A.txt").path
        val b = item("b.txt").path
        act(WsAction.Share(listOf(b, "другой.zip!/файл")))
        assertTrue(runBlocking { withTimeout(5_000) { vm.events.first() } } is WsEvent.Snack)
        assertTrue(File(archive).delete())
        act(WsAction.Share(listOf(a, b)))
        val error = runBlocking { withTimeout(5_000) { vm.events.first() } }
        assertTrue(error is WsEvent.Snack && "Не удалось подготовить" in error.text)
        act(WsAction.Back)
        await("возврат после ошибки") { ready(it) && it.activePane.location == Location.Folder(root.path) }
    }

    @Test
    fun `a password retry shares the same entries once and ignores a different archive`() {
        val archive = p("файлы.zip")
        runBlocking {
            env.archives.compress(listOf(p("A.txt"), p("b.txt")), archive, ArchiveFormat.ZIP, CompressionLevel.NORMAL, "пример", app.glassfm.core.fs.SilentControl())
        }
        env.archives.rememberPassword(archive, "ошибка")
        act(WsAction.Open(Location.Archive(archive)))
        await("открытое оглавление") { ready(it) && it.activePane.location == Location.Archive(archive) }
        val paths = listOf(item("b.txt").path, item("A.txt").path)
        act(WsAction.Share(paths))
        val prompt = await("пароль для отправки") { it.dialog is WsDialog.ArchivePassword }
        assertEquals(paths, (prompt.dialog as WsDialog.ArchivePassword).shareAfter)
        act(WsAction.ArchivePassword(p("другой.zip"), "пример"))
        act(WsAction.ArchivePassword(archive, "пример"))
        act(WsAction.ArchivePassword(archive, "пример"))
        val shared = runBlocking { withTimeout(5_000) { vm.events.first() } } as WsEvent.Share
        assertEquals(listOf("b", "a"), shared.paths.map { File(it).readText() })
        act(WsAction.RequestStorageAccess)
        assertEquals(WsEvent.RequestStorageAccess, runBlocking { withTimeout(5_000) { vm.events.first() } })
    }

    @Test
    fun `new folder appears selected`() {
        await("листинг") { ready(it) && names(it).isNotEmpty() }
        act(WsAction.Create(folder = true, name = "Новая папка"))
        val ui = await("создана") { "Новая папка" in names(it) && p("Новая папка") in it.activePane.selected }
        assertTrue(File(root, "Новая папка").isDirectory)
        assertEquals("Отменить создание папки", ui.undoLabel)
    }

    // ------------------------------------------------------------------ поиск в сети

    private val nas = app.glassfm.core.model.FoundServer(
        "192.168.1.20", "DiskStation",
        listOf(app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.SMB, 445)),
    )
    private val termux = app.glassfm.core.model.FoundServer(
        "192.168.1.37", null,
        listOf(app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.SFTP, 8022, "OpenSSH 10.5")), isSelf = true,
    )

    private fun discover(ui: WorkspaceUi) = (ui.dialog as? WsDialog.Discover)?.ui

    @Test
    fun `found servers are listed and connecting prefills the dialog`() {
        val more = nas.copy(services = nas.services + app.glassfm.core.model.FoundService(app.glassfm.core.model.Protocol.SFTP, 22))
        env.lan = Discovery(
            "Wi-Fi · 192.168.1.0/24",
            kotlinx.coroutines.flow.flowOf(
                app.glassfm.core.model.DiscoveryEvent.Found(nas),
                app.glassfm.core.model.DiscoveryEvent.Progress(0.5f),
                app.glassfm.core.model.DiscoveryEvent.Found(termux),
                app.glassfm.core.model.DiscoveryEvent.Found(more),
            ),
        )
        act(WsAction.DiscoverServers)
        val done = discover(await("поиск закончен") { discover(it)?.scanning == false })!!
        assertEquals("тот же адрес дополнен, а не повторён; порядок — как нашлись", listOf(more, termux), done.found)
        assertEquals("Wi-Fi · 192.168.1.0/24", done.network)
        assertEquals(1f, done.progress)

        act(WsAction.ConnectFound(termux, termux.services.single()))
        val edit = await("диалог подключения") { it.dialog is WsDialog.ServerEdit }.dialog as WsDialog.ServerEdit
        assertEquals(null, edit.server)
        val draft = edit.draft!!
        assertEquals(app.glassfm.core.model.Protocol.SFTP, draft.protocol)
        assertEquals("192.168.1.37", draft.host)
        assertEquals(8022, draft.port)
        assertEquals("Этот телефон", draft.label)
    }

    @Test
    fun `without a local network the user is asked to join wifi`() {
        env.lan = null
        act(WsAction.DiscoverServers)
        val ui = discover(await("сообщение") { discover(it)?.error != null })!!
        assertFalse(ui.scanning)
        assertTrue(ui.error!!.contains("Wi-Fi"))
    }

    @Test
    fun `discovery waits for the local network permission`() {
        env.localNetworkAllowed.value = false
        env.lan = Discovery("Wi-Fi · 10.0.0.0/24", kotlinx.coroutines.flow.flowOf(app.glassfm.core.model.DiscoveryEvent.Found(nas)))
        val event = kotlinx.coroutines.CompletableDeferred<WsEvent>()
        val listener = appScope.launch { event.complete(vm.events.first { it is WsEvent.RequestLocalNetwork }) }
        act(WsAction.DiscoverServers)
        await("ждёт разрешения") { discover(it)?.needsPermission == true }
        runBlocking { withTimeout(5000) { event.await() } }
        listener.cancel()
        env.localNetworkAllowed.value = true
        val ui = discover(await("нашёл после разрешения") { discover(it)?.found?.isNotEmpty() == true })!!
        assertEquals(listOf(nas), ui.found)
        assertFalse(ui.needsPermission)
    }

    @Test
    fun lateShareListCannotReplaceAnotherConnectionDialog() {
        val draft = nas.services.single().draft(nas)
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        env.shares = {
            entered.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            listOf(app.glassfm.core.model.SmbShare("Старый список"))
        }
        await("готово") { ready(it) }
        act(WsAction.AddServer)
        val task = runBlocking(main) {
            val parent = vm.viewModelScope.coroutineContext.job
            val earlier = parent.children.toSet()
            vm.onAction(WsAction.LoadShares(draft))
            parent.children.single { it !in earlier }
        }
        val next = WsDialog.ServerEdit(draft.copy(host = "other.local"))
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            act(WsAction.ShowDialog(next))
            await("другой сервер") { it.dialog == next }
        } finally {
            resume.countDown()
        }
        runBlocking { withTimeout(5000) { task.join() } }
        assertEquals(next, vm.state.value.dialog)
    }

    @Test
    fun `smb shares are loaded into the dialog`() {
        val draft = nas.services.single().draft(nas).copy(user = "ivan", password = "pw")
        var asked: app.glassfm.core.model.RemoteServer? = null
        env.shares = { s ->
            asked = s
            listOf(app.glassfm.core.model.SmbShare("Public"), app.glassfm.core.model.SmbShare("Фото"))
        }
        act(WsAction.ConnectFound(nas, nas.services.single()))
        act(WsAction.LoadShares(draft))
        val shares = (await("папки") { (it.dialog as? WsDialog.ServerEdit)?.shares is SharesUi.Loaded }.dialog as WsDialog.ServerEdit).shares as SharesUi.Loaded
        assertEquals(listOf("Public", "Фото"), shares.shares.map { it.name })
        assertEquals("с именем и паролем из диалога", "ivan", asked!!.user)

        env.shares = { throw java.io.IOException("Сервер не показывает список общих папок этому пользователю") }
        act(WsAction.LoadShares(draft))
        val failed = (await("ошибка") { (it.dialog as? WsDialog.ServerEdit)?.shares is SharesUi.Failed }.dialog as WsDialog.ServerEdit).shares as SharesUi.Failed
        assertTrue(failed.message.contains("не показывает"))
    }
}
