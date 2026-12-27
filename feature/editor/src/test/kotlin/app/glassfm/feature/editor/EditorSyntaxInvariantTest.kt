package app.glassfm.feature.editor

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EditorSyntaxInvariantTest {
    private fun tokens(name: String, code: String): List<Pair<Ink, String>> {
        var last = 0
        return buildList {
            EditorSyntax.color(code, CodeLanguage.of(name)!!) { kind, a, b ->
                assertTrue(a >= last && a < b && b <= code.length)
                assertFalse(code[a].isLowSurrogate())
                assertFalse(code[b - 1].isHighSurrogate())
                last = b
                add(kind to code.substring(a, b))
            }
        }
    }

    @Test
    fun markupUnderstandsQuotedAnglesCommentsAndInlineCode() {
        val html = "<!-- <b>текст</b> -->\n<div title=\"2 > 1\" id='area'>🙂</div>" +
            "<script>const text = '<svg id=\"fake\">';</script><style>.box { color: red }</style>"
        val parts = tokens("Главная.HTML", html)
        assertTrue(Ink.COMMENT to "<!-- <b>текст</b> -->" in parts)
        assertTrue(Ink.FIELD to "title" in parts)
        assertTrue(Ink.STRING to "\"2 > 1\"" in parts)
        assertTrue(Ink.STRING to "'area'" in parts)
        assertTrue(Ink.KEYWORD to "const" in parts)
        assertTrue(parts.none { it.first == Ink.TAG && "svg" in it.second })
        assertNull(CodeLanguage.of("note.txt"))
        assertEquals(CodeLanguage.HTML, CodeLanguage.of("a.HtM"))
    }

    @Test
    fun codeAndDataUseLiteralOffsetsAndRespectEscapes() {
        val data = "{\"items\": [true, 123, \"a\\\"b\"], \"none\": null}"
        val parts = tokens("data.json", data)
        assertTrue(Ink.FIELD to "\"items\"" in parts)
        assertTrue(Ink.STRING to "\"a\\\"b\"" in parts)
        assertTrue(Ink.NUMBER to "123" in parts)
        assertTrue(Ink.KEYWORD to "true" in parts)
        assertTrue(Ink.KEYWORD to "null" in parts)
        val kotlin = tokens("x.kt", "val url = \"https://local\" // 4")
        assertTrue(Ink.KEYWORD to "val" in kotlin)
        assertTrue(Ink.STRING to "\"https://local\"" in kotlin)
        assertTrue(Ink.COMMENT to "// 4" in kotlin)
        assertTrue(Ink.COMMENT to "# пример" in tokens("page.py", "def page(): # пример"))
    }

    @Test
    fun incompleteAndDenseInputCannotRunPastTheStyleBudget() {
        val rng = Random(281428)
        val alphabet = listOf("☕", "🌇", "ё", "<", ">", "/", "#", "!", "=", "<!--", "\"", "'", "a", "-", "\r", "\n", " ", "2")
        val sources = List(48) { buildString { repeat(200) { append(alphabet.random(rng)) } } } +
            listOf("<a b='x'>".repeat(2000), "x".repeat(8192), "<".repeat(16384), "/*".repeat(1000), "<!--", "<script>")
        for (name in listOf("x.html", "x.xml", "x.json", "x.css", "x.rs", "x.py", "x.md")) {
            for (source in sources) {
                val parts = tokens(name, source)
                assertTrue(parts.size <= EditorSyntax.MAX_SPANS)
            }
        }
    }

    @Test
    fun onlyVisibleTokensSpendTheHighlightBudget() {
        val source = "<i id='xy'>a</i>".repeat(5000) + "<h2>конец</h2>"
        val tail = source.indexOf("<h2>")
        val tokens = mutableListOf<Int>()
        EditorSyntax.color(source, CodeLanguage.HTML, tail, source.length) { _, from, _ -> tokens += from }
        assertEquals(listOf(tail, source.indexOf("</h2>")), tokens)
    }

    @Test
    fun hiddenColumnsDoNotSpendTheStyleBudgetAndLongTokensAreEmittedOnce() {
        val tail = "<h2 id='end'>Финиш</h2>"
        val source = "<i id='xy'>a</i>".repeat(480) + tail
        val offset = source.indexOf(tail)
        val visible = listOf(0 until 70, offset until source.length)
        val styles = mutableListOf<Int>()
        EditorSyntax.color(source, CodeLanguage.HTML, visible) { _, start, _ -> styles += start }
        assertTrue(offset in styles && 0 in styles)
        assertTrue(styles.all { start -> visible.any { start in it } })
        val comment = "<!-- " + "x".repeat(9000) + " -->"
        var count = 0
        EditorSyntax.color(comment, CodeLanguage.HTML, visible) { kind, start, end ->
            assertEquals(Ink.COMMENT, kind)
            assertEquals(0, start)
            assertEquals(comment.length, end)
            count++
        }
        assertEquals(1, count)
    }

    @Test
    fun outlineUsesRealTagsOnlyAndNavigatesByExactSourceOffsets() {
        val text = "<!doctype html>\r\n<title>Галерея</title>\n" +
            "<!-- <h1>ложный</h1> --><script>let s = '<h2>скрыто</h2>';</script>\n" +
            "<style>/* <section id='ignore'> */</style><main id='sky'>\r" +
            "<H2 data-x='>'>Лето 🌇</H2><a id=next>дальше</a></main>"
        val outline = HtmlOutline.read(text)
        val items = outline.entries
        assertFalse(outline.truncated)
        assertTrue(items.any { it.offset == text.indexOf("<title>") && it.label.contains("Галерея") && it.line == 2 })
        assertTrue(items.any { it.offset == text.indexOf("<main") && "sky" in it.label })
        assertTrue(items.any { it.offset == text.indexOf("<H2") && it.label.contains("Лето 🌇") && it.line == 5 })
        assertTrue(items.any { it.offset == text.indexOf("<a id") && "next" in it.label })
        assertTrue(items.none { "ложный" in it.label || "скрыто" in it.label || "ignore" in it.label })
        for (entry in items) {
            assertEquals('<', text[entry.offset])
            assertEquals(text.substring(0, entry.offset).lines().size, entry.line)
            assertEquals(editorPosition(text, entry.offset).column, entry.column)
        }
    }

    @Test
    fun htmlTextFieldsDoNotCreateFakeDestinations() {
        val source = "<TITLE>Пример <h1>ложный</h1></TITLE>" +
            "<textarea id=source><section id='example'><h2>скрыто</h2></section></textarea>" +
            "<iframe><main id='fallback'></main></iframe><h1>Начало</h1>"
        val entries = HtmlOutline.read(source).entries
        assertEquals(listOf(0, source.indexOf("<textarea"), source.lastIndexOf("<h1>")), entries.map { it.offset })
        assertTrue(entries[1].label.endsWith("#source"))
        assertFalse(tokens("index.html", source).any { it.first == Ink.TAG && it.second == "<section" })
        assertTrue(tokens("index.xml", source).any { it.first == Ink.TAG && it.second == "<section" })
    }

    @Test
    fun aGiantAttributeDoesNotHideTheTailOrPreventCancellation() {
        val source = "<img src='data:image/png;base64," + "A".repeat(1_400_000) + "'><h1>Финиш</h1>"
        val outline = HtmlOutline.read(source)
        assertEquals(source.indexOf("<h1>"), outline.entries.single().offset)
        assertEquals(source.indexOf("<h1>") + 1, outline.entries.single().column)
        var calls = 0
        assertTrue(runCatching {
            HtmlOutline.read(source) { if (++calls == 5) throw CancellationException() }
        }.exceptionOrNull() is CancellationException)
        assertEquals(5, calls)
        val big = HtmlOutline.read("<h3>заголовок</h3>".repeat(100_000))
        assertTrue(big.truncated)
        assertEquals(HtmlOutline.LIMIT, big.entries.size)
        val huge = HtmlOutline.read("<section id='" + "🌇".repeat(70_000) + "'>")
        assertTrue(huge.entries.single().label.length < 180)
    }
}
