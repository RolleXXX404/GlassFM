package app.glassfm

import android.os.Environment
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.media.AndroidVolumes
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.StorageVolume
import app.glassfm.core.shizuku.ShizukuInteractor
import app.glassfm.feature.browser.Place
import app.glassfm.feature.browser.PlaceKind
import app.glassfm.feature.browser.PlacesUi
import app.glassfm.feature.browser.ShizukuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Содержимое панели «Места»: тома, стандартные папки, избранное, корзина, Shizuku. */
class PlacesRepository(
    private val volumes: AndroidVolumes,
    settings: StateFlow<AppSettings>,
    shizuku: ShizukuInteractor,
    servers: StateFlow<List<RemoteServer>>,
    private val trash: () -> TrashStore,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PlacesUi())
    val state: StateFlow<PlacesUi> = _state.asStateFlow()

    /** Последний известный список томов — для корзины и хлебных крошек. */
    @Volatile var current: List<StorageVolume> = emptyList()
        private set

    private var refreshJob: Job? = null

    init {
        current = runCatching { volumes.list() }.getOrDefault(emptyList())
        _state.update { it.copy(volumes = current, folders = folders(current)) }
        scope.launch {
            combine(settings.map { it.bookmarks }.distinctUntilChanged(), shizuku.status) { b, s -> b to s }.collect { (b, s) ->
                _state.update {
                    it.copy(
                        bookmarks = b,
                        shizuku = when (s) {
                            ShizukuInteractor.Status.Ready -> ShizukuState.READY
                            ShizukuInteractor.Status.PermissionRequired -> ShizukuState.NEEDS_PERMISSION
                            ShizukuInteractor.Status.Unavailable -> ShizukuState.UNAVAILABLE
                        },
                    )
                }
            }
        }
        scope.launch { servers.collect { list -> _state.update { it.copy(servers = list) } } }
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch(Dispatchers.IO) {
            val vols = runCatching { volumes.list() }.getOrDefault(current)
            current = vols
            // Частичный список без доступа ко всему тому нельзя использовать для уборки записей корзины.
            val trashCount = if (Environment.isExternalStorageManager()) {
                runCatching { trash().list().size }.getOrDefault(0)
            } else 0
            _state.update { it.copy(volumes = vols, folders = folders(vols), trashCount = trashCount) }
        }
    }

    private fun folders(vols: List<StorageVolume>): List<Place> {
        val primary = vols.firstOrNull { it.path.startsWith("/storage/emulated") }?.path
            ?: Environment.getExternalStorageDirectory().path
        val camera = File(primary, "DCIM/Camera").takeIf { it.isDirectory } ?: File(primary, Environment.DIRECTORY_DCIM)
        return listOf(
            Place("Загрузки", "$primary/${Environment.DIRECTORY_DOWNLOADS}", PlaceKind.DOWNLOAD),
            Place("Камера", camera.path, PlaceKind.CAMERA),
            Place("Изображения", "$primary/${Environment.DIRECTORY_PICTURES}", PlaceKind.PICTURES),
            Place("Документы", "$primary/${Environment.DIRECTORY_DOCUMENTS}", PlaceKind.DOCUMENTS),
            Place("Музыка", "$primary/${Environment.DIRECTORY_MUSIC}", PlaceKind.MUSIC),
            Place("Фильмы", "$primary/${Environment.DIRECTORY_MOVIES}", PlaceKind.MOVIES),
        ).filter { File(it.path).isDirectory } + Place("Android/data", "$primary/Android/data", PlaceKind.ANDROID_DATA)
    }
}
