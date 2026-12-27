package app.glassfm.core.archive

import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OperationJournal
import app.glassfm.core.fs.OperationQueue
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.RecoveryAction
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class ArchivePublicationInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()

    private suspend fun pack(
        source: File, target: File, vfs: Vfs, format: ArchiveFormat = ArchiveFormat.ZIP,
        ctl: OpControl = SilentControl(Answer(Choice.REPLACE)), cache: File = tmp.newFolder(),
    ) = ArchiveOperations(VfsResolver { vfs }, cache).compress(
        listOf(source.path), target.path, format, CompressionLevel.NORMAL, null, ctl,
    )

    @Test
    fun `packing and extraction both journal long names before moving an existing target`() = runTest {
        for (extract in listOf(false, true)) {
            val log = tmp.newFolder()
            val src = File(tmp.newFolder(), "ф".repeat(125) + ".txt").apply { writeText("новый текст") }
            val zip = File(tmp.newFolder(), "я".repeat(125) + ".zip")
            if (extract) assertTrue(pack(src, zip, local).errors.isEmpty())
            val target = if (extract) File(tmp.newFolder(), src.name) else zip
            target.writeText("прежняя версия")
            val interrupted = object : Vfs by local {
                override fun rename(from: String, to: String) {
                    if (from != target.path) return local.rename(from, to)
                    assertEquals(1, log.listFiles()!!.count { it.extension == "op" })
                    assertTrue(File(to).name.startsWith(".glassfm-old-"))
                    local.rename(from, to)
                    throw IOException("Остановка после первого переименования")
                }
            }
            val resolver = object : VfsResolver {
                override val journal = OperationJournal(log, this)
                override fun vfsFor(path: String) = interrupted
            }
            val archives = ArchiveOperations(resolver, tmp.newFolder())
            val ctl = SilentControl(Answer(Choice.REPLACE))
            val failure = runCatching {
                if (extract) archives.extract(zip.path, target.parent, null, "", ctl)
                else archives.compress(listOf(src.path), zip.path, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, ctl)
            }.exceptionOrNull()
            assertTrue("распаковка=$extract, ошибка=$failure", failure is IOException)
            assertTrue(!target.exists())
            val restarted = VfsResolver { local }
            val journal = OperationJournal(log, restarted)
            journal.load()
            val queue = OperationQueue(this, finishedVisibleMs = 0, journal = journal)
            val notice = queue.interrupted.value.single()
            assertEquals(RecoveryAction.RESTORE_BACKUP, notice.action)
            val ops = FileOperations(restarted, TrashStore(restarted, { emptyList() }))
            val summary = queue.recover(notice.id, ops)!!.result.await()!!
            assertTrue(summary.errors.toString(), summary.errors.isEmpty())
            assertEquals("прежняя версия", target.readText())
            assertEquals("новый текст", src.readText())
            assertEquals(listOf(target.name), target.parentFile.list()!!.toList())
            assertTrue(log.list()!!.isEmpty())
        }
    }

    @Test
    fun `truncated and growing sources cannot replace an archive`() = runTest {
        val src = tmp.newFile().apply { writeText("data") }
        for (format in listOf(ArchiveFormat.ZIP, ArchiveFormat.SEVEN_Z)) for (n in listOf(0, 3, 5)) {
            val target = File(tmp.newFolder(), "папка${format.extension}").apply { writeText("сохранить") }
            val short = object : Vfs by local {
                override fun openRead(path: String) = ByteArrayInputStream(ByteArray(n))
            }
            val result = runCatching { pack(src, target, short, format) }
            assertTrue("$format $n", result.exceptionOrNull() is IOException)
            assertEquals("сохранить", target.readText())
            assertEquals(listOf(target.name), target.parentFile.list()!!.toList())
        }
    }

    @Test
    fun `an unavailable input cannot replace an archive with a partial one`() = runTest {
        val target = tmp.newFile().apply { writeText("сохранить") }
        val missing = File(tmp.root, "нет")
        val result = pack(missing, target, local)
        assertTrue(result.errors.isNotEmpty())
        assertEquals("сохранить", target.readText())
    }

    @Test
    fun `an equal length replacement while waiting does not enter the archive`() = runTest {
        val src = tmp.newFile().apply { writeText("one") }
        val replacement = tmp.newFile().apply { writeText("two"); setLastModified(src.lastModified()) }
        val target = tmp.newFile().apply { writeText("сохранить") }
        val ctl = object : OpControl by SilentControl() {
            override suspend fun ask(prompt: Prompt): Answer {
                Files.move(replacement.toPath(), src.toPath(), StandardCopyOption.REPLACE_EXISTING)
                return Answer(Choice.REPLACE)
            }
        }
        val result = runCatching { pack(src, target, local, ctl = ctl) }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals("two", src.readText())
        assertEquals("сохранить", target.readText())
    }

    @Test
    fun `a destination silently dropping bytes never publishes an incomplete archive`() = runTest {
        val src = tmp.newFile().apply { writeText("важно") }
        for (known in listOf(true, false)) for (format in listOf(ArchiveFormat.ZIP, ArchiveFormat.TAR, ArchiveFormat.SEVEN_Z)) {
            val target = File(tmp.newFolder(), "копия${format.extension}").apply { writeText("сохранить") }
            val faulty = object : Vfs by local {
                override fun localFile(path: String): File? = null
                override fun stat(path: String) = local.stat(path)?.let {
                    if (known || !it.name.startsWith(".")) it else it.copy(sizeKnown = false, sizeBytes = 0)
                }
                override fun openWrite(path: String, size: Long): OutputStream =
                    object : FilterOutputStream(local.openWrite(path, size)) {
                        override fun write(b: Int) = Unit
                        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, (len - 1).coerceAtLeast(0))
                    }
            }
            val result = runCatching { pack(src, target, faulty, format) }
            assertTrue("$format $known", result.exceptionOrNull() is IOException)
            assertEquals("сохранить", target.readText())
            assertEquals(listOf(target.name), target.parentFile.list()!!.toList())
        }
    }

    @Test
    fun `unknown input length and a fresh cache work over a nonlocal destination`() = runTest {
        val src = tmp.newFile().apply { writeBytes(ByteArray(65_539) { it.toByte() }) }
        for (format in listOf(ArchiveFormat.TAR_GZ, ArchiveFormat.ZIP, ArchiveFormat.SEVEN_Z)) {
            val cache = File(tmp.newFolder(), "не создан")
            val target = File(tmp.newFolder(), "записи${format.extension}")
            val network = object : Vfs by local {
                override fun localFile(path: String): File? = null
                override fun stat(path: String) = local.stat(path)?.let {
                    if (path == src.path) it.copy(sizeBytes = 0, sizeKnown = false) else it
                }
            }
            pack(src, target, network, format, cache = cache)
            assertTrue(cache.walk().none { it.isFile })
            val ops = ArchiveOperations(VfsResolver { local }, tmp.newFolder())
            assertArrayEquals(src.readBytes(), ops.extractForOpen(target.path, src.name).readBytes())
        }
    }

    @Test
    fun `a reference outside the selected tree never contributes data or replaces an old backup`() = runTest {
        val folder = tmp.newFolder()
        val child = File(folder, "внутри").apply { writeText("внутри") }
        val other = tmp.newFile().apply { writeText("снаружи") }
        Files.createSymbolicLink(File(folder, "ссылка").toPath(), other.toPath())
        val guarded = object : Vfs by local {
            override fun openRead(path: String) = local.openRead(path).also { assertEquals(child.path, path) }
        }
        val target = File(tmp.root, "копия.zip").apply { writeText("сохранить") }
        val blocked = pack(folder, target, guarded)
        assertTrue(blocked.errors.isNotEmpty())
        assertEquals("сохранить", target.readText())
        assertTrue(target.delete())
        val partial = pack(folder, target, guarded)
        assertEquals(1L, partial.skipped)
        assertTrue(partial.errors.isNotEmpty())
        val ops = ArchiveOperations(VfsResolver { local }, tmp.newFolder())
        assertEquals(listOf(child.name), ops.entries(target.path).filterNot { it.isDirectory }.map { it.name })
    }

    @Test
    fun `cancellation when closing a staged archive preserves the previous version`() = runTest {
        val src = tmp.newFile().apply { writeText("данные") }
        for (format in listOf(ArchiveFormat.ZIP, ArchiveFormat.TAR, ArchiveFormat.SEVEN_Z)) {
            val target = File(tmp.newFolder(), "копия${format.extension}").apply { writeText("сохранить") }
            var closes = 0
            val cache = tmp.newFolder()
            val cancelling = object : Vfs by local {
                override fun localFile(path: String): File? = null
                override fun openWrite(path: String, size: Long) = object : FilterOutputStream(local.openWrite(path, size)) {
                    override fun close() {
                        super.close()
                        closes++
                        throw kotlinx.coroutines.CancellationException("отменено")
                    }
                }
            }
            val result = runCatching { pack(src, target, cancelling, format, cache = cache) }
            assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertEquals(1, closes)
            assertTrue(cache.walk().none { it.isFile })
            assertEquals("сохранить", target.readText())
            assertEquals(listOf(target.name), target.parentFile.list()!!.toList())
        }
    }

    @Test
    fun `two inputs with the same basename round trip without losing either file`() = runTest {
        val files = listOf("а", "б").map { File(tmp.newFolder(), "фото.txt").apply { writeText(it) } }
        val target = File(tmp.root, "всё.zip")
        val ops = ArchiveOperations(VfsResolver { local }, tmp.newFolder())
        ops.compress(files.map { it.path }, target.path, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl())
        val records = ops.entries(target.path)
        assertEquals(2, records.map { it.path }.toSet().size)
        val out = tmp.newFolder()
        ops.extract(target.path, out.path, null, "", SilentControl())
        assertEquals(setOf("а", "б"), out.listFiles()!!.map { it.readText() }.toSet())
    }
}
