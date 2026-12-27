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
        /** Линейный поиск даже для повторяющихся фрагментов. Читаем документ
         * в UTF-16, как TextFieldState, сохраняя прежнее правило без перекрытий. */
        fun find(content: String, query: String, checkpoint: () -> Unit = {}): EditorMatches {
            if (query.isEmpty() || query.length > content.length) return EditorMatches(IntArray(0), 0)
            var offsets = IntArray(32)
            var count = 0
            fun add(index: Int) {
                if (count == offsets.size) offsets = offsets.copyOf(count * 2)
                offsets[count++] = index
            }
            // Префикс-функция Кнута — Морриса — Пратта. Индексы остаются
            // в UTF-16, а сравнение букв вне BMP учитывает сразу оба Char.
            val prefix = IntArray(query.length)
            val split = query.first().isLowSurrogate() || query.last().isHighSurrogate()
            fun width(text: String, i: Int): Int =
                if (!split && text[i].isHighSurrogate() && i < text.lastIndex && text[i + 1].isLowSurrogate()) 2 else 1

            fun matches(text: String, i: Int, n: Int, step: Int): Boolean = when (step) {
                2 -> text.regionMatches(i, query, n, 2, ignoreCase = true)
                else -> text[i].equals(query[n], ignoreCase = true) && (!text[i].isHighSurrogate() || width(query, n) == 1)
            }

            fun scan(text: String, building: Boolean) {
                var i = if (building) width(text, 0) else 0
                var n = 0
                var nextCheck = 0
                while (i < text.length) {
                    if (i >= nextCheck) {
                        checkpoint()
                        nextCheck = i + 4096
                    }
                    val step = width(text, i)
                    while (true) {
                        if (matches(text, i, n, step)) {
                            n += step
                            break
                        }
                        if (n == 0) break
                        n = prefix[n - 1]
                    }
                    i += step
                    if (building) {
                        prefix[i - 1] = n
                    } else if (n == query.length) {
                        add(i - n)
                        n = 0
                    }
                }
            }

            scan(query, building = true)
            scan(content, building = false)
            checkpoint()
            return EditorMatches(offsets, count)
        }
    }
}
