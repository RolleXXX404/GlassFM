package app.glassfm.feature.editor

import app.glassfm.core.model.textBoundary
import java.util.RandomAccess

/**
 * Строки для режима чтения. Храним исходный текст и редкие пары
 * (номер строки, позиция в UTF-16), а подстроки создаём только при показе.
 */
internal class IndexedLines private constructor(
    internal val source: String,
    override val size: Int,
    private val anchors: IntArray,
    private val breaks: List<Continuation>,
) : AbstractList<String>(), RandomAccess {
    internal val anchorCount: Int get() = anchors.size / 2

    private class Continuation(val row: Int, val start: Int)
    class Row(val line: Int, val continued: Boolean, val text: String, val start: Int)

    val rowCount: Int get() = size + breaks.size

    fun offsetAt(line: Int, column: Int, checkpoint: () -> Unit = {}): Int? {
        if (line !in 1..size || column <= 0) return null
        return sourceOffset(source, lineStart(line - 1), line, 1, line, column, checkpoint)
    }

    /** В очень длинной строке Compose измеряет только видимые фрагменты.
     * Номер и исходные символы остаются теми же, разрыв не режет пару UTF-16. */
    fun row(index: Int): Row = locate(index) { line, continued, from, until ->
        val end = until ?: lineEnd(source, from)
        Row(line, continued, source.substring(from, end), from)
    }

    /** Поиск и переходы оперируют абсолютными позициями, список — видимыми строками. */
    fun rowAt(offset: Int): Int {
        require(offset in 0..source.length)
        var low = 0
        var high = rowCount
        while (low + 1 < high) {
            val mid = (low + high) ushr 1
            val position = locate(mid) { _, _, start, _ -> start }
            if (position <= offset) low = mid else high = mid
        }
        return low
    }

    private inline fun <T> locate(index: Int, block: (Int, Boolean, Int, Int?) -> T): T {
        if (index !in 0 until rowCount) throw IndexOutOfBoundsException(index.toString())
        if (breaks.isEmpty()) return block(index, false, lineStart(index), null)
        val at = breaks.binarySearchBy(index) { it.row }
        val count = if (at >= 0) at + 1 else -at - 1
        val line = index - count
        val from = if (at >= 0) breaks[at].start else lineStart(line)
        val next = breaks.getOrNull(count)
        return block(line, at >= 0, from, next?.takeIf { it.row == index + 1 }?.start)
    }

    override fun get(index: Int): String {
        val start = lineStart(index)
        return source.substring(start, lineEnd(source, start))
    }

    private fun lineStart(index: Int): Int {
        if (index !in indices) throw IndexOutOfBoundsException(index.toString())
        var low = 0
        var high = anchorCount
        while (low + 1 < high) {
            val mid = (low + high) ushr 1
            if (anchors[mid * 2] <= index) low = mid else high = mid
        }
        var start = anchors[low * 2 + 1]
        repeat(index - anchors[low * 2]) {
            start = nextLine(source, lineEnd(source, start))
        }
        return start
    }

    companion object {
        private const val STRIDE = 128
        private const val MAX_SPAN = 8192
        private const val CHUNK = 2048

        fun build(text: String, checkpoint: () -> Unit = {}): IndexedLines {
            val breaks = ArrayList<Continuation>()
            var start = 0
            var points = IntArray(64)
            var used = 2 // Строка 0 всегда начинается с позиции 0, даже в пустом файле.
            var line = 0
            var i = 0
            var nextCheck = 0
            while (i < text.length) {
                if (i >= nextCheck) {
                    checkpoint()
                    nextCheck = i + 4096
                }
                if (text[i] != '\n' && text[i] != '\r') {
                    if (i - start >= CHUNK) {
                        // Не отделяем акцент от буквы. Патологически длинная цепочка
                        // знаков всё равно ограничена, без разрыва суррогатной пары.
                        val safe = if (text[i].isLowSurrogate() && text[i - 1].isHighSurrogate()) i - 1 else i
                        val end = textBoundary(text, start, safe).takeIf { it > start } ?: safe
                        breaks.add(Continuation(line + breaks.size + 1, end))
                        start = end
                    }
                    i++
                    continue
                }
                line++
                i = nextLine(text, i)
                start = i
                if (line - points[used - 2] >= STRIDE || i - points[used - 1] >= MAX_SPAN) {
                    if (used == points.size) points = points.copyOf(used * 2)
                    points[used++] = line
                    points[used++] = i
                }
            }
            checkpoint()
            return IndexedLines(text, line + 1, points.copyOf(used), breaks)
        }

        private fun lineEnd(text: String, start: Int): Int {
            var pos = start
            while (pos < text.length && text[pos] != '\r' && text[pos] != '\n') pos++
            return pos
        }

        private fun nextLine(text: String, end: Int): Int =
            if (text[end] == '\r' && text.getOrNull(end + 1) == '\n') end + 2 else end + 1
    }
}
