package app.glassfm.feature.editor

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EditorPositionInvariantTest {
    @Test
    fun unicodeColumnsAndMixedEndingsAgreeInEditingAndReading() {
        val samples = listOf("", "🚀a\r\nя\rб\n\n", "a".repeat(8191) + "📂tail\nx", "🌇".repeat(5000) + "\r\nend",
            "A\r\n\nB\r".repeat(1500), "x\n".repeat(24000))
        val rng = Random(281407)
        for (text in samples) {
            val doc = EditorDocument.build(text)
            val index = IndexedLines.build(text)
            val lines = text.lines()
            repeat(140) {
                val line = if (it == 0) lines.size else rng.nextInt(1, lines.size + 1)
                val part = lines[line - 1]
                val column = rng.nextInt(1, part.codePointCount(0, part.length) + 2)
                val caret = doc.offsetAt(line, column)!!
                assertEquals(caret, index.offsetAt(line, column))
                val page = doc.covering(caret)
                val pos = editorPosition(doc.text(page), caret - page.offset, page.firstLine, page.firstColumn)
                assertEquals(EditorPosition(line, column), pos)
                assertFalse(text.getOrNull(caret)?.isLowSurrogate() == true)
                assertFalse(text.getOrNull(caret) == '\n' && text.getOrNull(caret - 1) == '\r')
            }
            assertNull(doc.offsetAt(0, 1))
            assertNull(doc.offsetAt(lines.size + 1, 1))
            assertNull(doc.offsetAt(1, 0))
            assertNull(doc.offsetAt(1, Int.MAX_VALUE))
            assertNull(index.offsetAt(0, 1))
            assertNull(index.offsetAt(lines.size + 1, 1))
        }
    }

    @Test
    fun longColumnJumpsAndLineNumbersKeepTheOriginalCoordinates() {
        val text = "x".repeat(1_400_000) + "\r\n🌅\n"
        val doc = EditorDocument.build(text)
        assertEquals(1_399_999, doc.offsetAt(1, 1_400_000))
        assertEquals(1_400_000, doc.offsetAt(1, 1_400_001))
        assertEquals(1_400_004, doc.offsetAt(2, 2))
        assertEquals(text.length, doc.offsetAt(3, 1))
        assertNull(doc.offsetAt(2, 3))
        val display = EditorLineNumbers("aa\r\nb\nc\rd", 77, continued = true)
        assertEquals("↳", display.label(0))
        assertNull(display.label(1)) // перенос по ширине
        assertEquals("78", display.label(4))
        assertEquals("79", display.label(6))
        assertEquals("80", display.label(8))
        val index = IndexedLines.build(text)
        var calls = 0
        assertTrue(runCatching {
            index.offsetAt(1, 1_350_000) { if (++calls == 5) throw CancellationException() }
        }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun editedBlocksRecomputeFollowingLinesAndColumns() {
        val doc = EditorDocument.build("Z".repeat(50_000))
        val page = doc.page(1)
        val inserted = "🙂\r\n\nA"
        val changed = doc.replace(page, inserted)
        assertEquals(page.offset + inserted.indexOf('A'), changed.offsetAt(3, 1))
        assertEquals(3, changed.page(2).firstLine)
        assertEquals(3, changed.page(1).lastLine)
        assertEquals(2, changed.page(2).firstColumn)
        assertEquals(1, doc.page(2).firstLine)
        assertEquals(2 * 8192 + 1, doc.page(2).firstColumn)
    }
}
