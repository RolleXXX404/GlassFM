package app.glassfm.feature.editor

import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OperationJournal
import app.glassfm.core.fs.OperationQueue
import app.glassfm.core.fs.RecoveryAction
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.isLeftover
import kotlinx.coroutines.runBlocking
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
    fun `saved edits and the long named original survive a failed backup cleanup`() = runBlocking {
        val log = tmp.newFolder()
        val file = File(tmp.newFolder(), "я".repeat(125) + ".txt").apply { writeText("исходный") }
        val interrupted = object : Vfs by local {
            override fun delete(path: String) {
                if (File(path).name.startsWith(".glassfm-old-")) throw IOException("Занято")
                local.delete(path)
            }
        }
        val resolver = object : VfsResolver {
            override val journal = OperationJournal(log, this)
            override fun vfsFor(path: String) = interrupted
        }
        val editor = EditorFiles(resolver)
        val before = editor.load(file.path, 256).stamp
        assertTrue(editor.save(file.path, "правка".toByteArray(), before) != null)
        assertEquals("правка", file.readText())
        val restarted = VfsResolver { local }
        val journal = OperationJournal(log, restarted)
        journal.load()
        val queue = OperationQueue(this, finishedVisibleMs = 0, journal = journal)
        val notice = queue.interrupted.value.single()
        assertEquals(RecoveryAction.RESTORE_BACKUP, notice.action)
        val ops = FileOperations(restarted, TrashStore(restarted, { emptyList() }))
        val result = queue.recover(notice.id, ops)!!.result.await()!!
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        val sibling = File(result.transfers.single().to)
        assertTrue(sibling.name.endsWith(" (1).txt"))
        assertEquals("исходный", sibling.readText())
        assertEquals("правка", file.readText())
        assertTrue(file.parentFile.list()!!.none(::isLeftover))
        assertTrue(log.list()!!.isEmpty())
    }

    @Test
    fun `a different local file with identical length and time requires confirmation`() {
        val file = tmp.newFile().apply { writeText("old") }
        val stamp = files().load(file.path, 10).stamp
        val other = tmp.newFile().apply { writeText("new"); check(setLastModified(file.lastModified())) }
        Files.move(other.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        assertNull(files().save(file.path, "mine".toByteArray(), stamp))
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
            assertNull(editor.save(file.path, "моё".toByteArray(), if (confirm) editor.version(file.path) else stamp))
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
        val result = runCatching { editor.save(file.path, "замена".toByteArray(), stamp) }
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
        assertNull(files().save(file.path, content, stamp))
        assertTrue(!file.exists())
        files().save(file.path, content, files().version(file.path))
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

    @Test
    fun sameLengthInPlaceEditWithRestoredTimeRequiresANewDecision() {
        for (weak in listOf(false, true)) {
            val file = tmp.newFile().apply { writeText("one") }
            val vfs = if (!weak) local else object : Vfs by local {
                override fun fileKey(path: String): Any? = null
                override fun stat(path: String) = local.stat(path)?.copy(sizeKnown = false, modifiedMs = 0)
            }
            val editor = files(vfs)
            val loaded = editor.load(file.path, 1024)
            val time = file.lastModified()
            val mine = "mine".toByteArray()
            file.writeText("two")
            check(file.setLastModified(time))
            assertNull(editor.save(file.path, mine, loaded.stamp))
            assertEquals("two", file.readText())
            val forPrompt = editor.version(file.path)
            file.writeText("six")
            check(file.setLastModified(time))
            assertNull(editor.save(file.path, mine, forPrompt))
            assertEquals("six", file.readText())
            assertTrue(editor.save(file.path, mine, editor.version(file.path)) != null)
            assertArrayEquals(mine, file.readBytes())
            assertTrue(tmp.root.list()!!.none(::isLeftover))
        }
    }

    @Test
    fun confirmationToRecreateAMissingFileCannotReplaceANewFile() {
        val file = tmp.newFile().apply { writeText("старый") }
        val editor = files()
        val previous = editor.load(file.path, 100).stamp
        check(file.delete())
        assertNull(editor.save(file.path, byteArrayOf(1), previous))
        val absent = editor.version(file.path)
        assertNull(absent)
        file.writeText("другой")
        assertNull(editor.save(file.path, byteArrayOf(1), absent))
        assertEquals("другой", file.readText())
    }

    @Test
    fun aLinkWithNoAccessibleTargetPathDoesNotTruncateItsTarget() {
        val file = tmp.newFile().apply { writeText("важный текст") }
        val remote = object : Vfs by local {
            override fun localFile(path: String): File? = null
            override fun stat(path: String) = local.stat(path)?.let { it.copy(isSymlink = path == file.path) }
            override fun openWrite(path: String, size: Long): java.io.OutputStream = error("Прямая запись недопустима")
        }
        val editor = files(remote)
        val stamp = editor.load(file.path, 1024).stamp
        val error = runCatching { editor.save(file.path, "new".toByteArray(), stamp) }.exceptionOrNull()
        assertTrue(error is IOException && error.message!!.contains("ссылк"))
        assertEquals("важный текст", file.readText())
    }

    @Test
    fun changingContentDuringTheTemporaryWriteWithIdenticalMetadataIsDetected() {
        val file = tmp.newFile().apply { writeText("foo") }
        val timestamp = file.lastModified()
        val changing = object : Vfs by local {
            override fun openWrite(path: String, size: Long) = object : FilterOutputStream(local.openWrite(path, size)) {
                override fun close() {
                    super.close()
                    file.writeText("bar")
                    check(file.setLastModified(timestamp))
                }
            }
        }
        val editor = files(changing)
        val opened = editor.load(file.path, 1024)
        assertNull(editor.save(file.path, "own".toByteArray(), opened.stamp))
        assertEquals("bar", file.readText())
        assertTrue(tmp.root.list()!!.none(::isLeftover))
    }
}
