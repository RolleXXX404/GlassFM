package app.glassfm.core.fs

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TransferSelectionInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val v = LocalVfs()
    private val resolver = VfsResolver { v }
    private val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }))

    @Test
    fun `a source in the destination survives both selection orders and replace all`() = runTest {
        // fuzz --seed 42002 --no-faults, раунд 2: файл a/y и папка b/y копируются в a.
        for (reverse in listOf(false, true)) for (move in listOf(false, true)) {
            val root = tmp.newFolder()
            val a = File(root, "a").apply { mkdir() }
            val local = File(a, "y").apply { writeText("первый") }
            val other = File(root, "b/y").apply { mkdirs() }
            File(other, "file").writeText("второй")
            val selected = listOf(local.path, other.path).let { if (reverse) it.reversed() else it }
            val ctl = SilentControl(Answer(Choice.REPLACE, applyToAll = true))
            val result = if (move) ops.move(selected, a.path, ctl) else ops.copy(selected, a.path, ctl)
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertEquals("первый", local.readText())
            val incoming = if (move) "y (1)" else "y (2)"
            assertEquals("второй", File(a, "$incoming/file").readText())
            if (move) {
                assertFalse(other.exists())
                assertEquals(1L, result.skipped)
            } else {
                assertEquals("первый", File(a, "y (1)").readText())
                assertEquals("второй", File(other, "file").readText())
            }
            assertTrue(ctl.prompts.isEmpty())
        }
    }

    @Test
    fun `a destination subtree containing a selected file stays separate from a merge`() = runTest {
        val root = tmp.newFolder()
        val dest = File(root, "выход").apply { mkdir() }
        val nested = File(dest, "папка/данные").apply { parentFile.mkdirs(); writeText("один") }
        val source = File(root, "папка").apply { mkdir() }
        File(source, "данные").writeText("два")
        val third = File(root, "папка (1)").apply { writeText("три") }
        val input = listOf(source.path, nested.path, third.path)
        val result = ops.copy(input, dest.path + "/", SilentControl(Answer(Choice.REPLACE, true)))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertEquals("один", nested.readText())
        assertEquals("один", File(dest, "данные").readText())
        assertEquals("два", File(dest, "папка (2)/данные").readText())
        assertEquals("три", File(dest, "папка (1)").readText())
    }
}
