package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class FormatTest {
    @Test
    fun `a locale change on the same thread invalidates a cached date formatter`() {
        val original = Locale.getDefault()
        try {
            val date = 1_705_320_000_000L
            for ((locale, month) in listOf(Locale.US to " January ", Locale.GERMANY to " Januar ", Locale.US to " January ")) {
                Locale.setDefault(locale)
                assertTrue(locale.toString(), month in formatFullDate(date))
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `rounded and exact sizes follow the same locale and byte inflection`() {
        assertEquals("1.5 КБ (1,536 байт)", formatExactBytes(1536, Locale.US))
        assertEquals("1,5 КБ (1.536 байт)", formatExactBytes(1536, Locale.GERMANY))
        assertEquals("2 Б (2 байта)", formatExactBytes(2, Locale.ROOT))
        assertEquals("12 Б (12 байт)", formatExactBytes(12, Locale.ROOT))
        assertEquals("—", formatFullDate(0, Locale.US))
    }

    @Test
    fun `bytes are scaled to the largest fitting unit`() {
        assertEquals("0 Б", formatBytes(0, Locale.ROOT))
        assertEquals("1023 Б", formatBytes(1023, Locale.ROOT))
        assertEquals("1.0 КБ", formatBytes(1024, Locale.ROOT))
        assertEquals("1.5 МБ", formatBytes(1024L * 1024 * 3 / 2, Locale.ROOT))
        assertEquals("2048.0 ТБ", formatBytes(1024L * 1024 * 1024 * 1024 * 2048, Locale.ROOT))
    }
}
