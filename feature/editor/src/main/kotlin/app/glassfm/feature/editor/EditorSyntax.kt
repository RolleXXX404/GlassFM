package app.glassfm.feature.editor

import app.glassfm.core.model.extensionOf

enum class CodeLanguage(val title: String) {
    HTML("HTML"), XML("XML"), CSS("CSS"), JS("JavaScript"), TS("TypeScript"), JSON("JSON"),
    KOTLIN("Kotlin"), JAVA("Java"), RUST("Rust"), PYTHON("Python"), SHELL("Shell"), SQL("SQL"), MARKDOWN("Markdown");

    companion object {
        fun of(name: String): CodeLanguage? = when (extensionOf(name)) {
            "html", "htm" -> HTML
            "xml" -> XML
            "css", "scss" -> CSS
            "js", "mjs", "jsx" -> JS
            "ts", "tsx" -> TS
            "json" -> JSON
            "kt", "kts" -> KOTLIN
            "java" -> JAVA
            "rs" -> RUST
            "py" -> PYTHON
            "sh", "bash", "zsh" -> SHELL
            "sql" -> SQL
            "md", "markdown" -> MARKDOWN
            else -> null
        }
    }
}

internal enum class Ink { TAG, FIELD, STRING, KEYWORD, NUMBER, COMMENT }

/** Цвета относятся только к показу. Общий предел для всех вложенных языков
 * не позволяет плотной разметке создать неограниченное число стилей. */
internal object EditorSyntax {
    const val MAX_SPANS = 1024
    private val keywords = setOf(
        "abstract", "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "data",
        "def", "do", "else", "enum", "export", "extends", "false", "False", "final", "finally", "fn", "for",
        "from", "fun", "function", "if", "impl", "import", "in", "interface", "internal", "is", "let", "match",
        "mod", "mut", "new", "None", "null", "object", "override", "package", "private", "protected", "pub",
        "public", "return", "self", "static", "struct", "super", "suspend", "switch", "this", "throw", "trait",
        "true", "True", "try", "type", "undefined", "use", "val", "var", "void", "when", "while", "with", "yield",
    )
    private val sql = setOf(
        "select", "from", "where", "order", "by", "group", "join", "on", "and", "or", "not", "into", "like",
        "create", "table", "insert", "update", "set", "delete", "as", "null", "limit", "values", "distinct",
    )

    fun color(source: String, language: CodeLanguage, from: Int = 0, until: Int = source.length, emit: PaintToken) =
        color(source, language, listOf(from..<until), emit)

    /** Диапазоны и токены идут по порядку. Длинный токен, пересекающий несколько
     * видимых строк, расходует лимит один раз. */
    fun color(source: String, language: CodeLanguage, areas: List<IntRange>, emit: PaintToken) {
        if (areas.isEmpty()) return
        var count = 0
        var index = 0
        fun paint(ink: Ink, start: Int, end: Int) {
            if (start >= end || count == MAX_SPANS) return
            while (index < areas.size && areas[index].last < start) index++
            if (index == areas.size || areas[index].first >= end) return
            count++
            emit(ink, start, end)
        }
        when (language) {
            CodeLanguage.HTML, CodeLanguage.XML -> MarkupScanner(source, language == CodeLanguage.HTML).scan(
                paint = ::paint,
                code = { nested, from, until -> code(source, nested, from, until, ::paint) },
            )
            CodeLanguage.MARKDOWN -> {
                var i = 0
                while (i < source.length && count < MAX_SPANS) {
                    val start = i
                    while (i < source.length && source[i] != '\n' && source[i] != '\r') i++
                    when (source[start]) {
                        '#' -> paint(Ink.TAG, start, i)
                        '>' -> paint(Ink.COMMENT, start, i)
                        '`' -> paint(Ink.STRING, start, i)
                    }
                    i++
                }
            }
            else -> code(source, language, 0, source.length, ::paint)
        }
    }

    private fun code(s: String, language: CodeLanguage, from: Int, until: Int, paint: PaintToken) {
        val hash = language == CodeLanguage.PYTHON || language == CodeLanguage.SHELL
        val slash = !hash && language != CodeLanguage.SQL && language != CodeLanguage.JSON
        fun field(end: Int): Boolean {
            var j = end
            while (j < until && s[j].isWhitespace()) j++
            return j < until && s[j] == ':'
        }
        var i = from
        while (i < until) {
            val start = i
            val c = s[i++]
            val next = if (i < until) s[i] else null
            when {
                hash && c == '#' || slash && c == '/' && next == '/' || language == CodeLanguage.SQL && c == '-' && next == '-' -> {
                    while (i < until && s[i] != '\n' && s[i] != '\r') i++
                    paint(Ink.COMMENT, start, i)
                }
                (slash || language == CodeLanguage.SQL) && c == '/' && next == '*' -> {
                    i++
                    while (i < until && !(s[i] == '*' && i + 1 < until && s[i + 1] == '/')) i++
                    i = minOf(until, i + 2)
                    paint(Ink.COMMENT, start, i)
                }
                c == '"' || c == '\'' || c == '`' -> {
                    while (i < until) {
                        val ch = s[i++]
                        if (ch == c) break
                        if (ch == '\\' && i < until) i++
                    }
                    paint(if (field(i)) Ink.FIELD else Ink.STRING, start, i)
                }
                c in '0'..'9' -> {
                    while (i < until && (s[i].isLetterOrDigit() || s[i] == '.' || s[i] == '_')) i++
                    paint(Ink.NUMBER, start, i)
                }
                c == '_' || c.isLetter() -> {
                    while (i < until && (s[i].isLetterOrDigit() || s[i] == '_' || language == CodeLanguage.CSS && s[i] == '-')) i++
                    if (field(i)) paint(Ink.FIELD, start, i)
                    else if (i - start <= 12) {
                        val word = s.substring(start, i)
                        val known = if (language == CodeLanguage.SQL) word.lowercase() in sql else word in keywords
                        if (known) paint(Ink.KEYWORD, start, i)
                    }
                }
            }
        }
    }
}
