package app.glassfm.feature.editor

import app.glassfm.core.model.textBoundary

/** Видимая часть документа. Смещения для Compose — в UTF-16, строки и столбцы — с единицы. */
data class EditorPage(
    val index: Int,
    val last: Int,
    val count: Int,
    val offset: Int,
    val length: Int,
    val totalLength: Int,
    val firstLine: Int,
    val firstColumn: Int,
    val lastLine: Int,
    val totalLines: Int,
) {
    val end: Int get() = offset + length
}

/**
 * Неизменяемый снимок. Поле ввода получает только текущую часть. Правка заменяет
 * один блок, остальные строки разделяются с предыдущим снимком и фоновым поиском.
 * Никаких служебных разделителей в содержимом документа нет.
 */
internal class EditorDocument private constructor(private val blocks: List<Block>) {
    private class Block(val value: String) {
        val breaks: Int
        val tail: Int

        init {
            var n = 0
            var start = 0
            var i = 0
            while (i < value.length) {
                val ch = value[i++]
                if (ch != '\n' && ch != '\r') continue
                if (ch == '\r' && value.getOrNull(i) == '\n') i++
                start = i
                n++
            }
            breaks = n
            tail = value.codePointCount(start, value.length)
        }
    }

    val count: Int get() = blocks.size
    private val offsets = IntArray(count + 1)
    private val lines = IntArray(count + 1)
    private val columns = IntArray(count + 1)
    val length: Int get() = offsets.last()
    val lineCount: Int get() = lines.last()

    init {
        lines[0] = 1
        columns[0] = 1
        for (i in blocks.indices) {
            val block = blocks[i]
            offsets[i + 1] = offsets[i] + block.value.length
            lines[i + 1] = lines[i] + block.breaks
            columns[i + 1] = (if (block.breaks == 0) columns[i] else 1) + block.tail
        }
    }

    fun page(index: Int, last: Int = index): EditorPage {
        require(index in blocks.indices && last in index until count)
        return EditorPage(
            index, last, count, offsets[index], offsets[last + 1] - offsets[index], length,
            lines[index], columns[index], lines[last + 1], lineCount,
        )
    }

    fun offsetAt(line: Int, column: Int): Int? {
        if (line !in 1..lineCount || column <= 0) return null
        var low = 0
        var high = count
        while (low + 1 < high) {
            val mid = (low + high) ushr 1
            if (lines[mid] < line || lines[mid] == line && columns[mid] <= column) low = mid else high = mid
        }
        val local = sourceOffset(blocks[low].value, 0, lines[low], columns[low], line, column) ?: return null
        return offsets[low] + local
    }

    private fun blockAt(offset: Int): Int {
        require(offset in 0..length)
        if (offset == length) return count - 1
        val found = offsets.binarySearch(offset)
        return if (found >= 0) found else -found - 2
    }

    /** Совпадение на стыке видно и выделяется целиком. */
    fun covering(start: Int, end: Int = start): EditorPage {
        require(end in start..length)
        return page(blockAt(start), blockAt(if (end > start) end - 1 else start))
    }

    /** Для команд, действующих на строки, видимый край части не является переводом
     * строки. Сначала находим края по индексу, без сборки всего документа. */
    fun linesCovering(start: Int, end: Int): EditorPage {
        fun line(at: Int): Int {
            val block = blockAt(at)
            return editorPosition(blocks[block].value, at - offsets[block], lines[block], columns[block]).line
        }
        val first = checkNotNull(offsetAt(line(start), 1))
        val after = offsetAt(line(end) + 1, 1) ?: length
        // Предыдущий разделитель задаёт вид новой строки при дублировании последней.
        return covering((first - 2).coerceAtLeast(0), after)
    }

    fun text(page: EditorPage): String =
        if (page.index == page.last) blocks[page.index].value
        else buildString(page.length) { for (i in page.index..page.last) append(blocks[i].value) }

    fun fullText(checkpoint: () -> Unit = {}): String {
        if (count == 1) return blocks.single().value
        return buildString(length) {
            for (block in blocks) {
                checkpoint()
                append(block.value)
            }
        }
    }

