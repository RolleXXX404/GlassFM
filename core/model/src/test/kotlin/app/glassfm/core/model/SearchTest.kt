package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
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
