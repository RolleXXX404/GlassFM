package app.glassfm.core.fs

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PromptPolicyInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs(trashRootFor = { null })
    private val resolver = VfsResolver { local }
    private val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }))

    @Test
    fun `replace all never changes the kind of another object or replaces a link`() = runTest {
        for (reverse in listOf(false, true)) for (move in listOf(false, true)) {
            val src = tmp.newFolder()
            val dest = tmp.newFolder()
            val names = listOf("а", "б", "в", "г", "д").let { if (reverse) it.reversed() else it }
            val paths = names.map { File(src, it).apply { writeText("новый") }.path }
            for (name in listOf("а", "д")) File(dest, name).writeText("старый")
            for (name in listOf("б", "в")) File(dest, "$name/важное").apply { parentFile.mkdirs(); writeText(name) }
            val link = File(dest, "г").toPath()
            Files.createSymbolicLink(link, tmp.newFile().toPath())
            val asked = mutableListOf<String>()
            val ctl = object : OpControl by SilentControl() {
                override suspend fun ask(prompt: Prompt): Answer {
                    val target = (prompt as Prompt.Conflict).target
                    asked += target.name
                    return Answer(if (target.isDirectory || target.isSymlink) Choice.SKIP else Choice.REPLACE, true)
                }
            }
            val result = if (move) ops.move(paths, dest.path, ctl) else ops.copy(paths, dest.path, ctl)
            assertEquals(names.dropLast(1), asked)
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertEquals(3L, result.skipped)
            for (name in listOf("а", "д")) assertEquals("новый", File(dest, name).readText())
            for (name in listOf("б", "в")) assertEquals(name, File(dest, "$name/важное").readText())
            assertTrue(Files.isSymbolicLink(link))
        }
    }

    @Test
    fun `merge all cannot authorize replacing a file by a folder`() = runTest {
        val folder = local.stat(tmp.newFolder().path)!!
        val file = local.stat(tmp.newFile().path)!!
        val ctl = SilentControl(Answer(Choice.REPLACE, true))
        val run = OpRun(ctl)
        repeat(2) {
            run.resolve(Prompt.Conflict(folder, folder))
            run.resolve(Prompt.Conflict(folder, file))
        }
        assertEquals(3, ctl.prompts.size)
    }

    @Test
    fun `delete all files does not include folders without trash`() = runTest {
        val dir = tmp.newFolder()
        val child = File(dir, "важное").apply { writeText("сохранить") }
        val files = listOf(tmp.newFile(), tmp.newFile())
        val ctl = object : OpControl by SilentControl() {
            override suspend fun ask(prompt: Prompt): Answer =
                Answer(if ((prompt as Prompt.NoTrash).item.isDirectory) Choice.SKIP else Choice.DELETE, true)
        }
        ops.moveToTrash(listOf(files[0].path, dir.path, files[1].path), ctl)
        assertTrue(files.none { it.exists() })
        assertEquals("сохранить", child.readText())
    }

    @Test
    fun `deletion without trash checks the item again after the answer`() = runTest {
        val file = tmp.newFile()
        val ctl = object : OpControl by SilentControl() {
            override suspend fun ask(prompt: Prompt): Answer {
                file.writeText("изменено")
                return Answer(Choice.DELETE)
            }
        }
        val result = ops.moveToTrash(listOf(file.path), ctl)
        assertEquals("изменено", file.readText())
        assertTrue(result.errors.isNotEmpty())
    }

    @Test
    fun `answers meant for another kind of prompt cannot authorize replacement`() = runTest {
        val src = tmp.newFile().apply { writeText("новый") }
        val file = File(tmp.newFolder(), src.name).apply { writeText("старый") }
        for (choice in listOf(Choice.DELETE, Choice.OK)) {
            val result = ops.copy(listOf(src.path), file.parent, SilentControl(Answer(choice)))
            assertEquals("старый", file.readText())
            assertTrue(result.errors.isNotEmpty())
        }
    }
}
