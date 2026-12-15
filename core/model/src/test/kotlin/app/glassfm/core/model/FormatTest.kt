package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FormatTest {
    @Test
    fun `bytes are scaled to the largest fitting unit`() {
        Locale.setDefault(Locale.ROOT)
        assertEquals("0 Б", formatBytes(0))
        assertEquals("1023 Б", formatBytes(1023))
        assertEquals("1.0 КБ", formatBytes(1024))
        assertEquals("1.5 МБ", formatBytes(1024L * 1024 * 3 / 2))
        assertEquals("2048.0 ТБ", formatBytes(1024L * 1024 * 1024 * 1024 * 2048))
    }
}