    /** Без склейки большого текста при каждом нажатии и проверке несохранённых правок. */
    fun sameText(other: EditorDocument): Boolean {
        if (this === other) return true
        if (length != other.length) return false
        var here = 0
        var there = 0
        var offset = 0
        while (offset < length) {
            val a = blocks[here].value
            val b = other.blocks[there].value
            val until = minOf(offsets[here + 1], other.offsets[there + 1])
            val i = offset - offsets[here]
            val j = offset - other.offsets[there]
            if ((a !== b || i != j) && !a.regionMatches(i, b, j, until - offset)) return false
            offset = until
            if (offset == offsets[here + 1]) here++
            if (offset == other.offsets[there + 1]) there++
        }
        return true
    }

    /** На стыке после удаления могут встретиться CR и LF. Перестраиваем только их соседей. */
    fun replace(page: EditorPage, value: String, checkpoint: () -> Unit = {}): EditorDocument {
        require(page.offset == offsets[page.index] && page.end == offsets[page.last + 1])
        if (text(page) == value) return this
        var first = page.index
        var last = page.last
        var body = value
        val left = blocks.getOrNull(first - 1)?.value
        val right = blocks.getOrNull(last + 1)?.value
        if (left != null && glued(left.last(), body.firstOrNull() ?: right?.firstOrNull())) {
            first--
            body = left + body
        }
        if (right != null && glued(body.lastOrNull(), right.first())) {
            last++
            body += right
        }
        val result = ArrayList<Block>(count + 1)
        result.addAll(blocks.subList(0, first))
        if (body.isNotEmpty()) {
            val single = if (body.length <= FIELD_LIMIT) Block(body) else null
            if (single != null && single.breaks <= FIELD_BREAKS) result.add(single)
            else split(body, result, checkpoint)
        }
        result.addAll(blocks.subList(last + 1, count))
        if (result.isEmpty()) result.add(Block(""))
        return EditorDocument(result)
    }

    companion object {
        // Запас нужен для набора в конце полностью заполненного блока.
        const val PART_LENGTH = 8192
        const val PART_BREAKS = 160
        const val FIELD_LIMIT = PART_LENGTH * 2
        const val FIELD_BREAKS = PART_BREAKS * 2
        const val FIND_LIMIT = 1024

        fun needsSplit(input: CharSequence): Boolean {
            if (input.length > FIELD_LIMIT) return true
            if (input.length <= FIELD_BREAKS) return false
            var n = 0
            for (i in input.indices) {
                val c = input[i]
                if (c == '\r' || c == '\n' && input.getOrNull(i - 1) != '\r') {
                    if (++n > FIELD_BREAKS) return true
                }
            }
            return false
        }

        fun build(text: String, checkpoint: () -> Unit = {}): EditorDocument {
            val blocks = ArrayList<Block>()
            if (text.isEmpty()) blocks.add(Block("")) else split(text, blocks, checkpoint)
            checkpoint()
            return EditorDocument(blocks)
        }

        private fun glued(a: Char?, b: Char?): Boolean =
            a == '\r' && b == '\n' || a?.isHighSurrogate() == true && b?.isLowSurrogate() == true

        private fun split(text: String, output: MutableList<Block>, checkpoint: () -> Unit) {
            var start = 0
            while (start < text.length) {
                checkpoint()
                val limit = minOf(text.length, start + PART_LENGTH)
                var i = start
                var newline = start
                var soft = start
                var n = 0
                while (i < limit && n < PART_BREAKS) {
                    val ch = text[i++]
                    when (ch) {
                        '\r', '\n' -> {
                            if (ch == '\r' && text.getOrNull(i) == '\n') {
                                if (i == limit) { i--; break }
                                i++
                            }
                            newline = i
                            n++
                        }
                        '>', ';', ' ', '}' -> soft = i
                    }
                }
                // Предпочитаем конец строки. У минифицированного HTML ищем край тега.
                val boundary = when {
                    i == text.length || n == PART_BREAKS -> i
                    newline - start >= PART_LENGTH / 2 -> newline
                    soft - start >= PART_LENGTH * 3 / 4 -> soft
                    else -> i
                }
                val safe = if (glued(text[boundary - 1], text.getOrNull(boundary))) boundary - 1 else boundary
                val end = textBoundary(text, start, safe).takeIf { it > start } ?: safe
                output.add(Block(text.substring(start, end)))
                start = end
            }
        }
    }
}
