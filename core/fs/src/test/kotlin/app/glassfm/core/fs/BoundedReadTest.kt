package app.glassfm.core.fs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class BoundedReadTest {
    @Test
    fun `read cap holds at buffer boundaries with short reads and false available`() {
        val data = ByteArray(32769) { it.toByte() }
        for (limit in listOf(0, 1, 8191, 8192, 8193, 16384, data.size, Int.MAX_VALUE)) {
            for (chunk in listOf(1, 511, 65536)) {
                val stream = object : ByteArrayInputStream(data) {
                    override fun available() = Int.MAX_VALUE
                    override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(chunk, len))
                }
                assertArrayEquals(data.copyOf(minOf(data.size, limit)), stream.readAtMost(limit))
                assertEquals(if (limit < data.size) data[limit].toInt() and 255 else -1, stream.read())
            }
        }
    }

    @Test
    fun `a stalled stream fails instead of spinning`() {
        val stream = object : InputStream() {
            override fun read() = error("одиночное чтение")
            override fun read(b: ByteArray, off: Int, len: Int) = 0
        }
        assertTrue(runCatching { stream.readAtMost(1) }.exceptionOrNull() is IOException)
    }
}
