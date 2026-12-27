package app.glassfm.feature.editor

import app.glassfm.core.model.textBoundary

internal typealias PaintToken = (Ink, Int, Int) -> Unit

/** Проход по исходнику. Строки в атрибутах могут содержать >, а комментарии,
 * script и style — текст, похожий на теги. Содержимое нигде не исполняется. */
internal class MarkupScanner(
    private val source: String,
    private val html: Boolean,
    private val checkpoint: () -> Unit = {},
) {
    private var i = 0
    private var nextCheck = 0
    private val length = source.length

    fun scan(
        paint: PaintToken? = null,
        code: ((CodeLanguage, Int, Int) -> Unit)? = null,
        visit: ((String, String?, Int, Int) -> Boolean)? = null,
    ) {
        while (i < length) {
            tick()
            if (source[i] != '<') { i++; continue }
            val start = i++
            if (source.startsWith("!--", i)) {
                i += 3
                skip("-->")
                paint?.invoke(Ink.COMMENT, start, i)
                continue
            }
            if (source.startsWith("![CDATA[", i)) {
                i += 8
                skip("]]>")
                continue
            }
            val closing = source.getOrNull(i) == '/'
            if (closing) i++
            val nameStart = i
            if (source.getOrNull(i) == '!' || source.getOrNull(i) == '?') i++
            while (i < length && nameChar(source[i])) advance()
            if (nameStart == i) continue
            val name = if (i - nameStart <= 64) source.substring(nameStart, i).lowercase() else ""
            paint?.invoke(Ink.TAG, start, i)
            var id: String? = null
            var complete = false
            while (i < length) {
                skipSpaces()
                when (source.getOrNull(i)) {
                    null, '<' -> break
                    '>' -> {
                        complete = true
                        i++
                        break
                    }
                    else -> Unit
                }
                val key = i
                while (i < length && nameChar(source[i])) advance()
                if (i == key) { advance(); continue }
                paint?.invoke(Ink.FIELD, key, i)
                val isId = i - key == 2 && source.regionMatches(key, "id", 0, 2, true)
                skipSpaces()
                if (source.getOrNull(i) != '=') continue
                i++
                skipSpaces()
                if (i >= length) break
                val value = i
                val quote = source[i].takeIf { it == '"' || it == '\'' }
                if (quote != null) {
                    i++
                    while (i < length && source[i] != quote) advance()
                } else {
                    while (i < length && source[i] != '>' && source[i] != '<' && !source[i].isWhitespace()) advance()
                }
                val begin = if (quote == null) value else value + 1
                if (isId && visit != null && begin < i) id = excerpt(source, begin, i, 64)
                if (quote != null && i < length) i++
                if (i > value) paint?.invoke(Ink.STRING, value, i)
            }
            if (!complete || closing) continue
            if (visit != null && !visit(name, id, start, i)) return
            // Примеры разметки в текстовом поле или заголовке не образуют новые разделы.
            if (!html || name !in textElements) continue
            val body = i
            val end = "</$name"
            while (i < length) {
                if (source[i] == '<' && source.regionMatches(i, end, 0, end.length, true)) {
                    val next = source.getOrNull(i + end.length)
                    if (next == null || next == '>' || next == '/' || next.isWhitespace()) break
                }
                advance()
            }
            when (name) {
                "script" -> code?.invoke(CodeLanguage.JS, body, i)
                "style" -> code?.invoke(CodeLanguage.CSS, body, i)
            }
        }
        checkpoint()
    }

    private fun skip(until: String) {
        while (i < length) {
            if (source.startsWith(until, i)) {
                i += until.length
                return
            }
            advance()
        }
    }

    private fun nameChar(c: Char) = c.isLetterOrDigit() || c == '_' || c == '-' || c == '.' || c == ':'
    private fun skipSpaces() { while (i < length && source[i].isWhitespace()) advance() }
    private fun advance() { i++; tick() }

    private fun tick() {
        if (i >= nextCheck) {
            checkpoint()
            nextCheck = i + 4096
        }
    }

    private companion object {
        val textElements = setOf("script", "style", "textarea", "title", "iframe", "xmp", "noembed", "noframes")
    }
}

private fun excerpt(source: String, start: Int, end: Int, limit: Int): String {
    val stop = if (end - start <= limit) end else textBoundary(source, start, start + limit)
    return source.substring(start, stop).trim().replace('\r', ' ').replace('\n', ' ')
}

/** Ссылки на позиции в снимке документа. Никаких копий разметки или больших атрибутов. */
class HtmlOutline private constructor(val entries: List<Entry>, val truncated: Boolean) {
    data class Entry(val offset: Int, val line: Int, val column: Int, val label: String)

    companion object {
        internal const val LIMIT = 2000
        private val headings = setOf("title", "h1", "h2", "h3", "h4", "h5", "h6")
        private val sections = setOf("head", "body", "main", "nav", "section", "article", "aside", "header", "footer", "form", "style", "script")

        internal fun read(source: String, checkpoint: () -> Unit = {}): HtmlOutline {
            val entries = ArrayList<Entry>()
            var truncated = false
            var line = 1
            var column = 1
            var counted = 0
            var nextCheck = 0
            MarkupScanner(source, html = true, checkpoint).scan { name, id, start, end ->
                if (name !in headings && name !in sections && id == null) return@scan true
                if (entries.size == LIMIT) {
                    truncated = true
                    return@scan false
                }
                while (counted < start) {
                    if (counted >= nextCheck) {
                        checkpoint()
                        nextCheck = counted + 4096
                    }
                    when (val c = source[counted++]) {
                        '\r' -> {
                            if (source.getOrNull(counted) == '\n') counted++
                            line++
                            column = 1
                        }
                        '\n' -> {
                            line++
                            column = 1
                        }
                        else -> {
                            if (c.isHighSurrogate() && source.getOrNull(counted)?.isLowSurrogate() == true) counted++
                            column++
                        }
                    }
                }
                val title = if (name in headings) {
                    var stop = end
                    while (stop < source.length && stop - end <= 80 && source[stop] != '<') stop++
                    excerpt(source, end, stop, 80)
                } else ""
                val label = buildString {
                    append('<').append(name).append('>')
                    if (!id.isNullOrBlank()) append(" #").append(id)
                    if (title.isNotBlank()) append(" · ").append(title)
                }
                entries += Entry(start, line, column, label)
                true
            }
            return HtmlOutline(entries, truncated)
        }
    }
}
