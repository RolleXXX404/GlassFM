package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    @Test
    fun `size filters partition every boundary and never treat an unknown size as zero`() {
        val mb = 1024L * 1024
        val ranges = SizeFilter.entries.filterNot { it == SizeFilter.ANY }
        for (limit in listOf(mb, 100 * mb, 1024 * mb)) {
            for (size in limit - 1..limit + 1) {
                val matches = ranges.filter { SearchQuery("", size = it).acceptsMetadata("f", false, size, 1, null) }
                assertEquals(size.toString(), 1, matches.size)
            }
        }
        for (range in ranges) {
            val query = SearchQuery("", size = range)
            assertFalse(query.acceptsMetadata("f", false, 0, 1, null, sizeKnown = false))
            assertFalse(query.acceptsMetadata("f", false, -1, 1, null))
        }
        assertTrue(SearchQuery("", size = SizeFilter.LARGE).acceptsMetadata("f", false, 1024 * mb, 1, null))
    }

    @Test
    fun `pasted line breaks and nonbreaking spaces separate query words`() {
        for (gap in listOf(" ", "\t", "\r\n", "\u00a0", "\u202f")) {
            assertTrue(NameMatcher.matches("Май — отчёт.pdf", NameMatcher.tokens("отчёт${gap}МАЙ")))
        }
    }

    @Test
    fun `all words must be present in any order`() {
        val t = NameMatcher.tokens("отчёт МАЙ")
        assertTrue(NameMatcher.matches("Май — отчёт.pdf", t))
        assertFalse(NameMatcher.matches("отчёт июнь.pdf", t))
    }

    @Test
    fun `masks match the whole name`() {
        assertTrue(NameMatcher.matches("Scan.PDF", NameMatcher.tokens("*.pdf")))
        assertFalse(NameMatcher.matches("scan.pdf.bak", NameMatcher.tokens("*.pdf")))
        assertTrue(NameMatcher.glob("img_0001.jpg", "img_????.jpg"))
        assertTrue(NameMatcher.glob("abc", "*"))
        assertFalse(NameMatcher.glob("abc", "a?"))
        assertTrue(NameMatcher.glob("*фото.jpg", "*.jpg"))
        assertTrue(NameMatcher.glob("фото🌅.jpg", "фото?.jpg"))
        assertFalse(NameMatcher.glob("фото🌅.jpg", "фото??.jpg"))
        assertTrue(NameMatcher.glob("🌟*отчёт", "**?*отчёт"))
    }

    @Test
    fun `filters alone make a query runnable`() {
        assertFalse(SearchQuery("  ").isRunnable)
        assertTrue(SearchQuery("", category = FileCategory.VIDEO).isRunnable)
        assertEquals(1_000L - 86_400_000L * 7, SearchQuery("", modified = DateFilter.WEEK).modifiedAfterMs(1_000L))
    }

    @Test
    fun `russian plurals`() {
        assertEquals("1 объект", objectsLabel(1))
        assertEquals("3 объекта", objectsLabel(3))
        assertEquals("11 объектов", objectsLabel(11))
        assertEquals("22 объекта", objectsLabel(22))
        assertEquals("1:05:09", formatDuration(3_909_000))
    }
}
