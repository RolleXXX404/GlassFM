package app.glassfm.feature.editor

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

class EditorFindInvariantTest {
    @Test
    fun navigationAndRankMatchLinearSearchAcrossEmptyGroupsAndWordBoundaries() {
        val rng = Random(281401)
        val sizes = listOf(0, 1, 63, 64, 65, 511, 512, 513, 4000, 13000)
        for (size in sizes) for (density in listOf(1, 10, 500, 30000)) {
            val text = CharArray(size) { if (rng.nextInt(density) == 0) 'x' else ' ' }.concatToString()
            val expected = text.indices.filter { text[it] == 'x' }
            val hits = EditorMatches.find(text, "X")
            assertEquals(expected.size, hits.count)
            for ((i, at) in expected.withIndex()) assertEquals(i + 1, hits.number(at))
            for (at in listOf(-1, 0, 63, 64, 512, size / 3, size - 1, size, size + 1)) {
                assertEquals(expected.indexOf(at) + 1, hits.number(at))
                assertEquals(expected.firstOrNull { it >= at } ?: expected.firstOrNull(), hits.next(at, at, false))
                assertEquals(expected.lastOrNull { it < at } ?: expected.lastOrNull(), hits.next(at, at, true))
                val actual = mutableListOf<Int>()
                hits.forEachIn(at, at + 140) { actual += it }
                assertEquals(expected.filter { it in at until at + 140 }, actual)
            }
        }
    }

    @Test
    fun queryOptionsHandleCaseIdentifiersCombiningLettersAndSurrogatePairs() {
        val words = "код Код код_1 коды (код) код2 2код код\u0301 aкод Код"
        fun results(q: String, sensitive: Boolean, whole: Boolean): List<String> {
            val hits = EditorMatches.find(words, q, MatchOptions(sensitive, whole))
            return buildList { hits.forEachIn(0, words.length) { add(words.substring(it, it + q.length)) } }
        }
        assertEquals(listOf("код", "Код", "код", "Код"), results("код", false, true))
        assertEquals(listOf("Код", "Код"), results("Код", true, true))
        assertEquals(10, results("код", false, false).size)
        assertEquals(0, results("КОД", true, false).size)
        assertEquals(1, EditorMatches.find("𐐀test test 𐐀", "test", MatchOptions(wholeWords = true)).count)
        assertEquals(2, EditorMatches.find("𐐨 𐐀", "𐐀", MatchOptions()).count)
        assertEquals(1, EditorMatches.find("𐐨 𐐀", "𐐀", MatchOptions(matchCase = true)).count)
    }

    @Test
    fun denseMatchesHaveBoundedStorageAndMergeAdjacentHighlights() {
        val size = 16 * 1024 * 1024
        val index = EditorMatches.find("x".repeat(size), "x")
        assertEquals(size, index.count)
        assertEquals(size, index.number(size - 1))
        assertTrue(index.indexBytes <= 2304 * 1024)
        val spans = mutableListOf<Pair<Int, Int>>()
        index.highlights(size - 4096, size) { a, b -> spans += a to b }
        assertEquals(listOf((size - 4096) to size), spans)
        val partial = EditorMatches.find("abcabc----abc", "abc")
        spans.clear()
        partial.highlights(1, 12) { a, b -> spans += a to b }
        assertEquals(listOf(1 to 6, 10 to 12), spans)
    }

    @Test
    fun replaceAllIsLiteralNonRecursiveAndBoundedBeforeAllocation() {
        val source = "<a>Price $1</a>\r\n<a>price $1</a>"
        val found = EditorMatches.find(source, "price")
        assertEquals("<a>PricePrice $1</a>\r\n<a>PricePrice $1</a>", found.replaceAll(source, "PricePrice"))
        assertEquals("<a> $1</a>\r\n<a> $1</a>", found.replaceAll(source, ""))
        assertEquals("$1\\1$1\\1a", EditorMatches.find("aaaaa", "aa").replaceAll("aaaaa", "$1\\1"))
        val many = "a".repeat(1_400_000)
        val hits = EditorMatches.find(many, "a")
        assertTrue(runCatching { hits.replaceAll(many, "x".repeat(8000)) }.exceptionOrNull() is IOException)
        var calls = 0
        assertTrue(runCatching {
            hits.replaceAll(many, "b") { if (++calls == 3) throw CancellationException() }
        }.exceptionOrNull() is CancellationException)
        assertEquals(3, calls)
        assertFalse(many.contains('b'))
    }
}
