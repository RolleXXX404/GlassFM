package app.glassfm.core.fs

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Имитируем другой том, чтобы перенос шёл через запись копии и удаление источника. */
class TransferInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()
    private val data = ByteArray(2 * 256 * 1024 + 17) { (it % 251).toByte() }
    private val replace = Answer(Choice.REPLACE)

    private fun engine(io: Vfs, verify: Boolean): FileOperations {
        val crossVolume = object : Vfs by io {
            override fun canRename(from: String, to: String) = false
        }
        val resolver = VfsResolver { crossVolume }
        return FileOperations(resolver, TrashStore(resolver, { emptyList() })) { verify }
    }

    private fun source() = File(tmp.newFolder(), "данные").apply { writeBytes(data) }

    @Test
    fun `early EOF never publishes a prefix even if its CRC matches the copy`() = runTest {
        for (verify in listOf(false, true)) for (limit in listOf(0, 1, 262144, data.size - 1)) {
            val src = source()
            val dst = File(tmp.newFolder(), src.name).apply { writeText("прежний") }
            val truncated = object : Vfs by local {
                override fun openRead(path: String) = if (path == src.path) {
                    ByteArrayInputStream(data, 0, limit)
                } else local.openRead(path)
            }
            val result = engine(truncated, verify).move(listOf(src.path), dst.parent, SilentControl(replace))
            assertTrue("предел $limit, проверка $verify", result.errors.isNotEmpty())
            assertTrue(result.transfers.isEmpty())
            assertEquals("прежний", dst.readText())
            assertArrayEquals(data, src.readBytes())
            assertEquals(listOf(src.name), dst.parentFile.list()!!.toList())
        }
    }

    @Test
    fun `a stream that exceeds the announced length stops before publishing`() = runTest {
        for (verify in listOf(false, true)) {
            val src = source()
            val dir = tmp.newFolder()
            val growing = object : Vfs by local {
                override fun openRead(path: String) = if (path == src.path) {
                    ByteArrayInputStream(data + 42.toByte())
                } else local.openRead(path)
            }
            val result = engine(growing, verify).move(listOf(src.path), dir.path, SilentControl())
            assertTrue(result.errors.isNotEmpty())
            assertTrue(dir.list()!!.isEmpty())
            assertArrayEquals(data, src.readBytes())
        }
    }

    @Test
    fun `a short write on close is not a successful move even without readback`() = runTest {
        val src = source()
        val dir = tmp.newFolder()
        val short = object : Vfs by local {
            override fun openWrite(path: String, size: Long) = object : FilterOutputStream(local.openWrite(path, size)) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len - 1)
            }
        }
        val result = engine(short, false).move(listOf(src.path), dir.path, SilentControl())
        assertTrue(result.errors.isNotEmpty())
        assertArrayEquals(data, src.readBytes())
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun `same size and time do not authorize deleting a different local object`() = runTest {
        for (verify in listOf(false, true)) {
            val src = source()
            val dir = tmp.newFolder()
            val replacement = File(src.parentFile, "другая версия").apply {
                writeBytes(ByteArray(data.size) { 12 })
                check(setLastModified(src.lastModified()))
            }
            val changing = object : Vfs by local {
                override fun rename(from: String, to: String) {
                    local.rename(from, to)
                    Files.move(replacement.toPath(), src.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
            val result = engine(changing, verify).move(listOf(src.path), dir.path, SilentControl())
            assertTrue(result.errors.isNotEmpty())
            assertArrayEquals(ByteArray(data.size) { 12 }, src.readBytes())
            assertArrayEquals(data, File(dir, src.name).readBytes())
        }
    }

    @Test
    fun `a changed destination invalidates the old replacement answer`() = runTest {
        val src = source()
        val dst = File(tmp.newFolder(), src.name).apply { writeText("первый") }
        val ctl = object : OpControl by SilentControl() {
            override suspend fun ask(prompt: Prompt): Answer {
                dst.writeText("изменён другим приложением")
                return replace
            }
        }
        val result = engine(local, false).move(listOf(src.path), dst.parent, ctl)
        assertTrue(result.errors.isNotEmpty())
        assertEquals("изменён другим приложением", dst.readText())
        assertArrayEquals(data, src.readBytes())
        assertEquals(listOf(src.name), dst.parentFile.list()!!.toList())
    }

    @Test
    fun `chunk boundaries and verification do not change copied data`() = runTest {
        for (verify in listOf(false, true)) for (size in listOf(0, 1, 262143, 262144, 262145, data.size)) {
            val src = source().apply { writeBytes(data.copyOf(size)) }
            val dir = tmp.newFolder()
            val result = engine(local, verify).move(listOf(src.path), dir.path, SilentControl())
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertFalse(src.exists())
            assertArrayEquals(data.copyOf(size), File(dir, src.name).readBytes())
            assertEquals(listOf(src.name), dir.list()!!.toList())
        }
    }
}
