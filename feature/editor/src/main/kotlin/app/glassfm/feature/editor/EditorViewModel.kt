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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class EditorQuestion { SAVE_CHANGES, USE_UTF8, OVERWRITE, RECREATE }
enum class EditorReply { CONFIRM, CANCEL, DISCARD }

/** Каждый показ вопроса создаёт новый объект. Ответ проверяем по ссылке. */
class EditorPrompt(val question: EditorQuestion)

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
    val matches: EditorMatches? = null,
    /** Строки для просмотра больших файлов (вместо поля ввода). */
    val lines: List<String>? = null,
    val prompt: EditorPrompt? = null,
)

internal fun EditorState.afterSave(current: CharSequence, saved: String) =
    copy(saving = false, modified = !current.contentEquals(saved))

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
    private data class SaveRequest(val format: TextFormat, val thenClose: Boolean, val expected: EditorFiles.Stamp?)
    private var pendingSave: SaveRequest? = null

    init {
        load()
        viewModelScope.launch {
            val content = snapshotFlow { text.text.toString() }.onEach { current ->
                val s = _state.value
                if (!s.loading && !s.readOnly) {
                    _state.update { it.copy(modified = current != original, matches = null) }
                }
            }
            val query = state.map { if (it.findOpen) it.find else "" }.distinctUntilChanged()
            content.combine(query) { document, term -> document to term }.collectLatest { (document, term) ->
                if (term.isEmpty()) return@collectLatest
                val matches = withContext(Dispatchers.Default) { EditorMatches.find(document, term) { ensureActive() } }
                if (text.text.contentEquals(document)) {
                    _state.update { if (it.findOpen && it.find == term) it.copy(matches = matches) else it }
                }
            }
        }
    }

    fun retry() {
        if (state.value.loading || state.value.error == null) return
        _state.update { it.copy(loading = true, error = null) }
        load()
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
                    val lines = withContext(Dispatchers.Default) { IndexedLines.build(decoded) { ensureActive() } }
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

    fun save(thenClose: Boolean = false) {
        val s = _state.value
        if (s.prompt != null) return
        save(SaveRequest(s.format ?: return, thenClose, stamp))
    }

    private fun save(request: SaveRequest) {
        val s = _state.value
        if (s.readOnly || s.saving) return
        val (format, thenClose, expected) = request
        pendingSave = null
        _state.update { it.copy(saving = true, prompt = null) }
        val content = text.text.toString()
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { files.save(s.path, TextCodec.encode(content, format), expected) }
                if (saved == null) {
                    val current = withContext(Dispatchers.IO) { files.version(s.path) }
                    val question = if (current == null) EditorQuestion.RECREATE else EditorQuestion.OVERWRITE
                    pendingSave = request.copy(expected = current)
                    _state.update { it.copy(saving = false, prompt = EditorPrompt(question)) }
                    return@launch
                }
                stamp = saved
                original = content
                // Пока шла запись, пользователь мог продолжить правку.
                val updated = _state.value.afterSave(text.text, content).copy(format = format)
                _state.value = updated
                _events.send(EditorEvent.Message("Сохранено"))
                if (thenClose && !updated.modified) _events.send(EditorEvent.Close)
            } catch (e: CancellationException) {
                throw e
            } catch (_: EncodingConflict) {
                pendingSave = request.copy(format = format.copy(charset = "UTF-8", bom = false))
                _state.update { it.copy(saving = false, prompt = EditorPrompt(EditorQuestion.USE_UTF8)) }
            } catch (e: Exception) {
                _state.update { it.copy(saving = false) }
                _events.send(EditorEvent.Message("Не сохранено: ${e.humanMessage()}"))
            }
        }
    }

    /** Подтверждение относится к одной версии и одному показу вопроса. */
    fun answer(prompt: EditorPrompt, reply: EditorReply) {
        val s = _state.value
        if (s.prompt !== prompt || s.saving) return
        when (reply) {
            EditorReply.CANCEL -> dismissAsk()
            EditorReply.DISCARD -> if (prompt.question == EditorQuestion.SAVE_CHANGES) {
                dismissAsk()
                _events.trySend(EditorEvent.Close)
            }
            EditorReply.CONFIRM -> if (prompt.question == EditorQuestion.SAVE_CHANGES) {
                dismissAsk()
                save(thenClose = true)
            } else {
                pendingSave?.let { save(it) }
            }
        }
    }

    /** «Назад»: с несохранёнными правками — вопрос. */
    fun requestClose() {
        val s = _state.value
        when {
            s.prompt != null -> dismissAsk()
            s.findOpen -> toggleFind()
            s.saving -> return
            !s.readOnly && !s.loading && !text.text.contentEquals(original) ->
                _state.update { it.copy(prompt = EditorPrompt(EditorQuestion.SAVE_CHANGES)) }
            else -> _events.trySend(EditorEvent.Close)
        }
    }

    private fun dismissAsk() {
        pendingSave = null
        _state.update { it.copy(prompt = null) }
    }

    fun toggleWrap() = _state.update { it.copy(wrap = !it.wrap) }

    fun toggleFind() = _state.update { it.copy(findOpen = !it.findOpen, matches = null) }

    fun setFind(query: String) = _state.update { if (it.find == query) it else it.copy(find = query, matches = null) }

    fun findNext(backward: Boolean = false) {
        val s = state.value
        val index = s.matches?.next(text.selection.min, text.selection.max, backward) ?: return
        // Между вводом и следующим кадром индекс ещё может относиться к предыдущей редакции.
        if (text.text.regionMatches(index, s.find, 0, s.find.length, ignoreCase = true)) {
            text.edit { selection = TextRange(index, index + s.find.length) }
        }
    }

    companion object {
        const val EDIT_LIMIT = EditorFiles.EDIT_LIMIT
        const val VIEW_LIMIT = 16L * 1024 * 1024
    }
}
