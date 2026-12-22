package app.glassfm.core.fs

import app.glassfm.core.model.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Цепочка переименований. В каждом срезе проверяем и содержимое, и все имена, включая скрытые. */
class BatchRenameInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()
    private val original = mapOf("а" to "A", "б" to "B", "в" to "C", "чужой" to "X")

    private fun prepare(): File = tmp.newFolder().also { dir ->
        original.forEach { (name, value) -> File(dir, name).writeText(value) }
    }

    private fun snapshot(dir: File) = dir.listFiles()!!.associate { it.name to it.readText() }

    private fun engine(v: Vfs): FileOperations {
        val resolver = VfsResolver { v }
        return FileOperations(resolver, TrashStore(resolver, { emptyList() }))
    }

    private val orders = listOf("абв", "авб", "бав", "бва", "ваб", "вба")
    private val cycle = mapOf('а' to "б", 'б' to "в", 'в' to "а")
    private fun pairs(dir: File, order: String) = order.map { File(dir, it.toString()).path to cycle.getValue(it) }

    @Test
    fun `one failed rename at any step restores the whole cycle in any order`() = runTest {
        for (order in orders) for (at in 1..6) {
            val dir = prepare()
            var calls = 0
            val failing = object : Vfs by local {
                override fun rename(from: String, to: String) {
                    if (++calls == at) throw IOException("сбой №$at")
                    local.rename(from, to)
                }
            }
            val failure = runCatching { engine(failing).renameMany(pairs(dir, order), SilentControl()) }.exceptionOrNull()
            assertTrue("порядок $order, шаг $at", failure is IOException)
            assertEquals("порядок $order, шаг $at", original, snapshot(dir))
        }
    }

    @Test
    fun `cancellation between steps rolls back and never runs the rest of the chain`() = runTest {
        for (at in 1..6) {
            val dir = prepare()
            var calls = 0
            val tracking = object : Vfs by local {
                override fun rename(from: String, to: String) {
                    calls++
                    local.rename(from, to)
                }
            }
            val ctl = object : OpControl by SilentControl() {
                override val paused get() = calls >= at - 1
                override suspend fun checkpoint(): Unit = throw CancellationException("стоп")
            }
            val failure = runCatching { engine(tracking).renameMany(pairs(dir, "абв"), ctl) }.exceptionOrNull()
            assertTrue("шаг $at", failure is CancellationException)
            assertEquals(2 * (at - 1), calls)
            assertEquals(original, snapshot(dir))
        }
    }

    @Test
    fun `success and undo do not depend on submission order`() = runTest {
        val ops = engine(local)
        for (order in orders) {
            val dir = prepare()
            val done = ops.renameMany(pairs(dir, order), SilentControl())
            assertEquals(mapOf("а" to "C", "б" to "A", "в" to "B", "чужой" to "X"), snapshot(dir))
            assertEquals(3, done.transfers.size)
            val undo = done.transfers.map { it.to to Paths.name(it.from) }
            ops.renameMany(undo, SilentControl())
            assertEquals(original, snapshot(dir))
        }
    }

    @Test
    fun `collision or duplicate cannot commit a prefix or overwrite another file`() = runTest {
        // fuzz --seed 32001, раунд 36. Ранее уже занятое имя обнаруживалось только
        // после первого прохода, и единичный сбой возврата оставлял скрытый файл.
        var calls = 0
        val tracking = object : Vfs by local {
            override fun rename(from: String, to: String) {
                calls++
                local.rename(from, to)
            }
        }
        for (targets in listOf(listOf("г", "чужой"), listOf("г", "г"), listOf("б", "б"))) {
            val dir = prepare()
            val changes = listOf("а", "б").map { File(dir, it).path }.zip(targets)
            val result = runCatching { engine(tracking).renameMany(changes, SilentControl()) }
            assertTrue(result.exceptionOrNull() is IOException || result.getOrNull()?.errors?.isNotEmpty() == true)
            assertEquals(0, calls)
            assertEquals(targets.toString(), original, snapshot(dir))
        }
    }

    @Test
    fun `file arriving after preflight survives rollback`() = runTest {
        val dir = prepare()
        val target = File(dir, "новый")
        val racing = object : Vfs by local {
            override fun rename(from: String, to: String) {
                if (to == target.path) target.writeText("другой процесс")
                local.rename(from, to)
            }
        }
        val changes = listOf(File(dir, "а").path to "б", File(dir, "б").path to target.name)
        val result = runCatching { engine(racing).renameMany(changes, SilentControl()) }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(original + (target.name to "другой процесс"), snapshot(dir))
    }
}
