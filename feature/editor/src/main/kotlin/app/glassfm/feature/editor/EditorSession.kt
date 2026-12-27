package app.glassfm.feature.editor

/** Одна история для всех частей. Переходы и выделение ничего в неё не добавляют. */
internal class EditorSession(initial: EditorDocument) {
    private class Frame(val doc: EditorDocument, val page: EditorPage, val start: Int, val end: Int)
    private class Edit(val before: Frame, val after: Frame, val cost: Long)

    private val past = ArrayDeque<Edit>()
    private val future = ArrayDeque<Edit>()
    private var bytes = 0L
    private var saved = initial
    private var frame = Frame(initial, initial.page(0), 0, 0)
    val document get() = frame.doc
    val page get() = frame.page
    val visible get() = document.text(page)
    val start get() = frame.start
    val end get() = frame.end
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    val modified get() = !document.sameText(saved)

    fun markSaved(revision: EditorDocument) { saved = revision }

    fun goTo(index: Int): Boolean {
        if (index !in 0 until document.count) return false
        frame = Frame(document, document.page(index), 0, 0)
        return true
    }

    /** Смещения поиска относятся ко всему документу, выделение поля — к видимой части. */
    fun select(from: Int, to: Int) {
        val window = if (from >= page.offset && from < page.end && to <= page.end) page else document.covering(from, to)
        frame = Frame(document, window, from - window.offset, to - window.offset)
    }

    fun input(value: String, anchor: Int, caret: Int): Boolean {
        require(anchor in 0..value.length && caret in 0..value.length)
        if (value == visible) {
            if (start != anchor || end != caret) frame = Frame(document, page, anchor, caret)
            return false
        }
        val next = document.replace(page, value)
        val current = if (page.index < next.count) next.page(page.index) else null
        val updated = if (current != null && current.offset == page.offset && current.length == value.length) {
            Frame(next, current, anchor, caret)
        } else {
            // Вставку большого текста разбили повторно. Оставляем на экране конец ввода.
            val position = page.offset + caret
            val window = next.covering(position)
            val cursor = position - window.offset
            Frame(next, window, cursor, cursor)
        }
        remember(updated, page.length + value.length)
        return true
    }

    fun applyDocument(next: EditorDocument, cursor: Int, changedUnits: Int, anchor: Int = cursor) {
        if (next === document) return
        val span = next.covering(minOf(cursor, anchor), maxOf(cursor, anchor))
        val window = if (span.length <= EditorDocument.FIELD_LIMIT * 2 && span.lastLine - span.firstLine <= EditorDocument.FIELD_BREAKS * 2)
            span else next.covering(cursor)
        val start = if (window === span) anchor else cursor
        remember(Frame(next, window, start - window.offset, cursor - window.offset), changedUnits)
    }

    private fun remember(next: Frame, changedUnits: Int) {
        while (future.isNotEmpty()) bytes -= future.removeLast().cost
        // Учитываем заменённые строки и массивы смещений, общие блоки не дублируются.
        val cost = 2L * changedUnits + 24L * (document.count + next.doc.count)
        past.addLast(Edit(frame, next, cost))
        bytes += cost
        frame = next
        while (past.size > 1 && (past.size > 100 || bytes > 8L * 1024 * 1024)) {
            bytes -= past.removeFirst().cost
        }
    }

    fun undo(): Boolean {
        val edit = past.removeLastOrNull() ?: return false
        future.addLast(edit)
        frame = edit.before
        return true
    }

    fun redo(): Boolean {
        val edit = future.removeLastOrNull() ?: return false
        past.addLast(edit)
        frame = edit.after
        return true
    }
}
