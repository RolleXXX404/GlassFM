package app.glassfm.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

class CodeEditsInvariantTest {
    private fun edit(
        source: String, tool: CodeTool, start: Int, end: Int = start,
        language: CodeLanguage = CodeLanguage.HTML, indent: String = "  ",
    ): DocumentChange {
        val doc = EditorDocument.build(source)
        val change = CodeEdits(doc, start, end, tool, language, indent).apply()
        assertEquals(source, doc.fullText())
        assertTrue(change.anchor in 0..change.doc.length)
        assertTrue(change.cursor in 0..change.doc.length)
        return change
    }

    @Test
    fun delimitersSurroundOnlyTheSelectionAndRespectDirection() {
        val html = "<h1>🌇</h1>"
        val quoted = edit(html, CodeTool.QUOTES, 6, 4)
        assertEquals("<h1>\"🌇\"</h1>", quoted.doc.fullText())
        assertEquals(7, quoted.anchor)
        assertEquals(5, quoted.cursor)
        val empty = edit("", CodeTool.ANGLES, 0)
        assertEquals("<>", empty.doc.fullText())
        assertEquals(1, empty.cursor)
        assertEquals(1, empty.anchor)
        val equal = edit("className", CodeTool.EQUALS, 5, 9)
        assertEquals("class=", equal.doc.fullText())
        assertEquals(6, equal.cursor)
    }

    @Test
    fun indentAndOutdentAreInversesAcrossMixedLinesAndSkipTheLastBoundary() {
        val text = "a\r\n\tb\rc\nlast"
        val end = text.indexOf("last")
        val change = edit(text, CodeTool.INDENT, end, 0)
        val result = change.doc.fullText()
        assertEquals("  a\r\n  \tb\r  c\nlast", result)
        assertEquals(end + 6, change.anchor)
        assertEquals(2, change.cursor)
        val restored = edit(result, CodeTool.OUTDENT, change.anchor, change.cursor)
        assertEquals(text, restored.doc.fullText())
        assertEquals(0, restored.cursor)
        assertEquals(end, restored.anchor)
        assertEquals("a\r\nb\rc\nlast", edit(text, CodeTool.OUTDENT, 4).doc.fullText())
        assertEquals("a\tb", edit("ab", CodeTool.INDENT, 1, indent = "\t").doc.fullText())
    }

    @Test
    fun duplicatePreservesLineEndingPositionAndPartialSelection() {
        val middle = edit("one\r\ntwo\rend", CodeTool.DUPLICATE, 6)
        assertEquals("one\r\ntwo\rtwo\rend", middle.doc.fullText())
        assertEquals(10, middle.cursor)
        assertEquals("line\r\nend\r\nend", edit("line\r\nend", CodeTool.DUPLICATE, 9).doc.fullText())
        assertEquals("a\n\n", edit("a\n", CodeTool.DUPLICATE, 2).doc.fullText())
        val selected = edit("abcde", CodeTool.DUPLICATE, 4, 2)
        assertEquals("abcdcde", selected.doc.fullText())
        assertEquals(6, selected.anchor)
        assertEquals(4, selected.cursor)
    }

    @Test
    fun commentToggleRestoresSelectedTextAndNeverIntroducesNestedDelimiters() {
        val text = "<b>Свет</b>"
        val wrapped = edit(text, CodeTool.COMMENT, 3, 7)
        assertEquals("<b><!-- Свет --></b>", wrapped.doc.fullText())
        val unwrapped = edit(wrapped.doc.fullText(), CodeTool.COMMENT, wrapped.anchor, wrapped.cursor)
        assertEquals(text, unwrapped.doc.fullText())
        assertEquals(3, unwrapped.anchor)
        assertEquals(7, unwrapped.cursor)
        val snippet = "  a = 1\r\n  b = 2\nc"
        val python = edit(snippet, CodeTool.COMMENT, 0, snippet.lastIndex, CodeLanguage.PYTHON)
        assertEquals("  # a = 1\r\n  # b = 2\nc", python.doc.fullText())
        assertEquals(snippet, edit(python.doc.fullText(), CodeTool.COMMENT, python.anchor, python.cursor, CodeLanguage.PYTHON).doc.fullText())
        assertTrue(runCatching { edit("a --> b", CodeTool.COMMENT, 0, 7) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { edit("a */ b", CodeTool.COMMENT, 0, 6, CodeLanguage.CSS) }.exceptionOrNull() is IOException)
        assertEquals("{}", edit("{}", CodeTool.COMMENT, 0, 2, CodeLanguage.JSON).doc.fullText())
    }

    @Test
    fun neitherPartialCharactersNorTwoAdjacentCommentsAreRewritten() {
        val original = "<!-- a --> <!-- b -->"
        for ((text, from, to, tool) in listOf(
            Invalid("a🌇b", 2, 2, CodeTool.BRACES),
            Invalid("a\r\nb", 0, 2, CodeTool.QUOTES),
            Invalid(original, 0, original.length, CodeTool.COMMENT),
        )) {
            assertTrue(runCatching { edit(text, tool, from, to) }.exceptionOrNull() is IOException)
        }
    }

    private data class Invalid(val text: String, val from: Int, val to: Int, val tool: CodeTool)

    @Test
    fun aLongLineIsOneUnitAcrossManyPartsAndOneUndoRestoresTheEntireFile() {
        val longLine = "x".repeat(780_000)
        val input = "top\n" + longLine + "\r\ntail"
        val doc = EditorDocument.build(input)
        val session = EditorSession(doc)
        val at = 529_689
        session.select(at, at)
        val operation = CodeEdits(doc, at, at, CodeTool.DUPLICATE, CodeLanguage.HTML, "  ")
        assertTrue(operation.large)
        val change = operation.apply()
        session.applyDocument(change.doc, change.cursor, change.changedUnits, change.anchor)
        assertEquals("top\n" + longLine + "\r\n" + longLine + "\r\ntail", session.document.fullText())
        assertEquals(at + longLine.length + 2, session.page.offset + session.end)
        assertTrue(session.visible.length <= EditorDocument.FIELD_LIMIT)
        assertTrue(session.undo())
        assertSame(doc, session.document)
        assertEquals(at, session.page.offset + session.end)
        assertFalse(session.modified)
        assertTrue(session.redo())
        assertSame(change.doc, session.document)
        val huge = "x".repeat(1_400_000)
        assertTrue(runCatching { edit(huge, CodeTool.DUPLICATE, 931_000) }.exceptionOrNull() is IOException)
    }

    @Test
    fun randomSelectionsKeepUntouchedPrefixSuffixAndValidUnicode() {
        val rng = Random(281551)
        val alphabet = listOf("☕", "🌇", "e\u0301", "а", "\r\n", "a", "-", "\n", " ", "2")
        repeat(250) {
            val left = List(rng.nextInt(10)) { alphabet.random(rng) }.joinToString("")
            val body = List(rng.nextInt(1, 15)) { alphabet.random(rng) }.joinToString("")
            val right = List(rng.nextInt(10)) { alphabet.random(rng) }.joinToString("")
            val source = left + body + right
            val change = edit(source, CodeTool.BRACES, left.length, left.length + body.length)
            val actual = change.doc.fullText()
            assertEquals(left + "{" + body + "}" + right, actual)
            assertEquals(body, actual.substring(change.anchor, change.cursor))
            assertEquals(actual, actual.toByteArray().decodeToString(throwOnInvalidSequence = true))
        }
    }
}
