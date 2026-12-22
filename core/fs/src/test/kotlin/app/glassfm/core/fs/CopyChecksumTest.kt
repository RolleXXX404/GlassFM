package app.glassfm.core.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.CRC32C
import kotlin.random.Random

class CopyChecksumTest {
    @Test
    fun `standard vector and reset match the platform checksum`() {
        assertTrue(copyChecksum() is CRC32C)
        for (crc in listOf(copyChecksum(), PortableCrc32c())) {
            repeat(2) {
                assertEquals(0L, crc.value)
                for (b in "123456789".toByteArray()) crc.update(b.toInt())
                assertEquals(0xe3069283L, crc.value)
                crc.reset()
            }
        }
    }

    @Test
    fun `chunk size offset and single byte updates do not change the checksum`() {
        val bytes = Random(7301).nextBytes(2 * 256 * 1024 + 19)
        val expected = CRC32C().apply { update(bytes, 3, bytes.size - 6) }.value
        val crc = PortableCrc32c()
        for (chunk in listOf(1, 7, 8192, 65535, 262144, bytes.size)) {
            crc.reset()
            var pos = 3
            val end = bytes.size - 3
            while (pos < end) {
                val n = minOf(chunk, end - pos)
                if (n == 1) crc.update(bytes[pos].toInt()) else crc.update(bytes, pos, n)
                pos += n
                crc.update(bytes, pos, 0)
            }
            assertEquals("блок $chunk", expected, crc.value)
        }
    }

    @Test
    fun `invalid ranges leave the checksum unchanged`() {
        val crc = PortableCrc32c().apply { update(255) }
        val value = crc.value
        for ((off, len) in listOf(-1 to 1, 0 to -1, 3 to 2, 1 to Int.MAX_VALUE)) {
            assertTrue(runCatching { crc.update(ByteArray(4), off, len) }.exceptionOrNull() is IndexOutOfBoundsException)
            assertEquals(value, crc.value)
        }
    }
}
