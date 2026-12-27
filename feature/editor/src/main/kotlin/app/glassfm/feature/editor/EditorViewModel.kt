package app.glassfm.feature.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.model.EditorPrefs
import app.glassfm.core.model.IndentMode
import app.glassfm.core.model.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class EditorQuestion { SAVE_CHANGES, USE_UTF8, OVERWRITE, RECREATE, REPLACE_ALL }
enum class EditorReply { CONFIRM, CANCEL, DISCARD }

/** Каждый показ вопроса создаёт новый объект. Ответ проверяем по ссылке. */
class EditorPrompt(val question: EditorQuestion, val count: Int = 0)

class ReadTarget(val offset: Int, val row: Int, val match: Boolean = true)

/** У каждого открытия свой снимок. Запоздалое нажатие не может выбрать чужой раздел. */
class OutlineState(val data: HtmlOutline? = null, val error: String? = null)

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
    val prefs: EditorPrefs = EditorPrefs(),
    val language: CodeLanguage? = CodeLanguage.of(name),
    val outline: OutlineState? = null,
    val reveal: Long = 0,
    val findOpen: Boolean = false,
    val find: String = "",
    val matches: EditorMatches? = null,
    val options: MatchOptions = MatchOptions(),
    val replaceOpen: Boolean = false,
    val replacement: String = "",
    val readTarget: ReadTarget? = null,
    /** Строки для просмотра больших файлов (вместо поля ввода). */
    val lines: List<String>? = null,
    val page: EditorPage? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val prompt: EditorPrompt? = null,
) {
    val wrap: Boolean get() = if (readOnly) prefs.wrapReadOnly else prefs.wrap
    val activeLanguage: CodeLanguage? get() = language.takeIf { prefs.syntax }
}

internal fun EditorState.afterSave(current: EditorDocument, saved: EditorDocument) =
    copy(saving = false, modified = !current.sameText(saved))

sealed interface EditorEvent {
    data class Message(val text: String) : EditorEvent
    data object Close : EditorEvent
}

