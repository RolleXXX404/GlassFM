package app.glassfm.feature.editor

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EditorDocumentInvariantTest {
    private val n = EditorDocument.PART_LENGTH

    @Test
    fun largeHtmlIsBoundedForMinifiedMarkupEmbeddedDataAndManyParagraphs() {
        for (unit in listOf("<div class=\"item\">text</div>", "R0lGODlh", "<p>text</p>\r\n", "a\n")) {
            val html = "<!doctype html>" + unit.repeat(1_400_000 / unit.length) + "</html>"
            val doc = EditorDocument.build(html)
            assertTrue(doc.count > 1)
            assertEquals(html, doc.fullText())
            var end = 0
            var lines = 1
            for (i in 0 until doc.count) {
                val page = doc.page(i)
                assertEquals(end, page.offset)
                assertTrue(page.length in 1..n)
                assertEquals(html.substring(end, page.end), doc.text(page))
                assertEquals(lines, page.firstLine)
                val breaks = doc.text(page).count { it == '\n' }
                assertTrue(breaks <= EditorDocument.PART_BREAKS)
                end = page.end
                lines += breaks
            }
            assertEquals(html.length, end)
            assertEquals(lines, doc.lineCount)
        }
    }

    @Test
    fun pageEdgesPreservePairsMarksAndOriginalLineEndings() {
        for (cluster in listOf("\r\n", "🪸", "и\u0306", "👩‍💻", "👍🏽", "a\u0301\u0302")) {
            for (cut in 1 until cluster.length) {
                val head = "x".repeat(n - cut)
                val doc = EditorDocument.build(head + cluster + "tail")
                assertEquals(head, doc.text(doc.page(0)))
                assertEquals(cluster + "tail", doc.text(doc.page(1)))
            }
        }
        val only = "a" + "\u0301".repeat(90_000)
        assertEquals(only, EditorDocument.build(only).fullText())
        val mixed = "абв\r\n\n🌅\rabc\r".repeat(4500)
        val doc = EditorDocument.build(mixed)
        assertEquals(mixed, doc.fullText())
        assertEquals(mixed.lines().size, doc.lineCount)
        for (i in 0 until doc.count - 1) {
            assertFalse(doc.text(doc.page(i)).endsWith('\r') && doc.text(doc.page(i + 1)).startsWith('\n'))
        }
    }

    @Test
    fun aSearchResultCrossingTheBoundaryCanBeReplacedWithoutTouchingTheTail() {
        val html = "a".repeat(n - 3) + "BEGIN" + "z".repeat(n * 2)
        val doc = EditorDocument.build(html)
        val page = doc.covering(n - 3, n + 2)
        assertEquals(0, page.index)
        assertEquals(1, page.last)
        assertTrue(doc.text(page).contains("BEGIN"))
        val edited = doc.replace(page, doc.text(page).replace("BEGIN", "Конец"))
        assertEquals(html.replace("BEGIN", "Конец"), edited.fullText())
        assertFalse(doc.sameText(edited))
        assertEquals(html, doc.fullText())
        assertTrue(doc.sameText(edited.replace(edited.page(0), edited.text(edited.page(0)).replace("Конец", "BEGIN"))))
    }

    @Test
    fun randomChangesAndPageSwitchingAgreeWithPlainStrings() {
        val random = Random(281325)
        val bodies = listOf("", "📂", "a".repeat(9000), "\r", "\n", "head\r\n", "x\n".repeat(325), "xyz", "k".repeat(24_000))
        var expected = "prefix".repeat(4500)
        var doc = EditorDocument.build(expected)
        repeat(210) { step ->
            val start = random.nextInt(doc.count)
            val page = doc.page(start, minOf(doc.count - 1, start + random.nextInt(2)))
            val value = bodies.random(random)
            expected = expected.replaceRange(page.offset, page.end, value)
            doc = doc.replace(page, value)
            assertEquals("шаг $step", expected, doc.fullText())
            assertEquals(expected.length, doc.length)
            assertEquals(expected.lineSequence().count(), doc.lineCount)
            assertTrue(doc.sameText(EditorDocument.build(expected)))
            val caret = random.nextInt(expected.length + 1)
            val visible = doc.covering(caret)
            assertTrue(caret in visible.offset..visible.end)
            assertEquals(expected.substring(visible.offset, visible.end), doc.text(visible))
            assertTrue(visible.length <= EditorDocument.FIELD_LIMIT)
        }
    }

    @Test
    fun emptyFinalNewlineAndCancellation() {
        for (text in listOf("", "\n", "\r\n", "a\n".repeat(160), "b".repeat(n))) {
            val doc = EditorDocument.build(text)
            assertEquals(1, doc.count)
            assertEquals(text, doc.text(doc.page(0)))
            assertEquals(text.lines().size, doc.lineCount)
        }
        var ticks = 0
        assertTrue(runCatching {
            EditorDocument.build("x".repeat(1_400_000)) { if (++ticks == 5) throw CancellationException() }
        }.exceptionOrNull() is CancellationException)
        assertEquals(5, ticks)
    }
}
