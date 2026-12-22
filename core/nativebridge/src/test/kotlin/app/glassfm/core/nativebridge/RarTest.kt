package app.glassfm.core.nativebridge

import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.archive.ArchiveOperations
import app.glassfm.core.archive.PasswordRequiredException
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpProgress
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.VfsResolver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** RAR через JNI и настоящий UnRAR (ядро, собранное под хост). */
class RarTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var data: File
    private lateinit var ops: ArchiveOperations

    @Before
    fun setUp() {
        assumeTrue("ядро не загрузилось", NativeBridge.isLoaded)
        data = File(System.getProperty("rar.testdata"))
        val vfs = LocalVfs()
        ops = ArchiveOperations(VfsResolver { vfs }, tmp.newFolder("cache"), NativeRarBackend())
    }

    private fun copyOf(name: String) = File(data, name).copyTo(File(tmp.root, name)).path

    private class Passwords(vararg answers: String?) : OpControl {
        private val queue = ArrayDeque(answers.toList())
        val asked = ArrayList<Prompt.Password>()
        override fun update(transform: (OpProgress) -> OpProgress) = Unit
        override suspend fun ask(prompt: Prompt): Answer {
            if (prompt is Prompt.Password) {
                asked += prompt
                val next = queue.removeFirstOrNull() ?: return Answer(Choice.CANCEL)
                return Answer(Choice.OK, password = next)
            }
            return Answer(Choice.SKIP)
        }
    }

    @Test
    fun `non archive is rejected on open and success clears the error`() {
        val bad = tmp.newFile("bad.rar").apply { writeText("обычный текст") }
        assertEquals(0L, NativeBridge.nativeRarOpen(bad.path, null))
        assertTrue(NativeBridge.nativeRarLastError().startsWith("ERROR:"))
        NativeRarBackend().open(File(copyOf("version.rar")), null).use {
            assertEquals("", NativeBridge.nativeRarLastError())
            assertEquals("VERSION", it.next()?.name)
        }
    }

    @Test
    fun `receiver can close the archive while streaming`() {
        val handle = NativeBridge.nativeRarOpen(copyOf("version.rar"), null)
        assertTrue(handle != 0L)
        try {
            assertTrue(NativeBridge.nativeRarNext(handle)!!.endsWith("/VERSION"))
            val output = java.io.ByteArrayOutputStream()
            val result = NativeBridge.nativeRarStream(handle, object : RarSink {
                override fun write(buffer: ByteArray, length: Int): Boolean {
                    assertTrue(buffer.size <= 11)
                    output.write(buffer, 0, length)
                    NativeBridge.nativeRarClose(handle)
                    return true
                }
            })
            assertEquals(null, result)
            assertEquals("unrar-0.4.0", output.toString("UTF-8"))
            assertTrue(NativeBridge.nativeRarNext(handle)!!.startsWith("!ERROR:"))
        } finally {
            NativeBridge.nativeRarClose(handle)
        }
    }

    @Test
    fun `receiver reports original write failure`() {
        val error = IOException("Ошибка записи файла")
        NativeRarBackend().open(File(copyOf("version.rar")), null).use { reader ->
            reader.next()
            val result = runCatching { reader.stream { _, _ -> throw error } }
            assertTrue(result.exceptionOrNull() === error)
        }
    }

    @Test
    fun `rar is detected and browsed like a folder`() = runBlocking {
        assertEquals(ArchiveFormat.RAR, ArchiveFormat.detect("Фото.part1.RAR"))
        val archive = copyOf("version.rar")
        assertEquals(listOf("VERSION"), ops.list(archive, "").map { it.name })
    }

    @Test
    fun `extraction streams through the engine`() = runBlocking {
        val archive = copyOf("unicode-entry.rar")
        val out = tmp.newFolder("out")
        val s = ops.extract(archive, out.path, null, "", SilentControl())
        assertTrue(s.errors.toString(), s.errors.isEmpty())
        assertEquals("foobar\n", File(out, "unicodefilename❤️.txt").readText())
    }

    @Test
    fun `encrypted data asks for a password until it fits`() = runBlocking {
        val archive = copyOf("crypted.rar")
        val out = tmp.newFolder("out")
        val ctl = Passwords("wrong", "unrar")
        ops.extract(archive, out.path, null, "", ctl)
        assertEquals(listOf(false, true), ctl.asked.map { it.retry })
        assertEquals("target\nCargo.lock\n", out.walkTopDown().first { it.isFile }.readText())
    }

    @Test
    fun `encrypted headers need a password even to list`() {
        val archive = copyOf("comment-hpw-password.rar")
        try {
            ops.entries(archive)
            throw AssertionError("ожидался запрос пароля")
        } catch (e: PasswordRequiredException) {
            assertFalse(e.wrong)
        }
        ops.rememberPassword(archive, "password")
        assertTrue(ops.entries(archive).isNotEmpty())
    }

    @Test
    fun `skipped conflict keeps the walk in step`() = runBlocking {
        val archive = copyOf("unicode-entry.rar")
        val out = tmp.newFolder("out")
        File(out, "unicodefilename❤️.txt").writeText("mine")
        val s = ops.extract(archive, out.path, null, "", SilentControl(Answer(Choice.SKIP)))
        assertEquals(1, s.skipped)
        assertEquals("mine", File(out, "unicodefilename❤️.txt").readText())
    }

    @Test
    fun `missing volume is explained`() = runBlocking {
        val archive = copyOf("archive.part1.rar")
        val out = tmp.newFolder("out")
        try {
            ops.extract(archive, out.path, null, "", SilentControl(Answer(Choice.REPLACE)))
            throw AssertionError("ожидалась ошибка")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("следующей части"))
        }
    }

    @Test
    fun `open for viewing gives a complete file`() = runBlocking {
        val archive = copyOf("version.rar")
        val f = ops.extractForOpen(archive, "VERSION")
        assertEquals("unrar-0.4.0", f.readText())
        assertEquals(f, ops.extractForOpen(archive, "VERSION"))
    }
}
