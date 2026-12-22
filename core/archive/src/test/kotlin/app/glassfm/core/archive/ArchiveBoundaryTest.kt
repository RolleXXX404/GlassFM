package app.glassfm.core.archive

import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveBoundaryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun archive(vararg names: String): File = File(tmp.newFolder(), "папка.zip").also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                zip.write("из архива".toByteArray())
                zip.closeEntry()
            }
        }
    }

    private fun engine(): ArchiveOperations {
        val local = LocalVfs()
        return ArchiveOperations(VfsResolver { local }, tmp.newFolder())
    }

    @Test
    fun `an archive never replaces a directory even with a replace answer`() = runTest {
        val source = tmp.newFile().apply { writeText("данные") }
        for (choice in listOf(Choice.REPLACE, Choice.KEEP_BOTH, Choice.SKIP)) {
            val root = tmp.newFolder()
            val dir = File(root, "копия.zip").apply { mkdir() }
            val child = File(dir, "важное").apply { writeText("сохранить") }
            val result = runCatching {
                engine().compress(listOf(source.path), dir.path, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl(Answer(choice)))
            }
            assertEquals("сохранить", child.readText())
            assertEquals(choice == Choice.REPLACE, result.exceptionOrNull() is IOException)
            assertEquals(choice == Choice.KEEP_BOTH, File(root, "копия (1).zip").isFile)
            assertTrue(root.list()!!.none { it.startsWith(".") })
        }
    }

    @Test
    fun `only the version confirmed by the user may be replaced when packing or extracting`() = runTest {
        for (pack in listOf(false, true)) {
            val root = tmp.newFolder()
            val target = File(root, "копия.zip").apply { writeText("первая") }
            val zip = archive(target.name)
            val ctl = object : OpControl by SilentControl() {
                override suspend fun ask(prompt: Prompt): Answer {
                    target.writeText("совсем другая версия")
                    return Answer(Choice.REPLACE)
                }
            }
            val result = runCatching {
                if (pack) engine().compress(listOf(zip.path), target.path, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, ctl)
                else engine().extract(zip.path, root.path, null, "", ctl)
            }
            assertTrue(result.exceptionOrNull() is IOException)
            assertEquals("совсем другая версия", target.readText())
            assertEquals(listOf(target.name), root.list()!!.toList())
        }
    }

    @Test
    fun `a newly occupied name is never treated as permission to overwrite`() = runTest {
        for (keepBoth in listOf(false, true)) {
            val root = tmp.newFolder()
            val source = tmp.newFile().apply { writeText("источник") }
            val target = File(root, "копия.zip")
            if (keepBoth) target.writeText("первый")
            val free = if (keepBoth) File(root, "копия (1).zip") else target
            val local = LocalVfs()
            val occupied = object : Vfs by local {
                override fun stat(path: String) = local.stat(path).also { item ->
                    if (path == free.path && item == null) free.writeText("успели занять")
                }
            }
            val ops = ArchiveOperations(VfsResolver { occupied }, tmp.newFolder())
            val result = runCatching {
                ops.compress(listOf(source.path), target.path, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl(Answer(Choice.KEEP_BOTH)))
            }
            assertTrue(result.exceptionOrNull() is IOException)
            if (keepBoth) assertEquals("первый", target.readText())
            assertEquals("успели занять", free.readText())
            assertTrue(root.list()!!.none { it.startsWith(".") })
        }
    }

    @Test
    fun `a folder in the middle of replace all during extraction needs a fresh decision`() = runTest {
        val zip = archive("один", "два", "три")
        val root = tmp.newFolder()
        val files = listOf("один", "три").map { File(root, it).apply { writeText("старый") } }
        val child = File(root, "два/важное").apply { parentFile.mkdirs(); writeText("сохранить") }
        val questions = mutableListOf<Prompt.Conflict>()
        val ctl = object : OpControl by SilentControl() {
            override suspend fun ask(prompt: Prompt): Answer {
                questions += prompt as Prompt.Conflict
                return Answer(if (prompt.canReplace) Choice.REPLACE else Choice.KEEP_BOTH, true)
            }
        }
        engine().extract(zip.path, root.path, null, "", ctl)
        assertEquals(listOf(true, false), questions.map { it.canReplace })
        assertTrue(files.all { it.readText() == "из архива" })
        assertEquals("из архива", File(root, "два (1)").readText())
        assertEquals("сохранить", child.readText())
    }

    @Test
    fun `all parents stay below the extraction root even when the last directory exists`() = runTest {
        val zip = archive("выбор/путь/внутри/текст")
        for (existing in listOf(false, true)) for (selection in listOf(false, true)) {
            val root = tmp.newFolder()
            val outside = tmp.newFolder()
            if (existing) File(outside, "внутри").mkdir()
            val parent = if (selection) root else File(root, "выбор").apply { mkdir() }
            Files.createSymbolicLink(File(parent, "путь").toPath(), outside.toPath())
            val before = outside.walkTopDown().map { it.relativeTo(outside).path }.toList()
            val result = runCatching {
                val wanted = if (selection) listOf("выбор/путь") else null
                engine().extract(zip.path, root.path + "/", wanted, if (selection) "выбор" else "", SilentControl())
            }
            assertEquals(before, outside.walkTopDown().map { it.relativeTo(outside).path }.toList())
            assertTrue(result.exceptionOrNull() is IOException)
        }
    }

    @Test
    fun `replacing an ancestor during a conflict answer cannot redirect a write`() = runTest {
        val zip = archive("книги/текст")
        val root = tmp.newFolder()
        val books = File(root, "книги").apply { mkdir() }
        File(books, "текст").writeText("старый")
        val outside = tmp.newFolder()
        val outsideFile = File(outside, "текст").apply { writeText("вне") }
        val ctl = object : OpControl by SilentControl() {
            override suspend fun ask(prompt: Prompt): Answer {
                Files.move(books.toPath(), File(root, "старые").toPath())
                Files.createSymbolicLink(books.toPath(), outside.toPath())
                return Answer(Choice.REPLACE)
            }
        }
        val result = runCatching { engine().extract(zip.path, root.path, null, "", ctl) }
        assertEquals("вне", outsideFile.readText())
        assertEquals(listOf("текст"), outside.list()!!.toList())
        assertTrue(result.exceptionOrNull() is IOException)
    }

    @Test
    fun `an unversioned remote archive is read once per operation and refreshed between opens`() = runTest {
        val zip = archive("первый.txt")
        val local = LocalVfs()
        var reads = 0
        val remote = object : Vfs by local {
            override fun localFile(path: String): File? = null
            override fun stat(path: String) = local.stat(path)?.copy(sizeKnown = false, sizeBytes = 0, modifiedMs = 0)
            override fun openRead(path: String) = local.openRead(path).also { reads++ }
        }
        val ops = ArchiveOperations(VfsResolver { remote }, tmp.newFolder())
        val first = ops.extractForOpen(zip.path, "первый.txt")
        assertEquals("из архива", first.readText())
        assertEquals(1, reads)
        archive("второй.txt").copyTo(zip, overwrite = true)
        assertEquals("из архива", ops.extractForOpen(zip.path, "второй.txt").readText())
        assertEquals(2, reads)
        val out = tmp.newFolder()
        ops.extractHere(zip.path, out.path, SilentControl())
        assertEquals(3, reads)
        assertEquals("из архива", File(out, "второй.txt").readText())
        assertEquals("из архива", first.readText())
    }

    @Test
    fun `replacing an archive with the same metadata invalidates its index and preview`() = runTest {
        val zip = archive("а")
        val replacement = archive("б").apply { setLastModified(zip.lastModified()) }
        assertEquals(zip.length(), replacement.length())
        val ops = engine()
        assertEquals("из архива", ops.extractForOpen(zip.path, "а").readText())
        Files.move(replacement.toPath(), zip.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        assertTrue(runCatching { ops.extractForOpen(zip.path, "а") }.exceptionOrNull() is IOException)
        assertEquals("из архива", ops.extractForOpen(zip.path, "б").readText())
    }

    @Test
    fun `only regular listed entries can be served from cache`() = runTest {
        val zip = archive("книги/текст")
        val ops = engine()
        val cached = ops.extractForOpen(zip.path, "книги/текст")
        val other = File(cached.parentFile, "чужой").apply { writeText("не запись архива") }
        assertEquals("из архива", ops.extractForOpen(zip.path, "книги/текст").readText())
        for (inner in listOf("книги/чужой", "книги/../книги/чужой", "книги")) {
            assertTrue(inner, runCatching { ops.extractForOpen(zip.path, inner) }.exceptionOrNull() is IOException)
        }
        assertTrue(cached.delete())
        Files.createSymbolicLink(cached.toPath(), other.toPath())
        assertTrue(runCatching { ops.extractForOpen(zip.path, "книги/текст") }.exceptionOrNull() is IOException)
        assertEquals("не запись архива", other.readText())
    }

    @Test
    fun `compression refuses a path that does not match the listed directory`() = runTest {
        val dir = tmp.newFolder()
        val outside = tmp.newFile().apply { writeText("нельзя читать") }
        val local = LocalVfs()
        val listing = object : Vfs by local {
            override fun list(path: String) = if (path == dir.path) {
                listOf(local.stat(outside.path)!!.copy(name = "дочерний"))
            } else local.list(path)
        }
        val ops = ArchiveOperations(VfsResolver { listing }, tmp.newFolder())
        val output = File(tmp.newFolder(), "папка.zip")
        val result = ops.compress(listOf(dir.path), output.path, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl())
        assertEquals(1, result.errors.size)
        assertTrue(ops.entries(output.path).all { it.isDirectory })
    }

    @Test
    fun `normal extraction is independent of entry order and trailing slash`() = runTest {
        val names = listOf("том/путь/файл", "том/сосед")
        for (order in listOf(names, names.reversed())) for (slash in listOf("", "/")) {
            val zip = archive(*order.toTypedArray())
            val root = tmp.newFolder()
            val result = engine().extract(zip.path, root.path + slash, listOf("том/путь"), "том", SilentControl())
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertEquals("из архива", File(root, "путь/файл").readText())
            assertFalse(File(root, "сосед").exists())
            assertEquals(listOf(File(root, "путь").path), result.created)
        }
    }
}
