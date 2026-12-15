package app.glassfm.feature.editor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class TextCodecTest {
    @Test
    fun `utf8 with crlf round trips byte for byte`() {
        val bytes = "Привет\r\nмир\r\n".toByteArray()
        val (text, format) = TextCodec.decode(bytes)
        assertEquals("Привет\nмир\n", text)
        assertEquals(TextFormat("UTF-8", bom = false, lineEnding = "\r\n"), format)
        assertArrayEquals(bytes, TextCodec.encode(text, format))
    }

    @Test
    fun `windows-1251 is recognised and kept`() {
        val bytes = "Счёт №5\nоплачен".toByteArray(Charset.forName("windows-1251"))
        val (text, format) = TextCodec.decode(bytes)
        assertEquals("Счёт №5\nоплачен", text)
        assertEquals("windows-1251", format.charset)
        assertArrayEquals(bytes, TextCodec.encode(text, format))
    }

    @Test
    fun `bom is preserved`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "a".toByteArray()
        val (text, format) = TextCodec.decode(bytes)
        assertEquals("a", text)
        assertTrue(format.bom)
        assertArrayEquals(bytes, TextCodec.encode(text, format))
    }

    @Test
    fun `binary data is not text`() {
        assertFalse(TextCodec.looksLikeText(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x00)))
        assertTrue(TextCodec.looksLikeText("plain".toByteArray()))
    }
}
