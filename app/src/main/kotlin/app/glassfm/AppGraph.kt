package app.glassfm

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import app.glassfm.core.archive.ArchiveOperations
import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OperationQueue
import app.glassfm.core.fs.StorageAnalyzer
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.Volumes
import app.glassfm.core.media.AndroidVolumes
import app.glassfm.core.media.FileObserverWatcher
import app.glassfm.core.media.MediaDetailsReader
import app.glassfm.core.media.MediaStoreLibrary
import app.glassfm.core.media.ThumbnailLoader
import app.glassfm.core.fs.MediaDetails
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.SavedTabs
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.network.NetworkFileSystems
import app.glassfm.core.network.discovery.LanDiscovery
import app.glassfm.core.network.discovery.LocalNetwork
import app.glassfm.core.nativebridge.HybridStorageAnalyzer
import app.glassfm.core.nativebridge.NativeLister
import app.glassfm.core.nativebridge.NativeRarBackend
import app.glassfm.core.shizuku.PrivilegedVfs
import app.glassfm.core.shizuku.ShizukuInteractor
import app.glassfm.feature.browser.BrowserEnv
import app.glassfm.feature.browser.Discovery
import app.glassfm.feature.browser.PlacesUi
import app.glassfm.feature.viewer.ViewerEnv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Ручной DI: достаточно для проекта такого размера, без Hilt/kapt (важно для сборки на телефоне). */
class AppGraph(val context: Context) {
    /** Область приложения: операции переживают экраны, повороты и уход в фон. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings = SettingsStore(context, appScope)
    val shizuku = ShizukuInteractor(context)
    val volumes = AndroidVolumes(context)

    val local = LocalVfs(
        lister = NativeLister(),
        trashRootFor = Volumes::rootOf,
    )
    val privileged = PrivilegedVfs(shizuku)
    val servers = ServerStore(context, appScope)
    val network = NetworkFileSystems({ servers.servers.value }, File(context.filesDir, "known_hosts"))
    // Сюда можно сохранять и без системного доступа ко всему тому, в том числе из сети.
    val appFolder = (context.getExternalFilesDir(null) ?: context.getDir("workspace", Context.MODE_PRIVATE)).absolutePath
    val homePath: String = Environment.getExternalStorageDirectory().absolutePath
    val resolver = RoutingResolver(
        local, privileged, shizuku, network, context.applicationInfo.dataDir, appFolder, homePath,
        journalDirectory = File(context.noBackupFilesDir, "operation-journal"),
    )

    val places: PlacesRepository by lazy { PlacesRepository(volumes, settings.settings, shizuku, servers.servers, { trash }, appScope) }
    val trash = TrashStore(resolver, roots = { places.current.map { it.path }.ifEmpty { listOf(homePath) } })
    val ops = FileOperations(resolver, trash, verify = { settings.settings.value.verifyCopies })
    val archives = ArchiveOperations(resolver, File(context.cacheDir, "archives"), NativeRarBackend())
    val queue = OperationQueue(appScope, journal = resolver.journal, sequential = { settings.settings.value.sequentialOps })
    private val native = HybridStorageAnalyzer()

    /** Поиск в сетевых папках — обходом через подключение; анализ места — только локально. */
    val analyzer: StorageAnalyzer = object : StorageAnalyzer {
        override suspend fun analyze(root: String, topFiles: Int) =
            if (Paths.isRemote(root)) throw java.io.IOException("Анализ места — только для памяти устройства и карт") else native.analyze(root, topFiles)

        override suspend fun search(root: String, query: SearchQuery, limit: Int) =
            if (Paths.isRemote(root)) network.search(root, query, limit) else native.search(root, query, limit)
    }
    val media = MediaStoreLibrary(context, local)
    val details = MediaDetailsReader(context)
    val thumbnails = ThumbnailLoader(context, resolver::needsPrivileges)
    val watcher = FileObserverWatcher(thumbnails::onChange)
    val opener = FileOpener(context, resolver, archives)

