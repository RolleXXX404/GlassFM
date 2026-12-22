package app.glassfm.feature.editor

import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.isLeftover
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class EditorStorageInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()

    private fun files(v: Vfs = local) = EditorFiles(VfsResolver { v })

    @Test
    fun `a different local file with identical length and time requires confirmation`() {
        val file = tmp.newFile().apply { writeText("old") }
        val stamp = files().load(file.path, 10).stamp
        val other = tmp.newFile().apply { writeText("new"); check(setLastModified(file.lastModified())) }
        Files.move(other.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        assertNull(files().save(file.path, "mine".toByteArray(), stamp, overwrite = false))
        assertEquals("new", file.readText())
    }

    @Test
    fun `edits during a save survive even if the previous conflict was confirmed`() {
        for (confirm in listOf(false, true)) {
            val file = tmp.newFile().apply { writeText("old") }
            val changing = object : Vfs by local {
                override fun openWrite(path: String, size: Long) = object : FilterOutputStream(local.openWrite(path, size)) {
                    override fun close() {
                        super.close()
                        file.writeText("параллельная правка")
                    }
                }
            }
            val editor = files(changing)
            val stamp = editor.load(file.path, 128).stamp
            assertNull(editor.save(file.path, "моё".toByteArray(), stamp, overwrite = confirm))
            assertEquals("параллельная правка", file.readText())
            assertTrue(tmp.root.list()!!.none(::isLeftover))
        }
    }

    @Test
    fun `a short temporary write cannot replace the original`() {
        val file = tmp.newFile().apply { writeText("до записи") }
        val faulty = object : Vfs by local {
            override fun openWrite(path: String, size: Long) = object : FilterOutputStream(local.openWrite(path, size)) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len - 1)
            }
        }
        val editor = files(faulty)
        val stamp = editor.load(file.path, 256).stamp
        val result = runCatching { editor.save(file.path, "замена".toByteArray(), stamp, overwrite = false) }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals("до записи", file.readText())
        assertTrue(tmp.root.list()!!.none(::isLeftover))
    }

    @Test
    fun `an external deletion requires confirmation before recreating`() {
        val file = tmp.newFile().apply { writeText("до удаления") }
        val stamp = files().load(file.path, 256).stamp
        check(file.delete())
        val content = "новый файл".toByteArray()
        assertNull(files().save(file.path, content, stamp, overwrite = false))
        assertTrue(!file.exists())
        files().save(file.path, content, stamp, overwrite = true)
        assertArrayEquals(content, file.readBytes())
    }

    @Test
    fun `truncation and growth cannot turn into editable partial content`() {
        val file = tmp.newFile().apply { writeText("original") }
        for (content in listOf("short", "original+", "x".repeat(9000))) {
            val changed = object : Vfs by local {
                override fun openRead(path: String) = ByteArrayInputStream(content.toByteArray())
            }
            assertTrue(runCatching { files(changed).load(file.path, 8192) }.exceptionOrNull() is IOException)
        }
    }

    @Test
    fun `unknown length is bounded by the requested limit for any read chunk`() {
        val file = tmp.newFile()
        for (size in listOf(8191, 8192, 8193)) for (chunk in listOf(1, 511, 65536)) {
            val data = ByteArray(size) { it.toByte() }
            val streaming = object : Vfs by local {
                override fun stat(path: String) = local.stat(path)?.copy(sizeKnown = false)
                override fun openRead(path: String) = object : ByteArrayInputStream(data) {
                    override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, chunk))
                }
            }
            val result = runCatching { files(streaming).load(file.path, 8192) }
            if (size > 8192) assertTrue(result.exceptionOrNull() is IOException)
            else assertArrayEquals(data, result.getOrThrow().bytes)
        }
    }
}
