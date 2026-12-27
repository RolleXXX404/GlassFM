package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class NameBoundaryInvariantTest {
    @Test
    fun shortNamesKeepTheirSpellingAndSuffixes() {
        assertEquals("текст (копия).TXT", Names.duplicate("текст.TXT", false) { false })
        assertEquals("Снимок 🌇 (12).TaR.Gz", Names.numbered("Снимок 🌇.TaR.Gz", 12, false))
        assertEquals(".hidden (3)", Names.numbered(".hidden", 3, false))
        assertEquals("год.2026 (1)", Names.numbered("год.2026", 1, true))
        assertEquals("е\u0308 (копия).txt", Names.duplicate("е\u0308.txt", false) { false })
    }

    @Test
    fun generatedNamesRemainDistinctAndWithinTheByteLimit() {
        val rng = Random(272520)
        val symbols = listOf("а", "я", "漢", "a", "🌇", "и\u0306", "👩‍💻", "е\u0308")
        for (ext in listOf("", ".TXT", ".tar.gz", ".TaR.Bz2", ".tar.xz", ".tar.zst")) {
            repeat(60) {
                val stem = buildString { repeat(300) { append(symbols.random(rng)) } }
                val source = stem + ext
                val first = Names.numbered(source, 1, false)
                val second = Names.unique(source, false) { it == source || it == first }
                val copy = Names.duplicate(source, false) { false }
                val another = Names.duplicate(source, false) { it == copy }
                val variants = listOf(first to " (1)", second to " (2)", copy to " (копия)", another to " (копия 2)")
                assertEquals(4, variants.map { it.first }.toSet().size)
                for ((name, suffix) in variants) {
                    assertTrue(name.endsWith(suffix + ext))
                    assertTrue(name.toByteArray().size <= 254)
                    assertEquals(name, String(name.toByteArray(), Charsets.UTF_8))
                    assertNull(Names.validate(name))
                    val kept = name.removeSuffix(suffix + ext)
                    assertTrue(kept.isNotEmpty() && stem.startsWith(kept))
                    assertTrue(stem[kept.length] !in listOf('\u0306', '\u0308', '\u200d'))
                }
            }
        }
        val hugeExtension = "a." + "я".repeat(126)
        val copy = Names.duplicate(hugeExtension, false) { false }
        assertTrue(copy.toByteArray().size <= 254 && copy.endsWith(" (копия)"))
        assertNull(Names.validate(copy))
    }

    @Test
    fun noBoundaryInsideACombinedSign() {
        for (sign in listOf("и\u0306", "е\u0308", "a\u0302\u0301", "🌇", "❤️", "👩‍💻", "👍🏽")) {
            val text = "до " + sign + " после"
            for (i in 1 until sign.length) {
                assertEquals(sign, 3, textBoundary(text, 1, 3 + i))
            }
            assertEquals(3 + sign.length, textBoundary(text, 1, 3 + sign.length))
        }
        assertEquals(1, textBoundary("a\r\nb", 0, 2))
    }
}
