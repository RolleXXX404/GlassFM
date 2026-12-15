package app.glassfm.feature.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.StorageAnalyzer
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.model.Paths
import app.glassfm.core.model.StorageAnalysis
import app.glassfm.core.model.StorageVolume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AnalyticsState(
    /** Анализируемая папка. */
    val root: String,
    val volumes: List<StorageVolume> = emptyList(),
    val analysis: StorageAnalysis? = null,
    val loading: Boolean = true,
    val error: String? = null,
    /** Путь погружения: «назад» поднимается по нему. */
    val trail: List<String> = emptyList(),
) {
    /** Том, на котором лежит папка; кольцо «занято/свободно» рисуется только для корня тома. */
    val volume: StorageVolume? get() = volumes.filter { Paths.isSameOrInside(root, it.path) }.maxByOrNull { it.path.length }
    val isVolumeRoot: Boolean get() = volume?.path == root
}

/** Анализ занятого места: категории, тяжёлые папки (с погружением, как Filelight), крупные файлы. */
class AnalyticsViewModel(
    private val analyzer: StorageAnalyzer,
    private val volumes: () -> List<StorageVolume>,
    start: String,
) : ViewModel() {
    private val _state = MutableStateFlow(AnalyticsState(root = start))
    val state: StateFlow<AnalyticsState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        job?.cancel()
        val root = _state.value.root
        _state.update { it.copy(loading = true, error = null, volumes = volumes()) }
        job = viewModelScope.launch {
            try {
                val a = analyzer.analyze(root, topFiles = 40)
                _state.update { it.copy(analysis = a, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.humanMessage()) }
            }
        }
    }

    /** Погрузиться в папку. */
    fun open(path: String) {
        _state.update { it.copy(root = path, trail = it.trail + it.root, analysis = null) }
        refresh()
    }

    /** Другой том — с чистой историей. */
    fun selectVolume(path: String) {
        _state.update { it.copy(root = path, trail = emptyList(), analysis = null) }
        refresh()
    }

    /** true — поднялись на уровень; false — экран можно закрыть. */
    fun back(): Boolean {
        val trail = _state.value.trail
        if (trail.isEmpty()) return false
        _state.update { it.copy(root = trail.last(), trail = trail.dropLast(1), analysis = null) }
        refresh()
        return true
    }
}
