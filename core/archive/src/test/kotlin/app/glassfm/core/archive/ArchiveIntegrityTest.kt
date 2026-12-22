package app.glassfm.core.archive

import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.isLeftover
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveIntegrityTest {
    @get:Rule val tmp = TemporaryFolder()
    private val v = LocalVfs()

    /** Контракт нативного чтения. Размеры в заголовках и число отданных байтов задаются отдельно. */
    private class TestArchive(val sizes: List<Long>, val data: ByteArray, val chunk: Int) : RarBackend {
        var streams = 0

        override fun open(file: File, password: String?) = object : RarReader {
            private var next = 0
            override fun next(): RarHeader? {
                if (next == sizes.size) return null
                val i = next++
                return RarHeader("файл$i", false, false, false, sizes[i], 0L)
            }
            override fun skip() = Unit
            override fun close() = Unit
            override fun stream(sink: (ByteArray, Int) -> Unit) {
                streams++
                var offset = 0
                while (offset < data.size) {
                    val n = minOf(chunk, data.size - offset)
                    sink(data.copyOfRange(offset, offset + n), n)
                    offset += n
                }
            }
        }
    }

    private fun engine(backend: RarBackend? = null, cache: File = tmp.newFolder()) =
        ArchiveOperations(VfsResolver { v }, cache, backend)

    @Test
    fun `overflowing the declared total stops before the first stream`() = runTest {
        val file = tmp.newFile("test.rar")
        for (sizes in listOf(listOf(Long.MAX_VALUE, 1L), listOf(1L, Long.MAX_VALUE))) {
            val archive = TestArchive(sizes, byteArrayOf(1), 1)
            val out = tmp.newFolder()
            val failure = runCatching { engine(archive).extract(file.path, out.path, null, "", SilentControl()) }
            assertTrue(failure.exceptionOrNull() is IOException)
            assertEquals(0, archive.streams)
            assertTrue(out.list()!!.isEmpty())
        }
    }

    @Test
    fun `a short or overlong entry cannot replace a file or become a cached preview`() = runTest {
        val file = tmp.newFile("length.rar")
        for (size in listOf(0L, 2L, 4L)) for (chunk in 1..3) {
            val cache = tmp.newFolder()
            val ops = engine(TestArchive(listOf(size), byteArrayOf(1, 2, 3), chunk), cache)
            val dest = tmp.newFolder()
            val target = File(dest, "файл0").apply { writeText("оригинал") }
            val result = runCatching { ops.extract(file.path, dest.path, null, "", SilentControl(Answer(Choice.REPLACE))) }
            assertTrue("размер $size, блок $chunk", result.exceptionOrNull() is IOException)
            assertEquals("оригинал", target.readText())
            assertFalse(dest.list()!!.any(::isLeftover))
            val preview = runCatching { ops.extractForOpen(file.path, "файл0") }
            assertTrue(preview.exceptionOrNull() is IOException)
            assertTrue(cache.walkTopDown().none { it.isFile })
        }
    }

    @Test
    fun `a damaged stored ZIP entry is not published even when its length is unchanged`() = runTest {
        val file = tmp.newFile("bad.zip")
        val payload = "single-payload-to-check".toByteArray()
        ZipOutputStream(file.outputStream()).use { zip ->
            val entry = ZipEntry("данные").apply {
                method = ZipEntry.STORED
                size = payload.size.toLong()
                crc = CRC32().apply { update(payload) }.value
            }
            zip.putNextEntry(entry)
            zip.write(payload)
            zip.closeEntry()
        }
        val raw = file.readBytes()
        val at = raw.toString(Charsets.ISO_8859_1).indexOf(payload.toString(Charsets.ISO_8859_1))
        check(at > 0)
        raw[at] = (raw[at].toInt() xor 1).toByte()
        file.writeBytes(raw)
        val out = tmp.newFolder()
        val result = runCatching { engine().extract(file.path, out.path, null, "", SilentControl()) }
        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(out.list()!!.isEmpty())
    }

    @Test
    fun `standalone gzip may have unknown length and empty entries stay valid`() = runTest {
        for (size in listOf(0, 1, 65537)) {
            val data = ByteArray(size) { it.toByte() }
            val file = File(tmp.newFolder(), "поток.gz")
            GZIPOutputStream(file.outputStream()).use { it.write(data) }
            val out = tmp.newFolder()
            val ops = engine()
            ops.extract(file.path, out.path, null, "", SilentControl())
            assertArrayEquals(data, File(out, "поток").readBytes())
            assertArrayEquals(data, ops.extractForOpen(file.path, "поток").readBytes())
        }
    }
}
