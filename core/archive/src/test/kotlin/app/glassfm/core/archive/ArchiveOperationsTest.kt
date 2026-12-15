package app.glassfm.core.archive

import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpProgress
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.VfsResolver
import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArchiveOperationsTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var ops: ArchiveOperations

    @Before
    fun setUp() {
        root = tmp.newFolder("work")
        val vfs = LocalVfs()
        ops = ArchiveOperations(VfsResolver { vfs }, tmp.newFolder("cache"))
    }

    private fun file(rel: String, text: String = rel) = File(root, rel).apply { parentFile.mkdirs(); writeText(text) }
    private fun p(rel: String) = File(root, rel).path

    /** Отвечает на вопросы о пароле по очереди. */
    private class Passwords(vararg answers: String?) : OpControl {
        private val queue = ArrayDeque(answers.toList())
        val asked = ArrayList<Prompt.Password>()
        override fun update(transform: (OpProgress) -> OpProgress) = Unit
        override suspend fun ask(prompt: Prompt): Answer {
            if (prompt is Prompt.Password) {
                asked += prompt
                val next = queue.removeFirstOrNull()
                return if (next == null) Answer(Choice.CANCEL) else Answer(Choice.OK, password = next)
            }
            return Answer(Choice.SKIP)
        }
    }

    private suspend fun roundTrip(format: ArchiveFormat) {
        file("Отчёты/май.txt", "майский отчёт")
        file("Отчёты/вложено/фото.jpg", "jpg")
        file("readme.md", "# привет")
        val archive = p("pack${format.extension}")
        ops.compress(listOf(p("Отчёты"), p("readme.md")), archive, format, CompressionLevel.NORMAL, null, SilentControl())
        assertTrue(File(archive).length() > 0)

        val names = ops.entries(archive).map { it.path }.toSet()
        assertTrue(names.containsAll(listOf("Отчёты", "Отчёты/май.txt", "Отчёты/вложено/фото.jpg", "readme.md")))

        val out = tmp.newFolder("out-${format.name}")
        ops.extract(archive, out.path, null, "", SilentControl())
        assertEquals("майский отчёт", File(out, "Отчёты/май.txt").readText())
        assertEquals("jpg", File(out, "Отчёты/вложено/фото.jpg").readText())
        assertEquals("# привет", File(out, "readme.md").readText())
    }

    @Test fun `zip round trip keeps cyrillic names`() = runTest { roundTrip(ArchiveFormat.ZIP) }
    @Test fun `7z round trip`() = runTest { roundTrip(ArchiveFormat.SEVEN_Z) }
    @Test fun `tar gz round trip`() = runTest { roundTrip(ArchiveFormat.TAR_GZ) }
    @Test fun `tar xz round trip`() = runTest { roundTrip(ArchiveFormat.TAR_XZ) }

    @Test
    fun `names written by windows in cp866 are decoded`() = runTest {
        val archive = File(root, "windows.zip")
        ZipArchiveOutputStream(archive).use { zip ->
            zip.setEncoding("IBM866")
            zip.setUseLanguageEncodingFlag(false)
            zip.setCreateUnicodeExtraFields(ZipArchiveOutputStream.UnicodeExtraFieldPolicy.NEVER)
            zip.putArchiveEntry(ZipArchiveEntry("Документы/Счёт №5.txt"))
            zip.write("ok".toByteArray())
            zip.closeArchiveEntry()
        }
        assertEquals(setOf("Документы", "Документы/Счёт №5.txt"), ops.entries(archive.path).map { it.path }.toSet())
    }

    @Test
    fun `password protected zip asks again after a wrong password`() = runTest {
        file("secret.txt", "тайна")
        val archive = p("secret.zip")
        ops.compress(listOf(p("secret.txt")), archive, ArchiveFormat.ZIP, CompressionLevel.NORMAL, "верный", SilentControl())

        val fresh = ArchiveOperations(VfsResolver { LocalVfs() }, tmp.newFolder("cache2"))
        val ctl = Passwords("неверный", "верный")
        val out = tmp.newFolder("out")
        fresh.extract(archive, out.path, null, "", ctl)
        assertEquals("тайна", File(out, "secret.txt").readText())
        assertEquals(listOf(false, true), ctl.asked.map { it.retry })
    }

    @Test
    fun `entries escaping the folder are dropped`() = runTest {
        val archive = File(root, "evil.zip")
        ZipArchiveOutputStream(archive).use { zip ->
            for (name in listOf("../evil.txt", "/abs.txt", "ok/../../up.txt", "good.txt")) {
                zip.putArchiveEntry(ZipArchiveEntry(name))
                zip.write("x".toByteArray())
                zip.closeArchiveEntry()
            }
        }
        val out = tmp.newFolder("out")
        ops.extract(archive.path, out.path, null, "", SilentControl())
        assertEquals(setOf("good.txt", "abs.txt"), out.list()!!.toSet())
        assertFalse(File(out.parentFile, "evil.txt").exists())
    }

    @Test
    fun `extract here makes a folder only when the archive has several top entries`() = runTest {
        file("a.txt"); file("b.txt"); file("box/c.txt")
        ops.compress(listOf(p("a.txt"), p("b.txt")), p("loose.zip"), ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl())
        ops.compress(listOf(p("box")), p("boxed.zip"), ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl())
        val dest = tmp.newFolder("dest")

        val loose = ops.extractHere(p("loose.zip"), dest.path, SilentControl())
        assertTrue(File(dest, "loose/a.txt").exists())
        assertEquals(listOf(File(dest, "loose").path), loose.created)

        val boxed = ops.extractHere(p("boxed.zip"), dest.path, SilentControl())
        assertTrue(File(dest, "box/c.txt").exists())
        assertEquals(listOf(File(dest, "box").path), boxed.created)
    }

    @Test
    fun `browsing lists one level and extracting a selection strips the base`() = runTest {
        file("box/inner/deep.txt", "deep"); file("box/top.txt", "top")
        ops.compress(listOf(p("box")), p("b.zip"), ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl())
        assertEquals(setOf("inner", "top.txt"), ops.list(p("b.zip"), "box").map { it.name }.toSet())
        assertEquals(listOf("box"), ops.list(p("b.zip"), "").map { it.name })

        val out = tmp.newFolder("sel")
        ops.extract(p("b.zip"), out.path, listOf("box/inner"), "box", SilentControl())
        assertEquals("deep", File(out, "inner/deep.txt").readText())
        assertFalse(File(out, "top.txt").exists())
    }

    @Test
    fun `existing files are kept when the answer is skip`() = runTest {
        file("a.txt", "from archive")
        ops.compress(listOf(p("a.txt")), p("a.zip"), ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl())
        val out = tmp.newFolder("o")
        File(out, "a.txt").writeText("mine")
        val s = ops.extract(p("a.zip"), out.path, null, "", SilentControl(Answer(Choice.SKIP)))
        assertEquals("mine", File(out, "a.txt").readText())
        assertEquals(1, s.skipped)
        ops.extract(p("a.zip"), out.path, null, "", SilentControl(Answer(Choice.REPLACE)))
        assertEquals("from archive", File(out, "a.txt").readText())
    }

    @Test
    fun `format detection prefers compound suffixes`() {
        assertEquals(ArchiveFormat.TAR_GZ, ArchiveFormat.detect("backup.TAR.GZ"))
        assertEquals(ArchiveFormat.GZ, ArchiveFormat.detect("log.gz"))
        assertEquals(ArchiveFormat.ZIP, ArchiveFormat.detect("app.apk"))
        assertEquals(null, ArchiveFormat.detect("zip"))
    }
}
