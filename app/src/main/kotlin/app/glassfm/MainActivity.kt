package app.glassfm

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.glassfm.core.designsystem.GlassBackground
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassTheme
import app.glassfm.core.designsystem.LocalKeyRepeat
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.LocalThumbnails
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.fs.OpKind
import app.glassfm.core.model.Location
import app.glassfm.core.model.Paths
import app.glassfm.core.model.ThemeMode
import app.glassfm.core.model.objectsLabel
import app.glassfm.core.nativebridge.NativeBridge
import app.glassfm.core.shizuku.ShizukuInteractor
import app.glassfm.feature.analytics.AnalyticsAction
import app.glassfm.feature.analytics.AnalyticsScreen
import app.glassfm.feature.analytics.AnalyticsViewModel
import app.glassfm.feature.browser.IncomingShare
import app.glassfm.feature.browser.PickRequest
import app.glassfm.feature.browser.WorkspaceRoute
import app.glassfm.feature.browser.WorkspaceStart
import app.glassfm.feature.browser.WorkspaceViewModel
import app.glassfm.feature.browser.WsAction
import app.glassfm.feature.browser.WsEvent
import app.glassfm.feature.editor.EditorAction
import app.glassfm.feature.editor.EditorEvent
import app.glassfm.feature.editor.EditorScreen
import app.glassfm.feature.editor.EditorViewModel
import app.glassfm.feature.settings.SettingsInfo
import app.glassfm.feature.settings.SettingsScreen
import app.glassfm.feature.viewer.ViewerEvent
import app.glassfm.feature.viewer.ViewerItem
import app.glassfm.feature.viewer.ViewerViewModel
import app.glassfm.feature.viewer.android.ViewerRoute
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/** Хранилища моделей для экранов поверх обозревателя: закрыли экран — модель ушла. */
class EntryStores : ViewModel() {
    private val stores = HashMap<String, ViewModelStore>()

    /** Что листает просмотр (список и с какого начать): в строку стека экранов не помещается. */
    val viewerArgs = HashMap<String, Pair<List<String>, Int>>()

    fun owner(key: String): ViewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = stores.getOrPut(key) { ViewModelStore() }
    }

    fun clear(key: String) {
        stores.remove(key)?.clear()
        viewerArgs.remove(key)
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
    }
}

