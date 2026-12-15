package app.glassfm.feature.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.model.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class EditorState(
    val path: String,
    val name: String = Paths.name(path),
    val loading: Boolean = true,
    val error: String? = null,
    /** Только чтение: файл слишком велик для правки или это не текст. */
    val readOnly: Boolean = false,
    val format: TextFormat? = null,
    val modified: Boolean = false,
    val saving: Boolean = false,
    val wrap: Boolean = true,
    val findOpen: Boolean = false,
    val find: String = "",
    val matches: Int = 0,
    /** Строки для просмотра больших файлов (вместо поля ввода). */
    val lines: List<String>? = null,
    val askSave: Boolean = false,
    /** Файл изменили снаружи после открытия: сохранение ждёт решения «перезаписать?». */
    val changedOnDisk: Boolean = false,
)

sealed interface EditorEvent {
    data class Message(val text: String) : EditorEvent
    data object Close : EditorEvent
}

/** Текстовый редактор: правка до [EDIT_LIMIT], просмотр до [VIEW_LIMIT]. */
class EditorViewModel(private val resolver: VfsResolver, path: String) : ViewModel() {
    private val _state = MutableStateFlow(EditorState(path))
    val state: StateFlow<EditorState> = _state.asStateFlow()
    val text = TextFieldState()
    private val _events = Channel<EditorEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()
    private var original = ""

    private val files = EditorFiles(resolver)
    private var stamp: EditorFiles.Stamp? = null
    private var closeAfterOverwrite = false

    init {
        load()
        viewModelScope.launch {
            snapshotFlow { text.text }.collect { current ->
                if (_state.value.loading) return@collect
                // Почти всегда длина уже отличается — полное сравнение только при равной длине.
                val modified = current.length != original.length || !current.contentEquals(original)
                _state.update { it.copy(modified = modified, matches = if (it.findOpen) count(current, it.find) else 0) }
            }
        }
    }

    private fun load() {
        viewModelScope.launch {
            try {
                val path = _state.value.path
                val loaded = withContext(Dispatchers.IO) { files.load(path, VIEW_LIMIT) }
                val bytes = loaded.bytes
                stamp = loaded.stamp
                if (!TextCodec.looksLikeText(bytes.copyOf(minOf(bytes.size, 8192)))) throw IOException("Это не текстовый файл")
                val (decoded, format) = withContext(Dispatchers.Default) { TextCodec.decode(bytes) }
                original = decoded
                if (bytes.size > EDIT_LIMIT) {
                    val lines = withContext(Dispatchers.Default) { decoded.lines() }
                    _state.update { it.copy(loading = false, readOnly = true, format = format, lines = lines, wrap = false) }
                } else {
                    text.edit {
                        replace(0, length, decoded)
                        selection = TextRange(0)
                    }
                    _state.update { it.copy(loading = false, format = format) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.humanMessage()) }
            }
        }
    }

    fun save(thenClose: Boolean = false, overwrite: Boolean = false) {
        val s = _state.value
        val format = s.format ?: return
        if (s.readOnly || s.saving) return
        _state.update { it.copy(saving = true, askSave = false, changedOnDisk = false) }
        val content = text.text.toString()
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { files.save(s.path, TextCodec.encode(content, format), stamp, overwrite) }
                if (saved == null) {
                    closeAfterOverwrite = thenClose
                    _state.update { it.copy(saving = false, changedOnDisk = true) }
                    return@launch
                }
                stamp = saved
                original = content
                _state.update { it.copy(saving = false, modified = text.text.toString() != content) }
                _events.send(EditorEvent.Message("Сохранено"))
                if (thenClose) _events.send(EditorEvent.Close)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(saving = false) }
                _events.send(EditorEvent.Message("Не сохранено: ${e.humanMessage()}"))
            }
        }
    }

    /** «Перезаписать» в ответ на чужие правки. */
    fun overwrite() = save(thenClose = closeAfterOverwrite, overwrite = true)

    /** «Назад»: с несохранёнными правками — вопрос. */
    fun requestClose() {
        if (_state.value.modified) _state.update { it.copy(askSave = true) } else _events.trySend(EditorEvent.Close)
    }

    fun discardAndClose() {
        _state.update { it.copy(askSave = false) }
        _events.trySend(EditorEvent.Close)
    }

    fun dismissAsk() = _state.update { it.copy(askSave = false, changedOnDisk = false) }

    fun toggleWrap() = _state.update { it.copy(wrap = !it.wrap) }

    fun toggleFind() = _state.update { it.copy(findOpen = !it.findOpen) }

    fun setFind(query: String) = _state.update { it.copy(find = query, matches = count(text.text, query)) }

    /** Следующее совпадение после курсора (по кругу). */
    fun findNext(backward: Boolean = false) {
        val q = _state.value.find
        if (q.isEmpty()) return
        val content = text.text.toString()
        val from = text.selection.max
        val i = if (backward) {
            content.lastIndexOf(q, (text.selection.min - 1).coerceAtLeast(0), ignoreCase = true).takeIf { it >= 0 }
                ?: content.lastIndexOf(q, ignoreCase = true)
        } else {
            content.indexOf(q, from, ignoreCase = true).takeIf { it >= 0 } ?: content.indexOf(q, ignoreCase = true)
        }
        if (i >= 0) text.edit { selection = TextRange(i, i + q.length) }
    }

    private fun count(content: CharSequence, q: String): Int {
        if (q.isEmpty()) return 0
        var n = 0
        var i = content.indexOf(q, ignoreCase = true)
        while (i >= 0 && n < 9999) {
            n++
            i = content.indexOf(q, i + q.length, ignoreCase = true)
        }
        return n
    }

    companion object {
        const val EDIT_LIMIT = 2L * 1024 * 1024
        const val VIEW_LIMIT = 16L * 1024 * 1024
    }
}
