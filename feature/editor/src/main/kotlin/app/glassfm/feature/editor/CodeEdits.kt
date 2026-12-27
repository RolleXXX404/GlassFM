package app.glassfm.feature.editor

import java.io.IOException

/** Действия панели и внешней клавиатуры одинаково меняют историю документа. */
enum class CodeTool(val label: String, val description: String) {
    INDENT("Tab", "Увеличить отступ"), OUTDENT("−Tab", "Уменьшить отступ"),
    DUPLICATE("×2", "Дублировать строку или выделение"), COMMENT("/* */", "Добавить или убрать комментарий"),
    ANGLES("<>", "Угловые скобки"), END_TAG("</>", "Закрывающий тег"),
    QUOTES("\"\"", "Двойные кавычки"), SINGLE_QUOTES("''", "Одинарные кавычки"),
    PARENS("()", "Круглые скобки"), BRACES("{}", "Фигурные скобки"), SQUARE("[]", "Квадратные скобки"),
    EQUALS("=", "Знак равенства"), SLASH("/", "Косая черта"), COLON(":", "Двоеточие"), SEMICOLON(";", "Точка с запятой"),
}

internal data class DocumentChange(
    val doc: EditorDocument, val cursor: Int, val changedUnits: Int, val anchor: Int = cursor,
)

/** Неизменяемый запрос. Длинные логические строки обрабатываются в рабочем потоке.
 * Все индексы снаружи абсолютные, внутри операции относятся только к её окну. */