    /** Встроенный просмотр: копии файлов из сети и архивов, сведения о файле, можно ли в корзину. */
    val viewerEnv: ViewerEnv = object : ViewerEnv {
        override suspend fun localFile(path: String, progress: (Float) -> Unit): String = opener.localFile(path, progress).path

        override suspend fun stat(path: String): FileItem? = withContext(Dispatchers.IO) {
            val inArchive = ArchivePaths.split(path)
            if (inArchive != null) {
                archives.list(inArchive.first, inArchive.second.substringBeforeLast('/', "")).firstOrNull { it.path == path }
            } else {
                resolver.vfsFor(path).stat(path)
            }
        }

        override val details: MediaDetails = this@AppGraph.details

        override fun canTrash(path: String): Boolean =
            !Paths.isRemote(path) && ArchivePaths.split(path) == null && settings.settings.value.useTrash && Volumes.rootOf(path) != null
    }
    val importer = Importer(context, ops)

    /**
     * Android 17+ пускает приложения в локальную сеть (NAS, компьютеры, роутер) только с
     * разрешением ACCESS_LOCAL_NETWORK («Устройства поблизости»). Проверяется заново при
     * возврате в приложение: его могли выдать или отозвать в настройках.
     */
    val localNetwork = MutableStateFlow(localNetworkGranted())

    fun refreshLocalNetwork() {
        localNetwork.value = localNetworkGranted()
    }

    private fun localNetworkGranted(): Boolean =
        Build.VERSION.SDK_INT < LOCAL_NETWORK_SDK || ContextCompat.checkSelfPermission(context, LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    val browserEnv: BrowserEnv = object : BrowserEnv {
        override val resolver = this@AppGraph.resolver
        override val ops = this@AppGraph.ops
        override val archives = this@AppGraph.archives
        override val queue = this@AppGraph.queue
        override val analyzer = this@AppGraph.analyzer
        override val trash = this@AppGraph.trash
        override val media = this@AppGraph.media
        override val details = this@AppGraph.details
        override val watcher = this@AppGraph.watcher
        override val settings: StateFlow<AppSettings> = this@AppGraph.settings.settings
        override fun updateSettings(transform: (AppSettings) -> AppSettings) = this@AppGraph.settings.update(transform)
        override val places: StateFlow<PlacesUi> get() = this@AppGraph.places.state
        override fun refreshPlaces() = this@AppGraph.places.refresh()
        override fun space(path: String): Pair<Long, Long>? = volumes.spaceOf(path)
        override fun savedTabs(): SavedTabs? = this@AppGraph.settings.savedTabs()
        override fun saveTabs(tabs: SavedTabs) = this@AppGraph.settings.saveTabs(tabs)
        override val homePath = this@AppGraph.homePath
        override fun needsShizuku(path: String) = resolver.needsPrivileges(path) && !shizuku.isReady

        override fun saveServer(server: RemoteServer) {
            network.disconnect(server.id)
            servers.save(server)
        }

        override fun deleteServer(id: String) {
            network.disconnect(id)
            // Ключ сервера забывается в фоне: это запись файла, и её сбой не должен ронять приложение.
            servers.servers.value.firstOrNull { it.id == id }?.let { server ->
                appScope.launch(Dispatchers.IO) { runCatching { network.forgetHostKey(server) } }
            }
            servers.delete(id)
        }

        override fun discover(): Discovery? {
            val net = LocalNetwork.detect().firstOrNull() ?: return null
            val name = net.interfaceName
            val kind = when {
                name.startsWith("wlan") -> "Wi-Fi"
                name.startsWith("eth") -> "Ethernet"
                name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap") -> "Точка доступа"
                name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("ncm") -> "USB-модем"
                else -> name
            }
            return Discovery("$kind · ${net.subnet}", LanDiscovery().scan(net))
        }

        override val localNetworkAllowed: StateFlow<Boolean> = this@AppGraph.localNetwork

        override suspend fun smbShares(server: RemoteServer) = withContext(Dispatchers.IO) { network.smbShares(server) }
    }

    companion object {
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        const val LOCAL_NETWORK_SDK = 37
    }
}