/** Текстовый редактор: правка до [EDIT_LIMIT], просмотр до [VIEW_LIMIT]. */
class EditorViewModel(
    resolver: VfsResolver, path: String, initialPrefs: EditorPrefs = EditorPrefs(),
    private val onPreferences: (EditorPrefs) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(EditorState(path, prefs = initialPrefs.checked()))
    val state: StateFlow<EditorState> = _state.asStateFlow()
    val text = TextFieldState()
    private val _events = Channel<EditorEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()
    private var session: EditorSession? = null
    private var published: EditorDocument? = null
    private var searchJob: Job? = null
    private var jumpJob: Job? = null
    private var outlineJob: Job? = null
    private class ReplaceRequest(val doc: EditorDocument, val hits: EditorMatches, val value: String)
    private var pendingReplace: ReplaceRequest? = null

    private val files = EditorFiles(resolver)
    private var stamp: EditorFiles.Stamp? = null
    private data class SaveRequest(val format: TextFormat, val thenClose: Boolean, val expected: EditorFiles.Stamp?)
    private var pendingSave: SaveRequest? = null

    init {
        load()
        viewModelScope.launch {
            snapshotFlow { text.text to text.selection }.collect { syncInput() }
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
        val changed = published !== current.document
        _state.update {
            it.copy(
                page = current.page, modified = current.modified,
                canUndo = current.canUndo, canRedo = current.canRedo,
                matches = if (changed) null else it.matches,
            )
        }
        if (changed) {
            if (state.value.outline != null) closeOutline()
            published = current.document
            search()
        }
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
        transform(current) {
            val next = before.replace(page, action.value) { ensureActive() }
            val cursor = page.offset + action.cursor.coerceIn(0, action.value.length)
            DocumentChange(next, cursor, page.length + action.value.length)
        }
    }

    private fun applyChange(current: EditorSession, result: DocumentChange) {
        if (result.doc === current.document) return
        current.applyDocument(result.doc, result.cursor, result.changedUnits, result.anchor)
        publish(current)
    }

    fun editCode(tool: CodeTool) {
        val s = state.value
        val language = s.language ?: return
        if (s.processing || s.saving || s.readOnly || s.prompt != null || s.outline != null) return
        val current = syncInput() ?: return
        val offset = current.page.offset
        val edit = CodeEdits(current.document, offset + current.start, offset + current.end, tool, language, s.prefs.indent.text)
        if (edit.large) {
            transform(current, checkSelection = true) { edit.apply { ensureActive() } }
        } else {
            try {
                applyChange(current, edit.apply())
            } catch (e: IOException) {
                _events.trySend(EditorEvent.Message(e.humanMessage()))
            }
        }
    }

    /** Пока готовится массовая правка, ввод остаётся доступен. Чужую редакцию не затираем. */
    private fun transform(
        current: EditorSession, checkSelection: Boolean = false, prepare: suspend CoroutineScope.() -> DocumentChange,
    ) {
        val before = current.document
        val page = current.page
        val anchor = current.start
        val cursor = current.end
        _state.update { it.copy(processing = true) }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default, prepare)
                syncInput()
                if (current.document !== before || current.page != page ||
                    checkSelection && (current.start != anchor || current.end != cursor)) {
                    _events.trySend(EditorEvent.Message("Текст или позиция изменились — повторите действие"))
                } else applyChange(current, result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.trySend(EditorEvent.Message(e.humanMessage()))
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
                    _state.update { it.copy(loading = false, readOnly = true, format = format, lines = lines) }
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
            EditorReply.CONFIRM -> when (prompt.question) {
                EditorQuestion.SAVE_CHANGES -> {
                    dismissAsk()
                    save(thenClose = true)
                }
                EditorQuestion.REPLACE_ALL -> confirmReplaceAll()
                else -> pendingSave?.let { save(it) }
            }
        }
    }

    /** «Назад»: с несохранёнными правками — вопрос. */
    fun requestClose() {
        syncInput()
        val s = _state.value
        when {
            s.outline != null -> closeOutline()
            s.prompt != null -> dismissAsk()
            s.findOpen -> toggleFind()
            s.saving || s.processing -> return
            !s.readOnly && !s.loading && s.modified ->
                _state.update { it.copy(prompt = EditorPrompt(EditorQuestion.SAVE_CHANGES)) }
            else -> _events.trySend(EditorEvent.Close)
        }
    }

    private fun dismissAsk() {
        pendingReplace = null
        pendingSave = null
        _state.update { it.copy(prompt = null) }
    }

    private fun preferences(change: EditorPrefs.() -> EditorPrefs) {
        val before = state.value.prefs
        val next = before.change().checked()
        if (next == before) return
        _state.update { it.copy(prefs = next) }
        onPreferences(next)
    }

    fun configure(size: Int, mode: IndentMode) = preferences { copy(textSize = size, indent = mode) }

    fun toggleWrap() = preferences {
        if (state.value.readOnly) copy(wrapReadOnly = !wrapReadOnly) else copy(wrap = !wrap)
    }

    fun toggleNumbers() = preferences { copy(showNumbers = !showNumbers) }

    fun toggleSyntax() = preferences { copy(syntax = !syntax) }

    fun toggleCodeBar() = preferences { copy(codeBar = !codeBar) }

    fun openOutline() {
        val current = syncInput()
        val s = state.value
        if (s.language != CodeLanguage.HTML || s.loading || s.error != null || s.processing || s.prompt != null) return
        val doc = current?.document
        val lines = s.lines as? IndexedLines
        if (doc == null && lines == null) return
        val loading = OutlineState()
        outlineJob?.cancel()
        _state.update { it.copy(outline = loading) }
        outlineJob = viewModelScope.launch {
            val result = try {
                val data = withContext(Dispatchers.Default) {
                    val value = doc?.fullText { ensureActive() } ?: lines!!.source
                    HtmlOutline.read(value) { ensureActive() }
                }
                OutlineState(data)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OutlineState(error = e.humanMessage())
            }
            _state.update { if (it.outline === loading) it.copy(outline = result) else it }
        }
    }

    private fun closeOutline() {
        outlineJob?.cancel()
        outlineJob = null
        _state.update { it.copy(outline = null) }
    }

    fun goToEntry(outline: OutlineState, index: Int) {
        val current = syncInput()
        if (state.value.outline !== outline) return
        val entry = outline.data?.entries?.getOrNull(index) ?: return
        jumpJob?.cancel()
        closeOutline()
        if (current != null) reveal(current, entry.offset)
        else {
            val source = state.value.lines as? IndexedLines ?: return
            _state.update { it.copy(readTarget = ReadTarget(entry.offset, source.rowAt(entry.offset), match = false)) }
        }
    }

    private fun reveal(current: EditorSession, offset: Int) {
        current.select(offset, offset)
        publish(current)
        _state.update { it.copy(reveal = it.reveal + 1) }
    }

    fun jump(line: Int, column: Int) {
        val s = state.value
        if (s.loading || s.error != null || s.prompt != null || s.processing) return
        jumpJob?.cancel()
        val current = syncInput()
        fun invalid() { _events.trySend(EditorEvent.Message("Проверьте номер строки и столбца")) }
        if (current != null) {
            val offset = current.document.offsetAt(line, column) ?: return invalid()
            reveal(current, offset)
        } else {
            val source = s.lines as? IndexedLines ?: return
            jumpJob = viewModelScope.launch {
                val target = withContext(Dispatchers.Default) {
                    val offset = source.offsetAt(line, column) { ensureActive() } ?: return@withContext null
                    ReadTarget(offset, source.rowAt(offset), match = false)
                }
                if (target == null) invalid() else _state.update { it.copy(readTarget = target) }
            }
        }
    }

    fun toggleFind() {
        val s = state.value
        if (s.loading || s.error != null) return
        _state.update { it.copy(findOpen = !it.findOpen, replaceOpen = false) }
        search()
    }

    fun toggleReplace() {
        if (session == null) return
        val wasOpen = state.value.findOpen
        _state.update { it.copy(findOpen = true, replaceOpen = !it.replaceOpen) }
        if (!wasOpen) search()
    }

    fun setFind(query: String) {
        if (query == state.value.find || !validTerm(query)) return
        _state.update { it.copy(find = query) }
        search()
    }

    fun setOptions(options: MatchOptions) {
        if (options == state.value.options) return
        _state.update { it.copy(options = options) }
        search()
    }

    fun setReplacement(value: String) {
        if (validTerm(value)) _state.update { it.copy(replacement = value) }
    }

    private fun validTerm(value: String): Boolean {
        if (value.length <= EditorDocument.FIND_LIMIT) return true
        _events.trySend(EditorEvent.Message("В поле поиска или замены помещается до ${EditorDocument.FIND_LIMIT} символов"))
        return false
    }

    private fun search() {
        searchJob?.cancel()
        jumpJob?.cancel()
        _state.update { it.copy(matches = null, readTarget = null) }
        val s = state.value
        if (!s.findOpen || s.find.isEmpty()) return
        val doc = published
        val lines = s.lines as? IndexedLines
        searchJob = viewModelScope.launch {
            delay(90)
            val hits = withContext(Dispatchers.Default) {
                val source = doc?.fullText { ensureActive() } ?: lines?.source ?: return@withContext null
                EditorMatches.find(source, s.find, s.options) { ensureActive() }
            }
            ensureActive()
            _state.update { it.copy(matches = hits) }
        }
    }

    fun findNext(backward: Boolean = false) {
        jumpJob?.cancel()
        val current = syncInput()
        val s = state.value
        val hits = s.matches ?: return
        if (current == null) {
            val rows = s.lines as? IndexedLines ?: return
            val start = s.readTarget?.offset ?: 0
            val end = if (s.readTarget?.match == true) start + s.find.length else start
            val index = hits.next(start, end, backward) ?: return
            _state.update { it.copy(readTarget = ReadTarget(index, rows.rowAt(index))) }
        } else {
            val offset = current.page.offset
            val index = hits.next(offset + text.selection.min, offset + text.selection.max, backward) ?: return
            current.select(index, index + s.find.length)
            publish(current)
        }
    }

    fun replaceNext() {
        val current = syncInput() ?: return
        val s = state.value
        if (!s.replaceOpen || s.prompt != null || s.processing || s.saving) return
        val hits = s.matches ?: return
        val offset = current.page.offset + text.selection.min
        if (text.selection.length != s.find.length || hits.number(offset) == 0) {
            val index = hits.next(offset, offset, false) ?: return
            current.select(index, index + s.find.length)
        }
        val start = minOf(current.start, current.end)
        val value = current.visible.replaceRange(start, start + s.find.length, s.replacement)
        val cursor = start + s.replacement.length
        current.input(value, cursor, cursor)
        publish(current)
    }

    fun replaceAll() {
        val current = syncInput() ?: return
        val s = state.value
        if (!s.replaceOpen || s.prompt != null || s.processing || s.saving) return
        val hits = s.matches?.takeIf { it.count > 0 } ?: return
        pendingReplace = ReplaceRequest(current.document, hits, s.replacement)
        _state.update { it.copy(prompt = EditorPrompt(EditorQuestion.REPLACE_ALL, hits.count)) }
    }

    private fun confirmReplaceAll() {
        val request = pendingReplace ?: return
        dismissAsk()
        val current = syncInput() ?: return
        val s = state.value
        if (current.document !== request.doc || s.matches !== request.hits || s.replacement != request.value) {
            _events.trySend(EditorEvent.Message("Текст или запрос изменился — повторите замену"))
            return
        }
        val first = request.hits.next(0, 0, false) ?: return
        transform(current) {
            val source = request.doc.fullText { ensureActive() }
            val result = request.hits.replaceAll(source, request.value) { ensureActive() }
            val next = if (result == source) request.doc else EditorDocument.build(result) { ensureActive() }
            DocumentChange(next, first, source.length + result.length)
        }
    }

    companion object {
        const val EDIT_LIMIT = EditorFiles.EDIT_LIMIT
        const val VIEW_LIMIT = 16L * 1024 * 1024
    }
}
