package app.glassfm.feature.editor

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EditorIndexInvariantTest {
    @Test
    fun sourceOffsetsLocateVisibleFragmentsWithoutChangingLogicalLines() {
        val source = "head\r\n" + "а".repeat(2047) + "🌅" + "x".repeat(51000) + "\r\n\n" + "z\r".repeat(501)
        val table = IndexedLines.build(source)
        for (i in 0 until table.rowCount) {
            val row = table.row(i)
            assertEquals(i, table.rowAt(row.start))
            assertEquals(row.text, source.substring(row.start, row.start + row.text.length))
            val until = if (i == table.rowCount - 1) source.length + 1 else table.row(i + 1).start
            assertEquals(i, table.rowAt(until - 1))
        }
        assertEquals(0, IndexedLines.build("").rowAt(0))
        assertTrue(runCatching { table.rowAt(-1) }.isFailure)
        assertTrue(runCatching { table.rowAt(source.length + 1) }.isFailure)
    }

    @Test
    fun `sparse line index agrees with Kotlin lines forwards backwards and across anchors`() {
        val rng = Random(271400)
        val rows = listOf("", "a", "🌇", "текст", "объект\t4", "\r", "\r\n", "\n\r", "\n", "абв\n")
        val sources = listOf("", "\r\n", "\r\r\n", "x".repeat(90_000) + "\r\nконец\n",
            "x\r\n".repeat(8192), rows.joinToString("")) + List(32) {
            buildString { repeat(1000) { append(rows.random(rng)) } }
        }
        for (text in sources) {
            val actual = IndexedLines.build(text)
            val expected = text.lines()
            assertEquals(expected.size, actual.size)
            assertTrue(runCatching { actual[-1] }.exceptionOrNull() is IndexOutOfBoundsException)
            assertTrue(runCatching { actual[actual.size] }.exceptionOrNull() is IndexOutOfBoundsException)
            for (i in expected.indices.reversed()) assertEquals("строка $i", expected[i], actual[i])
            repeat(10) {
                val index = rng.nextInt(expected.size)
                assertEquals(expected[index], actual[index])
            }
        }
    }

    @Test
    fun `long lines render in bounded parts without changing logical numbering or splitting emoji`() {
        val text = "a".repeat(2047) + "🌅" + "я".repeat(65_000) + "\r\n\n" + "ю".repeat(4096) + "\r"
        val table = IndexedLines.build(text)
        val original = text.lines()
        val joined = List(table.size) { StringBuilder() }
        assertTrue(table.rowCount > table.size)
        for (i in 0 until table.rowCount) {
            val row = table.row(i)
            assertTrue(row.text.length <= 2049)
            assertTrue(row.text.firstOrNull()?.isLowSurrogate() != true)
            assertTrue(row.text.lastOrNull()?.isHighSurrogate() != true)
            assertEquals(joined[row.line].isNotEmpty(), row.continued)
            joined[row.line].append(row.text)
        }
        assertEquals(original, joined.map { it.toString() })
        assertEquals(original, table)
    }

    @Test
    fun combinedLettersAndEmojiMoveTogetherAtTheEdgeOfALongRow() {
        for (sign in listOf("и\u0306", "е\u0308", "a\u0302\u0301", "🌇", "👩‍💻", "👍🏽")) {
            for (cut in 1 until sign.length) {
                val before = "я".repeat(2048 - cut)
                val rows = IndexedLines.build("первый\n" + before + sign + " и далее")
                assertEquals(sign, before, rows.row(1).text)
                assertEquals(sign, sign + " и далее", rows.row(2).text)
                assertEquals(1, rows.row(2).line)
                assertTrue(rows.row(2).continued)
            }
        }
        val single = "a" + "\u0301".repeat(20_000)
        val rows = IndexedLines.build(single)
        assertTrue(rows.rowCount > 1)
        assertEquals(single, (0 until rows.rowCount).joinToString("") { rows.row(it).text })
    }

    @Test
    fun `millions of blank lines require only one anchor per block`() {
        val n = 2 * 1024 * 1024
        val rows = IndexedLines.build("\n".repeat(n) + "хвост")
        assertEquals(n + 1, rows.size)
        assertTrue(rows.anchorCount <= 1 + n / 128)
        assertEquals("", rows[n - 1])
        assertEquals("хвост", rows[n])
    }

    @Test
    fun `line indexing and searches honour cancellation even without any match`() {
        var ticks = 0
        fun stop() { if (++ticks == 3) throw CancellationException() }
        val text = "a".repeat(128 * 1024)
        assertTrue(runCatching { IndexedLines.build(text, ::stop) }.exceptionOrNull() is CancellationException)
        ticks = 0
        assertTrue(runCatching { EditorMatches.find(text, "ноль", ::stop) }.exceptionOrNull() is CancellationException)
        ticks = 0
        assertTrue(runCatching { EditorMatches.find(text, "aaa🌅", ::stop) }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun `match index stays compatible with String search and nonoverlap rules`() {
        val rng = Random(271420)
        val symbols = listOf("а", "А", "b", "B", "İ", "i", "Σ", "ς", "σ", "🌅", "𐐨", "𐐀", " ", "е", "ё", "\n", "\u0307")
        repeat(400) {
            val text = buildString { repeat(160) { append(symbols.random(rng)) } }
            val term = buildString { repeat(rng.nextInt(1, 4)) { append(symbols.random(rng)) } }
            val expected = mutableListOf<Int>()
            var i = 0
            while (true) {
                val found = text.indexOf(term, i, ignoreCase = true)
                if (found < 0) break
                expected += found
                i = found + term.length
            }
            val scan = EditorMatches.find(text, term)
            val actual = mutableListOf<Int>()
            scan.forEachIn(0, text.length) { offset -> actual += offset }
            assertEquals(term, expected, actual)
            assertEquals(actual.size, scan.count)
        }
    }

    @Test
    fun `long repeated prefixes have a single result at the right position`() {
        val text = "а".repeat(512 * 1024) + "Б"
        val query = "А".repeat(16 * 1024) + "б"
        val hits = EditorMatches.find(text, query)
        assertEquals(1, hits.count)
        assertEquals(text.length - query.length, hits.next(0, 0, false))
        val unicode = EditorMatches.find(text + "🌅", query + "🌅")
        assertEquals(1, unicode.count)
        assertEquals(text.length - query.length, unicode.next(0, 0, false))
        val pairs = EditorMatches.find("𐐨".repeat(90_000) + "🌅", "𐐨".repeat(1_000) + "🌅")
        assertEquals(1, pairs.count)
        assertEquals(178_000, pairs.next(0, 0, false))
    }
}
