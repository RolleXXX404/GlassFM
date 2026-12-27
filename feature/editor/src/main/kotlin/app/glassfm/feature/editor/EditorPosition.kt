package app.glassfm.feature.editor

/** Координаты для человека с единицы. Вне BMP одна буква занимает два индекса Compose. */
internal data class EditorPosition(val line: Int, val column: Int)

internal fun editorPosition(text: CharSequence, cursor: Int, firstLine: Int = 1, firstColumn: Int = 1): EditorPosition {
    var line = firstLine
    var column = firstColumn
    var i = 0
    while (i < cursor.coerceAtMost(text.length)) {
        val ch = text[i++]
        if (ch == '\r' || ch == '\n') {
            if (ch == '\r' && text.getOrNull(i) == '\n') i++
            line++
            column = 1
        } else {
            if (ch.isHighSurrogate() && text.getOrNull(i)?.isLowSurrogate() == true) i++
            column++
        }
    }
    return EditorPosition(line, column)
}

/** Начинаем с ближайшего блока или уже известного начала строки. */
internal fun sourceOffset(
    text: String, start: Int, firstLine: Int, firstColumn: Int, line: Int, column: Int, checkpoint: () -> Unit = {},
): Int? {
    var row = firstLine
    var col = firstColumn
    var i = start
    var nextCheck = start
    while (i <= text.length) {
        if (row == line && col == column) return i
        if (i == text.length || row > line || (row == line && col > column)) return null
        if (i >= nextCheck) {
            checkpoint()
            nextCheck = i + 4096
        }
        val ch = text[i++]
        if (ch == '\r' || ch == '\n') {
            if (ch == '\r' && text.getOrNull(i) == '\n') i++
            row++
            col = 1
        } else {
            if (ch.isHighSurrogate() && text.getOrNull(i)?.isLowSurrogate() == true) i++
            col++
        }
    }
    return null
}

internal class EditorLineNumbers(text: CharSequence, private val first: Int, private val continued: Boolean) {
    private val starts: IntArray

    init {
        var data = IntArray(16)
        var n = 1
        var i = 0
        while (i < text.length) {
            val ch = text[i++]
            if (ch != '\n' && ch != '\r') continue
            if (ch == '\r' && text.getOrNull(i) == '\n') i++
            if (n == data.size) data = data.copyOf(n * 2)
            data[n++] = i
        }
        starts = data.copyOf(n)
    }

    /** Переносу по ширине не присваиваем новый номер. */
    fun label(offset: Int): String? {
        val index = starts.binarySearch(offset)
        return when {
            index < 0 -> null
            index == 0 && continued -> "↳"
            else -> (first + index).toString()
        }
    }
}
