package app.glassfm.core.archive

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream

class ArchiveStreamInvariantTest {
    private val streams = listOf(ArchiveFormat.GZ, ArchiveFormat.BZ2, ArchiveFormat.XZ,
        ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ)

    private class Source(bytes: ByteArray, val failOnClose: Boolean = false) : ByteArrayInputStream(bytes) {
        var closes = 0
        override fun close() {
            closes++
            super.close()
            if (failOnClose) throw IOException("Ошибка закрытия")
        }
    }

    @Test
    fun aBadHeaderDoesNotLeakItsSourceOrLoseTheOriginalException() {
        for (format in streams) for (fail in listOf(false, true)) {
            val source = Source("повреждён".toByteArray(), fail)
            val error = assertThrows(IOException::class.java) {
                ArchiveReader.decompress(source, format).use { it.readBytes() }
            }
            assertEquals(format.name, 1, source.closes)
            if (fail) assertEquals("Ошибка закрытия", error.suppressed.single().message)
        }
    }

    @Test
    fun allMembersAreDecodedAndTheSourceRemainsOpenUntilTheReaderCloses() {
        val first = ByteArray(70_000) { (it % 231).toByte() }
        val last = "конец второй части".toByteArray()
        for (format in streams) {
            fun member(bytes: ByteArray): ByteArray {
                val out = ByteArrayOutputStream()
                val encoder = when (format) {
                    ArchiveFormat.GZ, ArchiveFormat.TAR_GZ -> GZIPOutputStream(out)
                    ArchiveFormat.XZ, ArchiveFormat.TAR_XZ -> XZOutputStream(out, LZMA2Options(0))
                    else -> BZip2CompressorOutputStream(out, 1)
                }
                encoder.use { it.write(bytes) }
                return out.toByteArray()
            }
            val source = Source(member(first) + member(last))
            ArchiveReader.decompress(source, format).use {
                assertEquals(0, source.closes)
                assertArrayEquals(format.name, first + last, it.readBytes())
            }
            assertEquals(1, source.closes)
        }
    }

    @Test
    fun compressionKeepsTheHighestRequestedPresetWithinTheHeapBudget() {
        for (mib in listOf(16, 32, 64, 128, 192, 256, 512, 2048)) {
            val heap = mib.toLong() shl 20
            for ((level, maximum) in listOf(CompressionLevel.STORE to 0, CompressionLevel.NORMAL to 3, CompressionLevel.MAX to 5)) {
                val chosen = ArchiveWriter.xzOptions(level, heap).encoderMemoryUsage
                val expected = (0..maximum).map { LZMA2Options(it).encoderMemoryUsage }.last { it * 4096L <= heap }
                assertEquals(expected, chosen)
                assertTrue(chosen * 4096L <= heap)
            }
        }
        assertThrows(IOException::class.java) { ArchiveWriter.xzOptions(CompressionLevel.MAX, 1024) }
    }
}