internal class CodeEdits(
    private val doc: EditorDocument,
    private val anchor: Int,
    private val cursor: Int,
    private val tool: CodeTool,
    private val language: CodeLanguage,
    private val indent: String,
) {
    private val lo = minOf(anchor, cursor)
    private val hi = maxOf(anchor, cursor)
    private val block = when (language) {
        CodeLanguage.HTML, CodeLanguage.XML, CodeLanguage.MARKDOWN -> "<!-- " to " -->"
        CodeLanguage.CSS -> "/* " to " */"
        else -> null
    }
    private val page = when {
        tool == CodeTool.COMMENT && lo != hi && block != null ->
            doc.covering((lo - block.first.length).coerceAtLeast(0), (hi + block.second.length).coerceAtMost(doc.length))
        tool == CodeTool.COMMENT || tool == CodeTool.OUTDENT ||
            tool == CodeTool.INDENT && lo != hi || tool == CodeTool.DUPLICATE && lo == hi -> doc.linesCovering(lo, hi)
        else -> doc.covering(lo, hi)
    }
    val large get() = page.length > EditorDocument.FIELD_LIMIT || page.lastLine - page.firstLine > EditorDocument.FIELD_BREAKS
    private val start = lo - page.offset
    private val end = hi - page.offset

    private class Edit(val from: Int, val to: Int, val value: String, val a: Int, val b: Int = a)

    fun apply(checkpoint: () -> Unit = {}): DocumentChange {
        checkpoint()
        val source = doc.text(page)
        fun split(at: Int): Boolean {
            if (at <= 0 || at >= source.length) return false
            val a = source[at - 1]
            val b = source[at]
            return a == '\r' && b == '\n' || a.isHighSurrogate() && b.isLowSurrogate()
        }
        if (split(start) || split(end)) throw IOException("Выделите символ или перевод строки целиком")
        fun insert(value: String) = Edit(start, end, value, start + value.length)
        fun surround(left: String, right: String) =
            Edit(start, end, left + source.substring(start, end) + right, start + left.length, end + left.length)
        val edit = when (tool) {
            CodeTool.ANGLES -> surround("<", ">")
            CodeTool.END_TAG -> surround("</", ">")
            CodeTool.QUOTES -> surround("\"", "\"")
            CodeTool.SINGLE_QUOTES -> surround("'", "'")
            CodeTool.PARENS -> surround("(", ")")
            CodeTool.SQUARE -> surround("[", "]")
            CodeTool.BRACES -> surround("{", "}")
            CodeTool.EQUALS, CodeTool.SLASH, CodeTool.COLON, CodeTool.SEMICOLON -> insert(tool.label)
            CodeTool.INDENT -> if (start == end) insert(indent) else lines(source, null, checkpoint)
            CodeTool.OUTDENT -> lines(source, null, checkpoint)
            CodeTool.DUPLICATE -> duplicate(source)
            CodeTool.COMMENT -> when {
                block != null -> comment(source, block.first, block.second)
                language == CodeLanguage.JSON -> null
                else -> lines(source, when (language) {
                    CodeLanguage.PYTHON, CodeLanguage.SHELL -> "# "
                    CodeLanguage.SQL -> "-- "
                    else -> "// "
                }, checkpoint)
            }
        } ?: return DocumentChange(doc, cursor, 0, anchor)
        checkSize(edit.value.length - (edit.to - edit.from))
        checkpoint()
        val result = source.replaceRange(edit.from, edit.to, edit.value)
        val next = doc.replace(page, result, checkpoint)
        val reverse = anchor > cursor
        return DocumentChange(
            next, page.offset + if (reverse) edit.a else edit.b,
            source.length + result.length, page.offset + if (reverse) edit.b else edit.a,
        )
    }

    private fun checkSize(extra: Int) {
        if (extra > 0 && doc.length.toLong() + extra > EditorFiles.EDIT_LIMIT) {
            throw IOException("Результат слишком большой — выделите фрагмент поменьше")
        }
    }

    private fun first(s: String) = s.lastIndexOfAny(EOL, start - 1) + 1
    private fun last(s: String) = s.indexOfAny(EOL, end).let { if (it < 0) s.length else it }

    private fun duplicate(s: String): Edit {
        if (start != end) return Edit(end, end, s.substring(start, end), end, end + end - start)
        val from = first(s)
        val to = last(s)
        val separator = when {
            s.startsWith("\r\n", to) -> "\r\n"
            to < s.length -> s[to].toString()
            from >= 2 && s.startsWith("\r\n", from - 2) -> "\r\n"
            from > 0 -> s[from - 1].toString()
            else -> "\n"
        }
        checkSize(to - from + separator.length)
        val copy = separator + s.substring(from, to)
        return Edit(to, to, copy, start + copy.length)
    }

    private fun comment(s: String, left: String, right: String): Edit {
        val a = if (start == end) first(s) else start
        val b = if (start == end) last(s) else end
        val outside = start != end && a >= left.length && s.startsWith(left, a - left.length) && s.startsWith(right, b)
        val wrapped = b - a >= left.length + right.length && s.startsWith(left, a) && s.startsWith(right, b - right.length)
        val from = if (outside) a - left.length else a
        val to = if (outside) b + right.length else b
        val remove = outside || wrapped
        val value = if (remove) s.substring(from + left.length, to - right.length) else s.substring(a, b)
        val delimiter = if (language == CodeLanguage.CSS) "*/" else "--"
        if (delimiter in value) {
            throw IOException("Внутри текста есть граница комментария — выделите другой фрагмент")
        }
        if (remove) {
            fun pos(i: Int) = (i - left.length).coerceIn(from, from + value.length)
            return Edit(from, to, value, pos(start), pos(end))
        }
        return Edit(a, b, left + value + right, start + left.length, end + left.length)
    }

    /** Конец выделения в первом столбце не захватывает следующую строку. */
    private fun lines(s: String, marker: String?, checkpoint: () -> Unit): Edit {
        val first = first(s)
        val positions = ArrayList<Int>()
        var i = first
        do {
            checkpoint()
            var at = i
            if (marker != null) {
                while (at < s.length && (s[at] == ' ' || s[at] == '\t')) at++
            }
            positions.add(at)
            val eol = s.indexOfAny(EOL, at)
            if (eol < 0) break
            i = eol + if (s.startsWith("\r\n", eol)) 2 else 1
        } while (i < end)
        val remove = marker != null && positions.all { s.startsWith(marker, it) }
        var a = start
        var b = end
        var previous = first
        val value = buildString {
            for (at in positions) {
                append(s, previous, at)
                var drop = 0
                val prefix = when {
                    marker != null && remove -> { drop = marker.length; "" }
                    marker != null -> marker
                    tool == CodeTool.INDENT -> indent
                    else -> {
                        if (s.getOrNull(at) == '\t') drop = 1
                        else while (drop < indent.length && s.getOrNull(at + drop) == ' ') drop++
                        ""
                    }
                }
                if (start >= at) a += prefix.length - minOf(drop, start - at)
                if (end >= at) b += prefix.length - minOf(drop, end - at)
                append(prefix)
                previous = at + drop
            }
        }
        return Edit(first, previous, value, a, b)
    }

    private companion object {
        val EOL = charArrayOf('\r', '\n')
    }
}
