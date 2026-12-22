package app.glassfm.feature.editor

/**
 * Один список позиций для счётчика и обоих направлений поиска. Индекс строится вне
 * главного потока, переход по F3 не перечитывает документ целиком.
 */
class EditorMatches private constructor(private val offsets: IntArray, val count: Int) {
    fun number(start: Int): Int = offsets.binarySearch(start, toIndex = count).let { if (it >= 0) it + 1 else 0 }

    /** Обходим только нужную часть индекса, даже если в документе тысячи совпадений. */
    internal fun forEachIn(start: Int, endExclusive: Int, action: (Int) -> Unit) {
        val found = offsets.binarySearch(start, toIndex = count)
        var i = if (found >= 0) found else -found - 1
        while (i < count && offsets[i] < endExclusive) action(offsets[i++])
    }

    /** Ближайшее совпадение за границей выделения с переходом по кругу. */
    fun next(start: Int, end: Int, backward: Boolean): Int? {
        if (count == 0) return null
        val index = offsets.binarySearch(if (backward) start else end, toIndex = count)
        val at = if (index >= 0) index else -index - 1
        return offsets[if (backward) (at - 1 + count) % count else at % count]
    }

    companion object {
        fun find(content: String, query: String): EditorMatches {
            if (query.isEmpty()) return EditorMatches(IntArray(0), 0)
            var offsets = IntArray(32)
            var count = 0
            var index = 0
            while (true) {
                val match = content.indexOf(query, index, ignoreCase = true)
                if (match < 0) break
                if (count == offsets.size) offsets = offsets.copyOf(count * 2)
                offsets[count++] = match
                index = match + query.length
            }
            return EditorMatches(offsets, count)
        }
    }
}
