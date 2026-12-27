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
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
    val processing: Boolean = false,
    val wrap: Boolean = true,
    val findOpen: Boolean = false,
    val find: String = "",
    val matches: EditorMatches? = null,
    /** Строки для просмотра больших файлов (вместо поля ввода). */
    val lines: List<String>? = null,
    val page: EditorPage? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val prompt: EditorPrompt? = null,
)

internal fun EditorState.afterSave(current: EditorDocument, saved: EditorDocument) =
    copy(saving = false, modified = !current.sameText(saved))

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
    private var session: EditorSession? = null
    private val documents = MutableStateFlow<EditorDocument?>(null)

    private val files = EditorFiles(resolver)
    private var stamp: EditorFiles.Stamp? = null
    private data class SaveRequest(val format: TextFormat, val thenClose: Boolean, val expected: EditorFiles.Stamp?)
    private var pendingSave: SaveRequest? = null

    init {
        load()
        viewModelScope.launch {
            snapshotFlow { text.text to text.selection }.collect { syncInput() }
        }
        viewModelScope.launch {
            val query = state.map { if (it.findOpen) it.find else "" }.distinctUntilChanged()
            documents.combine(query) { doc, term -> doc to term }.collectLatest { (doc, term) ->
                if (doc == null || term.isEmpty()) return@collectLatest
                delay(90)
                val matches = withContext(Dispatchers.Default) {
                    val source = doc.fullText { ensureActive() }
                    EditorMatches.find(source, term) { ensureActive() }
                }
                if (session?.document === doc) {
                    _state.update { if (it.findOpen && it.find == term) it.copy(matches = matches) else it }
                }
            }
        }
    }

    /** Сохранение и навигация могут прийти в том же кадре, что и последняя правка. */
    private fun syncInput(): EditorSession? {
        val current = session ?: return null
        val selection = text.selection
        if (current.input(text.text.toString(), selection.start, selection.end)) publish(current)
        return current
    }

    private fun publish(current: EditorSession) {
        val value = current.visible
        val selection = TextRange(current.start, current.end)
        if (!text.text.contentEquals(value) || text.selection != selection) {
            text.edit {
                if (!asCharSequence().contentEquals(value)) replace(0, length, value)
                this.selection = selection
            }
        }
        val changed = documents.value !== current.document
        _state.update {
            it.copy(
                page = current.page, modified = current.modified,
                canUndo = current.canUndo, canRedo = current.canRedo,
                matches = if (changed) null else it.matches,
            )
        }
        if (changed) documents.value = current.document
    }

    fun goToPage(index: Int) {
        if (state.value.processing) return
        val current = syncInput() ?: return
        if (current.goTo(index)) publish(current)
    }

    fun undo() {
        val current = syncInput() ?: return
        if (current.undo()) publish(current)
    }

    fun redo() {
        val current = syncInput() ?: return
        if (current.redo()) publish(current)
    }

    /** Большую вставку уже исключили из разметки поля. Вставляем в ту же редакцию и часть. */
    fun insertLarge(action: EditorAction.LargeInput) {
        val current = syncInput() ?: return
        val before = current.document
        val page = current.page
        if (action.value == null || before.length - page.length + action.value.length > EDIT_LIMIT) {
            _events.trySend(EditorEvent.Message("Вставка слишком большая — разделите текст"))
            return
        }
        if (state.value.processing || state.value.prompt != null || page.index != action.part || current.visible != action.original) {
            _events.trySend(EditorEvent.Message("Текст изменился — повторите вставку"))
            return
        }
        _state.update { it.copy(processing = true) }
        viewModelScope.launch {
            try {
                val next = withContext(Dispatchers.Default) {
                    before.replace(page, action.value) { ensureActive() }
                }
                syncInput()
                if (current.document !== before || current.page != page) {
                    _events.trySend(EditorEvent.Message("Текст изменился — повторите вставку"))
                } else if (next !== before) {
                    val cursor = page.offset + action.cursor.coerceIn(0, action.value.length)
                    current.applyDocument(next, cursor, page.length + action.value.length)
                    publish(current)
                }
            } finally {
                _state.update { it.copy(processing = false) }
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
                val (decoded, format) = withContext(Dispatchers.Default) {
                    if (!TextCodec.looksLikeText(bytes.copyOf(minOf(bytes.size, 8192)))) throw IOException("Это не текстовый файл")
                    TextCodec.decode(bytes)
                }
                if (bytes.size > EDIT_LIMIT) {
                    val lines = withContext(Dispatchers.Default) { IndexedLines.build(decoded) { ensureActive() } }
                    _state.update { it.copy(loading = false, readOnly = true, format = format, lines = lines, wrap = false) }
                } else {
                    val doc = withContext(Dispatchers.Default) { EditorDocument.build(decoded) { ensureActive() } }
                    val current = EditorSession(doc)
                    session = current
                    publish(current)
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
        if (s.readOnly || s.saving || s.processing) return
        val current = syncInput() ?: return
        val revision = current.document
        val (format, thenClose, expected) = request
        pendingSave = null
        _state.update { it.copy(saving = true, prompt = null) }
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.Default) { TextCodec.encode(revision.fullText { ensureActive() }, format) }
                val saved = withContext(Dispatchers.IO) { files.save(s.path, bytes, expected) }
                if (saved == null) {
                    val external = withContext(Dispatchers.IO) { files.version(s.path) }
                    val question = if (external == null) EditorQuestion.RECREATE else EditorQuestion.OVERWRITE
                    pendingSave = request.copy(expected = external)
                    _state.update { it.copy(saving = false, prompt = EditorPrompt(question)) }
                    return@launch
                }
                stamp = saved
                // Пока шла запись, пользователь мог продолжить правку или сменить часть.
                syncInput()
                current.markSaved(revision)
                val updated = _state.value.afterSave(current.document, revision).copy(format = format)
                _state.value = updated
                _events.send(EditorEvent.Message("Сохранено"))
                if (thenClose && !updated.modified && !updated.processing) _events.send(EditorEvent.Close)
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
        syncInput()
        val s = _state.value
        when {
            s.prompt != null -> dismissAsk()
            s.findOpen -> toggleFind()
            s.saving || s.processing -> return
            !s.readOnly && !s.loading && s.modified ->
                _state.update { it.copy(prompt = EditorPrompt(EditorQuestion.SAVE_CHANGES)) }
            else -> _events.trySend(EditorEvent.Close)
        }
    }

    private fun dismissAsk() {
        pendingSave = null
        _state.update { it.copy(prompt = null) }
    }

    fun toggleWrap() = _state.update { it.copy(wrap = !it.wrap) }

    fun toggleFind() {
        if (session != null) _state.update { it.copy(findOpen = !it.findOpen, matches = null) }
    }

    fun setFind(query: String) {
        if (query.length <= EditorDocument.FIND_LIMIT) {
            _state.update { if (it.find == query) it else it.copy(find = query, matches = null) }
        }
    }

    fun findNext(backward: Boolean = false) {
        val current = syncInput() ?: return
        val s = state.value
        val offset = current.page.offset
        val index = s.matches?.next(offset + text.selection.min, offset + text.selection.max, backward) ?: return
        current.select(index, index + s.find.length)
        publish(current)
    }

    companion object {
        const val EDIT_LIMIT = EditorFiles.EDIT_LIMIT
        const val VIEW_LIMIT = 16L * 1024 * 1024
    }
}
