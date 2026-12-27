package app.glassfm.feature.editor

import java.io.IOException
import java.util.BitSet

data class MatchOptions(val matchCase: Boolean = false, val wholeWords: Boolean = false)

/** Один бит на позицию UTF-16. Номер совпадения получаем по счётчику группы и
 * максимум 512 битам внутри неё, даже когда совпадает каждый символ файла. */
class EditorMatches private constructor(
    private val starts: BitSet,
    private val ranks: IntArray,
    val count: Int,
    private val length: Int,
    private val queryLength: Int,
) {
    internal val indexBytes: Int get() = starts.size() / 8 + ranks.size * Int.SIZE_BYTES

    fun number(start: Int): Int {
        if (start !in 0 until length || !starts[start]) return 0
        val group = start / GROUP
        return ranks[group] + starts.get(group * GROUP, start + 1).cardinality()
    }

    internal inline fun forEachIn(start: Int, endExclusive: Int, action: (Int) -> Unit) {
        val from = start.coerceAtLeast(0)
        val until = minOf(length, endExclusive)
        if (count == 0 || from >= until) return
        // Не ищем первое совпадение за пределами видимой строки в другом конце файла.
        val bits = if (from == 0 && until == length) starts else starts.get(from, until)
        var i = bits.nextSetBit(0)
        while (i >= 0) {
            action(i + from)
            i = bits.nextSetBit(i + 1)
        }
    }

    /** Соседние совпадения образуют одну фигуру подсветки, обрезанную краями окна. */
    internal fun highlights(start: Int, end: Int, action: (Int, Int) -> Unit) {
        if (end <= start || count == 0) return
        var left = -1
        var right = -1
        forEachIn(start - queryLength + 1, end) { at ->
            if (at != right) {
                if (left >= 0) action(left, right)
                left = maxOf(start, at)
            }
            right = minOf(end, at + queryLength)
        }
        if (left >= 0) action(left, right)
    }

    fun next(start: Int, end: Int, backward: Boolean): Int? {
        if (count == 0) return null
        return if (backward) {
            starts.previousSetBit(start.coerceIn(0, length) - 1).takeIf { it >= 0 } ?: starts.previousSetBit(length - 1)
        } else {
            starts.nextSetBit(end.coerceAtLeast(0)).takeIf { it >= 0 } ?: starts.nextSetBit(0)
        }
    }

    /** Только исходные совпадения. Вставленный текст не участвует в том же проходе. */
    internal fun replaceAll(source: String, replacement: String, checkpoint: () -> Unit = {}): String {
        require(source.length == length)
        if (count == 0) return source
        val resultLength = length.toLong() + count.toLong() * (replacement.length - queryLength)
        if (resultLength > maxOf(length.toLong(), EditorFiles.EDIT_LIMIT)) {
            throw IOException("Результат слишком большой — сократите замену или уточните поиск")
        }
        return buildString(resultLength.toInt()) {
            var from = 0
            var n = 0
            forEachIn(0, source.length) { at ->
                if (n++ % 1024 == 0) checkpoint()
                append(source, from, at)
                append(replacement)
                from = at + queryLength
            }
            append(source, from, source.length)
            checkpoint()
        }
    }

    companion object {
        private const val GROUP = 512

        private fun word(code: Int): Boolean = Character.isLetterOrDigit(code) || when (Character.getType(code)) {
            Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
            Character.CONNECTOR_PUNCTUATION.toInt() -> true
            else -> false
        }

        private fun wholeWord(text: String, start: Int, end: Int): Boolean =
            (start == 0 || !word(text.codePointBefore(start))) && (end == text.length || !word(text.codePointAt(end)))

        fun find(content: String, query: String, checkpoint: () -> Unit = {}): EditorMatches =
            find(content, query, MatchOptions(), checkpoint)

        fun find(content: String, query: String, options: MatchOptions, checkpoint: () -> Unit = {}): EditorMatches {
            if (query.isEmpty() || query.length > content.length) {
                return EditorMatches(BitSet(0), IntArray(0), 0, content.length, query.length)
            }
            var starts = BitSet(0)
            var ranks = IntArray(0)
            var count = 0
            // Префикс-функция Кнута — Морриса — Пратта. Индексы остаются
            // в UTF-16, а сравнение букв вне BMP учитывает сразу оба Char.
            val prefix = IntArray(query.length)
            val split = query.first().isLowSurrogate() || query.last().isHighSurrogate()
            fun width(text: String, i: Int): Int =
                if (!split && text[i].isHighSurrogate() && i < text.lastIndex && text[i + 1].isLowSurrogate()) 2 else 1

            fun matches(text: String, i: Int, n: Int, step: Int): Boolean = when (step) {
                2 -> text.regionMatches(i, query, n, 2, ignoreCase = !options.matchCase)
                else -> text[i].equals(query[n], ignoreCase = !options.matchCase) && (!text[i].isHighSurrogate() || width(query, n) == 1)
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
                        val at = i - n
                        if (!options.wholeWords || wholeWord(text, at, i)) {
                            if (count == 0) {
                                starts = BitSet(content.length)
                                ranks = IntArray((content.length - 1) / GROUP + 1)
                            }
                            starts.set(at)
                            ranks[at / GROUP]++
                            count++
                            n = 0
                        } else n = prefix[n - 1]
                    }
                }
            }

            scan(query, building = true)
            scan(content, building = false)
            var before = 0
            for (i in ranks.indices) {
                val n = ranks[i]
                ranks[i] = before
                before += n
            }
            checkpoint()
            return EditorMatches(starts, ranks, count, content.length, query.length)
        }
    }
}
