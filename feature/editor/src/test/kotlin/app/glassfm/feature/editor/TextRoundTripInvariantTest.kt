package app.glassfm.feature.editor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.charset.Charset
import kotlin.random.Random

class TextRoundTripInvariantTest {
    private val cp1251 = Charset.forName("windows-1251")
    private val bom = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte())

    @Test
    fun allAcceptedNewlineCombinationsRoundTripWithoutAnEdit() {
        val rng = Random(271420)
        val symbols = listOf("Да", "б", " ", "ё", "№", "!", "\n", "\r", "\r\n", "\t", "\r\r\n", "")
        for (i in 0 until 500) {
            val text = "Заголовок" + buildString { repeat(rng.nextInt(0, 80)) { append(symbols.random(rng)) } }
            for (bytes in listOf(text.toByteArray(), bom + text.toByteArray(), text.toByteArray(cp1251))) {
                val (body, format) = TextCodec.decode(bytes)
                assertArrayEquals("пример $i", bytes, TextCodec.encode(body, format))
                assertArrayEquals(bytes + '!'.code.toByte(), TextCodec.encode(body + "!", format))
            }
        }
        val (body, format) = TextCodec.decode("a\rb\r".toByteArray())
        assertEquals("a\nb\n", body)
        assertEquals("\r", format.lineEnding)
        assertEquals("a\rb\rc\r", String(TextCodec.encode(body + "c\n", format)))
        val (mixed, policy) = TextCodec.decode("a\nb\r\nc\r".toByteArray())
        assertEquals(TextFormat.MIXED, policy.lineEnding)
        assertEquals("a\nБ\r\nc\r", String(TextCodec.encode(mixed.replace("b", "Б"), policy)))
    }

    @Test
    fun legacyTextWithNewUnicodeSymbolsRequiresASeparateSaveDecision() {
        val (text, format) = TextCodec.decode("Текст\r\n".toByteArray(cp1251))
        val value = text + "🌅 日本語"
        assertThrows(EncodingConflict::class.java) { TextCodec.encode(value, format) }
        val utf8 = format.copy(charset = "UTF-8")
        val bytes = TextCodec.encode(value, utf8)
        assertArrayEquals("Текст\r\n🌅 日本語".toByteArray(), bytes)
        assertEquals(value to utf8, TextCodec.decode(bytes))
        assertEquals("windows-1251", format.charset)
    }

    @Test
    fun malformedInputIsNeverSavedAsReplacementCharacters() {
        for (bytes in listOf(byteArrayOf(0x98.toByte()), bom + 0xff.toByte(), bom + 0xc3.toByte())) {
            val e = assertThrows(IOException::class.java) { TextCodec.decode(bytes) }
            assertTrue(e.message!!.contains("кодир"))
        }
        for (charset in listOf("UTF-8", "windows-1251")) {
            for (incomplete in listOf("\uD800", "A\uDC00", "\uD800x")) {
                assertThrows(IOException::class.java) {
                    TextCodec.encode(incomplete, TextFormat(charset, false, "\n"))
                }
            }
        }
        assertArrayEquals(bom, TextCodec.encode("", TextCodec.decode(bom).second))
        assertArrayEquals(byteArrayOf(), TextCodec.encode("", TextCodec.decode(byteArrayOf()).second))
    }
}