class MainActivity : ComponentActivity() {
    private val graph get() = (application as GlassFmApp).graph
    private val newIntents = MutableSharedFlow<Intent>(extraBufferCapacity = 4)
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private var localNetworkAskedAt = 0L
    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        graph.refreshLocalNetwork()
        // Ответ пришёл мгновенно — системный вопрос не показывался (отказано «навсегда»): только настройки.
        if (!granted && android.os.SystemClock.uptimeMillis() - localNetworkAskedAt < 400) {
            toast("Разрешите Glass FM «Устройства поблизости» — без этого компьютеры и NAS в сети не видны")
            runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
        }
    }
    private var incomingUris: List<Uri> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val start = startFrom(intent)
        // ТВ (leanback): управляют пультом — фокус сам встаёт на список, «Места» — панелью.
        val remote = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        setContent {
            val theme by graph.settings.settings.collectAsState()
            val dark = when (theme.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }
            // Значки строки состояния и навигации — под тему: светлые на тёмной, тёмные на светлой.
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if (dark) 0xFF071820.toInt() else 0xFFEEF3F8.toInt()))
            }
            GlassTheme(dark) {
                CompositionLocalProvider(
                    LocalThumbnails provides graph.thumbnails,
                    LocalRemoteNav provides remote,
                    LocalKeyRepeat provides { it.nativeKeyEvent.repeatCount },
                ) {
                    GlassBackground { AppRoot(start) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        newIntents.tryEmit(intent)
    }

    override fun onResume() {
        super.onResume()
        graph.shizuku.refresh()
        graph.places.refresh()
        graph.refreshLocalNetwork()
    }

    /** С чем нас открыли: ярлык папки, выбор файла для другого приложения, присланные файлы. */
    private fun startFrom(intent: Intent?): WorkspaceStart {
        intent ?: return WorkspaceStart()
        return when (intent.action) {
            Intent.ACTION_GET_CONTENT, Intent.ACTION_PICK ->
                WorkspaceStart(pick = PickRequest(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false), intent.type))
            Intent.ACTION_SEND -> {
                incomingUris = listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                if (incomingUris.isEmpty()) WorkspaceStart() else WorkspaceStart(incoming = IncomingShare(graph.importer.names(incomingUris)))
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                incomingUris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                if (incomingUris.isEmpty()) WorkspaceStart() else WorkspaceStart(incoming = IncomingShare(graph.importer.names(incomingUris)))
            }
            else -> WorkspaceStart(location = locationFrom(intent))
        }
    }

    private fun locationFrom(intent: Intent): Location? {
        val path = intent.getStringExtra(EXTRA_PATH)
            ?: intent.data?.takeIf { it.scheme == "file" }?.path
            ?: return null
        return Location.Folder(Paths.normalize(path, graph.homePath))
    }

    @Composable
    private fun AppRoot(start: WorkspaceStart) {
        var granted by remember { mutableStateOf(Environment.isExternalStorageManager()) }
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = Environment.isExternalStorageManager() }
            owner.lifecycle.addObserver(obs)
            onDispose { owner.lifecycle.removeObserver(obs) }
        }
        if (!granted) {
            Box(Modifier.fillMaxSize().systemBarsPadding()) {
                PermissionScreen(onRecheck = { granted = Environment.isExternalStorageManager() })
            }
        } else {
            Screens(start)
        }
    }

    @Composable
    private fun Screens(start: WorkspaceStart) {
        val workspace: WorkspaceViewModel = viewModel(factory = viewModelFactory { initializer { WorkspaceViewModel(graph.browserEnv, start) } })
        val stores: EntryStores = viewModel()
        var stack by rememberSaveable { mutableStateOf(listOf("browser")) }
        var counter by rememberSaveable { mutableStateOf(0) }
        fun push(entry: String) {
            counter++
            stack = stack + "$entry#$counter"
        }
        fun openViewer(paths: List<String>, index: Int) {
            val start = paths.getOrNull(index) ?: return
            counter++
            val key = "viewer:$start#$counter"
            stores.viewerArgs[key] = paths to index
            stack = stack + key
        }
        fun pop() {
            if (stack.size > 1) {
                stores.clear(stack.last())
                stack = stack.dropLast(1)
            }
        }
        fun toBrowser() {
            stack.drop(1).forEach(stores::clear)
            stack = listOf("browser")
        }

        LaunchedEffect(workspace) {
            newIntents.collect { i ->
                locationFrom(i)?.let { loc ->
                    toBrowser()
                    workspace.onAction(WsAction.Open(loc, newTab = true))
                }
            }
        }

        val top = stack.last()
        val kind = top.substringBefore(':').substringBefore('#')
        val arg = top.substringAfter(':', "").substringBeforeLast('#')
        if (kind == "viewer") {
            // Просмотр — во весь экран, под системными полосами: отступы он делает себе сам.
            CompositionLocalProvider(LocalViewModelStoreOwner provides stores.owner(top)) {
                ViewerEntry(arg, stores.viewerArgs[top], ::pop, onShowInFolder = { path ->
                    toBrowser()
                    workspace.onAction(WsAction.ShowInFolder(path))
                }) { path -> workspace.onAction(WsAction.Trash(listOf(path))) }
            }
        } else if (kind == "browser") {
            Box(Modifier.fillMaxSize().systemBarsPadding()) {
                WorkspaceRoute(workspace) { e -> handle(e, workspace, ::push, ::openViewer) }
            }
        } else {
            CompositionLocalProvider(LocalViewModelStoreOwner provides stores.owner(top)) {
                Box(Modifier.fillMaxSize().systemBarsPadding()) {
                    when (kind) {
                        "analytics" -> AnalyticsEntry(arg, ::pop, { path -> toBrowser(); workspace.onAction(WsAction.Open(Location.Folder(path))) }) { path ->
                            toBrowser()
                            workspace.onAction(WsAction.ShowInFolder(path))
                        }
                        "editor" -> EditorEntry(arg, ::pop)
                        "settings" -> SettingsEntry(::pop)
                    }
                }
            }
        }
    }

    @Composable
    private fun ViewerEntry(start: String, args: Pair<List<String>, Int>?, onClose: () -> Unit, onShowInFolder: (String) -> Unit, onTrash: (String) -> Unit) {
        val vm: ViewerViewModel = viewModel(
            factory = viewModelFactory {
                initializer {
                    // Список потерялся (процесс перезапускали) — хотя бы сам файл.
                    val (paths, index) = args ?: (listOf(start) to 0)
                    val items = paths.mapNotNull(ViewerItem::of)
                    val from = paths.getOrNull(index)
                    ViewerViewModel(graph.viewerEnv, items, items.indexOfFirst { it.path == from }.coerceAtLeast(0))
                }
            },
        )
        ViewerRoute(vm) { e ->
            when (e) {
                ViewerEvent.Close -> onClose()
                is ViewerEvent.Share -> lifecycleScope.launch { graph.opener.share(listOf(e.path)) }
                is ViewerEvent.OpenWith -> lifecycleScope.launch { graph.opener.open(e.path, chooser = true) }
                is ViewerEvent.ShowInFolder -> onShowInFolder(e.path)
                is ViewerEvent.Trash -> onTrash(e.path)
                is ViewerEvent.Message -> Unit
            }
        }
    }

    private fun handle(e: WsEvent, workspace: WorkspaceViewModel, push: (String) -> Unit, openViewer: (List<String>, Int) -> Unit) {
        val opener = graph.opener
        when (e) {
            is WsEvent.OpenFile -> lifecycleScope.launch { opener.open(e.path, e.mime, e.chooser) }
            is WsEvent.Share -> lifecycleScope.launch { opener.share(e.paths) }
            is WsEvent.CopyText -> opener.copyText(e.text)
            is WsEvent.InstallApk -> lifecycleScope.launch { opener.installApk(e.path) }
            is WsEvent.PinShortcut -> opener.pinShortcut(e.path, e.label)
            is WsEvent.OpenEditor -> push("editor:${e.path}")
            is WsEvent.OpenViewer -> openViewer(e.paths, e.index)
            is WsEvent.OpenAnalytics -> push("analytics:${e.path}")
            WsEvent.OpenSettings -> push("settings")
            WsEvent.RequestShizuku -> requestShizuku()
            is WsEvent.Picked -> lifecycleScope.launch {
                try {
                    val uris = e.paths.map { opener.uriFor(it) }
                    val result = Intent().apply {
                        data = uris.first()
                        clipData = ClipData.newRawUri("", uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    setResult(RESULT_OK, result)
                    finish()
                } catch (x: Exception) {
                    opener.toast(x.message ?: "Не удалось выбрать файл")
                }
            }
            WsEvent.PickCancelled -> {
                setResult(RESULT_CANCELED)
                finish()
            }
            is WsEvent.SaveIncoming -> {
                val uris = incomingUris
                incomingUris = emptyList()
                graph.queue.start(OpKind.IMPORT, "Сохранение ${objectsLabel(uris.size.toLong())} в «${Paths.name(e.destDir)}»") { ctl ->
                    graph.importer.import(uris, e.destDir, ctl)
                }
                onOperationStarted()
            }
            WsEvent.IncomingCancelled -> finish()
            WsEvent.OperationStarted -> onOperationStarted()
            WsEvent.RequestLocalNetwork -> requestLocalNetwork()
            is WsEvent.Snack -> Unit
        }
    }

    /** Android 17+: разрешение на локальную сеть — когда оно впервые понадобилось (поиск, сервер в сети). */
    private fun requestLocalNetwork() {
        if (Build.VERSION.SDK_INT < AppGraph.LOCAL_NETWORK_SDK || graph.localNetwork.value) return
        localNetworkAskedAt = android.os.SystemClock.uptimeMillis()
        localNetworkPermission.launch(AppGraph.LOCAL_NETWORK)
    }

    /** Служба держит процесс, пока идёт операция; уведомления спрашиваем один раз. */
    private fun onOperationStarted() {
        OperationsService.start(this)
        if (Build.VERSION.SDK_INT >= 33 && !graph.settings.askedNotifications &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            graph.settings.markNotificationsAsked()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestShizuku() {
        when (graph.shizuku.status.value) {
            ShizukuInteractor.Status.PermissionRequired -> graph.shizuku.requestPermission()
            ShizukuInteractor.Status.Ready -> toast("Shizuku уже работает")
            ShizukuInteractor.Status.Unavailable -> {
                val launch = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                if (launch != null) {
                    toast("Запустите службу в Shizuku и вернитесь")
                    startActivity(launch)
                } else {
                    toast("Установите Shizuku и запустите его службу — тогда откроются Android/data и корень")
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, "https://shizuku.rikka.app/".toUri())) }
                }
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    @Composable
    private fun AnalyticsEntry(path: String, onClose: () -> Unit, onOpenFolder: (String) -> Unit, onShowFile: (String) -> Unit) {
        val vm: AnalyticsViewModel = viewModel(factory = viewModelFactory { initializer { AnalyticsViewModel(graph.analyzer, { graph.places.current }, path) } })
        val state by vm.state.collectAsStateWithLifecycle()
        BackHandler { if (!vm.back()) onClose() }
        AnalyticsScreen(state, { a ->
            when (a) {
                AnalyticsAction.Back -> if (!vm.back()) onClose()
                AnalyticsAction.Refresh -> vm.refresh()
                is AnalyticsAction.Drill -> vm.open(a.path)
                is AnalyticsAction.SelectVolume -> vm.selectVolume(a.path)
                is AnalyticsAction.OpenFolder -> onOpenFolder(a.path)
                is AnalyticsAction.ShowFile -> onShowFile(a.path)
            }
        })
    }

    @Composable
    private fun EditorEntry(path: String, onClose: () -> Unit) {
        val vm: EditorViewModel = viewModel(factory = viewModelFactory { initializer { EditorViewModel(graph.resolver, path) } })
        val state by vm.state.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(vm) {
            vm.events.collect {
                when (it) {
                    is EditorEvent.Message -> launch { snackbar.showSnackbar(it.text) }
                    EditorEvent.Close -> onClose()
                }
            }
        }
        BackHandler { vm.requestClose() }
        EditorScreen(state, vm.text, { a ->
            when (a) {
                EditorAction.Back -> vm.requestClose()
                EditorAction.Save -> vm.save()
                EditorAction.SaveAndClose -> vm.save(thenClose = true)
                EditorAction.Discard -> vm.discardAndClose()
                EditorAction.DismissAsk -> vm.dismissAsk()
                EditorAction.Overwrite -> vm.overwrite()
                EditorAction.ToggleWrap -> vm.toggleWrap()
                EditorAction.ToggleFind -> vm.toggleFind()
                is EditorAction.Find -> vm.setFind(a.query)
                is EditorAction.FindNext -> vm.findNext(a.backward)
            }
        }, snackbar)
    }

    @Composable
    private fun SettingsEntry(onClose: () -> Unit) {
        val settings by graph.settings.settings.collectAsStateWithLifecycle()
        val shizuku by graph.shizuku.status.collectAsStateWithLifecycle()
        BackHandler(onBack = onClose)
        val version = remember { runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?" }
        SettingsScreen(
            settings = settings,
            info = SettingsInfo(
                version = version,
                engine = if (NativeBridge.isLoaded) "Rust" else "Kotlin (библиотека ядра не загрузилась)",
                shizuku = when (shizuku) {
                    ShizukuInteractor.Status.Ready -> "Работает"
                    ShizukuInteractor.Status.PermissionRequired -> "Запущен, нужно разрешение"
                    ShizukuInteractor.Status.Unavailable -> "Не запущен"
                },
                shizukuActionable = shizuku != ShizukuInteractor.Status.Ready,
            ),
            onChange = graph.settings::update,
            onShizuku = ::requestShizuku,
            onBack = onClose,
        )
    }

    @Composable
    private fun PermissionScreen(onRecheck: () -> Unit) {
        // На Android TV экрана «Доступ ко всем файлам» нет — тогда объясняем, как выдать доступ через adb.
        var noSettings by rememberSaveable { mutableStateOf(false) }
        // Пульт ТВ: фокус сразу на кнопке, иначе её не нажать.
        val button = remember { FocusRequester() }
        if (LocalRemoteNav.current) LaunchedEffect(noSettings) { runCatching { button.requestFocus() } }
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.glass(RoundedCornerShape(28.dp), fill = 0.12f).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Нужен доступ ко всем файлам", fontWeight = FontWeight.Bold)
                Text(
                    if (noSettings) {
                        "На этом устройстве нет экрана выдачи доступа (так бывает на Android TV). Выдайте его с компьютера командой:"
                    } else {
                        "Без него проводник не сможет показать память устройства, SD-карту и флешки."
                    },
                    Modifier.padding(vertical = 12.dp),
                    color = GlassColors.TextMid,
                )
                if (noSettings) {
                    Text(
                        "adb shell appops set --uid $packageName MANAGE_EXTERNAL_STORAGE allow",
                        Modifier.padding(bottom = 12.dp),
                        fontFamily = FontFamily.Monospace,
                    )
                    Button(onRecheck, Modifier.focusRequester(button).focusRing(RoundedCornerShape(50))) { Text("Проверить снова") }
                } else {
                    Button({ noSettings = !openAllFilesSettings() }, Modifier.focusRequester(button).focusRing(RoundedCornerShape(50))) { Text("Открыть настройки") }
                }
            }
        }
    }

    /** Экран доступа ко всем файлам: сначала для приложения, затем общий список. false — такого экрана нет. */
    private fun openAllFilesSettings(): Boolean = listOf(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:$packageName".toUri()),
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
    ).any { runCatching { startActivity(it) }.isSuccess }

    companion object {
        const val EXTRA_PATH = "app.glassfm.extra.PATH"
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
