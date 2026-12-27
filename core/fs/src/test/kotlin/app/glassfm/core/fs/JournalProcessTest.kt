package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** Реальный запуск второй JVM. Остановка обходит catch, finally и отмену корутин.
 * Дочерний процесс видит только тестовую задачу в новой временной папке. */
class JournalProcessTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun interrupt(mode: String) {
        val cp = listOf(
            JournalChild::class.java, LocalVfs::class.java, FileItem::class.java, Unit::class.java, Job::class.java,
        ).map { File(it.protectionDomain.codeSource.location.toURI()) }.distinct().joinToString(File.pathSeparator)
        val output = File(tmp.root, "child.log")
        val child = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path, "-Xmx80m", "-cp", cp,
            JournalChild::class.java.name, tmp.root.path, mode,
        ).redirectErrorStream(true).redirectOutput(output).start()
        try {
            assertTrue("Дочерний процесс не остановился", child.waitFor(40, TimeUnit.SECONDS))
            assertEquals(output.readText(), JournalChild.INTERRUPTED, child.exitValue())
        } finally {
            if (child.isAlive) child.destroyForcibly()
        }
    }

    @Test
    fun processLossWhileAwaitingAnAnswerRestoresBothActiveAndWaitingTasks() = runBlocking {
        interrupt("queue")
        val source = File(tmp.root, "src")
        val dest = File(tmp.root, "dest")
        val local = LocalVfs()
        val resolver = VfsResolver { local }
        val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val journal = OperationJournal(File(tmp.root, "journal"), resolver)
        val queue = OperationQueue(scope, journal = journal)
        try {
            withTimeout(15_000) {
                val records = queue.interrupted.first { it.size == 2 }
                assertTrue(records[0].title.startsWith("Прервано"))
                assertTrue(records[1].title.startsWith("В очереди"))
                assertTrue(queue.operations.value.isEmpty())
                assertEquals(listOf("а", "б"), dest.list()!!.sorted())
                assertEquals("оригинал", File(dest, "б").readText())
                for (record in records) {
                    val result = queue.recover(record.id, ops)!!.result.await()!!
                    assertTrue(result.errors.toString(), result.errors.isEmpty())
                    assertEquals(1L, result.recovered)
                }
                assertEquals("оригинал", File(dest, "б").readText())
                for (name in listOf("а", "в", "г")) {
                    assertEquals(name, File(source, name).readText())
                    assertEquals(name, File(dest, name).readText())
                }
                assertTrue(queue.interrupted.value.isEmpty())
                assertTrue(JournalStore(File(tmp.root, "journal")).ids().isEmpty())
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun interruptedCrossTypeReplacementRestoresLongDirectoryName() = runBlocking {
        interrupt("replace")
        val target = File(tmp.root, "dest/${JournalChild.name}")
        assertFalse(target.exists())
        val local = LocalVfs()
        val j = OperationJournal(File(tmp.root, "journal")) { local }
        j.load()
        assertFalse(target.exists())
        val notice = j.pending.value.single()
        assertEquals(RecoveryAction.RESTORE_BACKUP, notice.action)
        assertTrue(notice.detail.contains(".glassfm-old-"))
        j.recover(notice.id, SilentControl())
        assertEquals("оригинал", File(target, "данные").readText())
        assertEquals("копия", File(tmp.root, "src/${JournalChild.name}").readText())
        assertTrue(j.pending.value.isEmpty())
    }
}

object JournalChild {
    const val INTERRUPTED = 76
    val name = "я".repeat(127)

    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val root = File(args[0])
        val local = LocalVfs()
        val dest = File(root, "dest").apply { check(mkdir()) }
        val source = File(root, "src").apply { check(mkdir()) }
        val target = File(dest, name)
        val v = object : Vfs by local {
            override fun rename(from: String, to: String) {
                local.rename(from, to)
                if (from == target.path) Runtime.getRuntime().halt(INTERRUPTED)
            }
        }
        val resolver = object : VfsResolver {
            override fun vfsFor(path: String): Vfs = if (args[1] == "queue") local else v
            override val journal = OperationJournal(File(root, "journal"), this)
        }
        val engine = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        if (args[1] == "queue") withTimeout(15_000) {
            val paths = listOf("а", "б", "в", "г").map { File(source, it).apply { writeText(it) }.path }
            File(dest, "б").writeText("оригинал")
            val queue = OperationQueue(this, journal = resolver.journal, sequential = { true })
            val first = queue.start(OpKind.COPY, "копия", OperationPlan.transfer(paths.take(3), dest.path)) {
                engine.copy(paths.take(3), dest.path, it)
            }
            first.progress.first { it.phase == OpPhase.WAITING }
            val queued = queue.start(OpKind.MOVE, "перенос", OperationPlan.transfer(paths.takeLast(1), dest.path)) {
                engine.move(paths.takeLast(1), dest.path, it)
            }
            check(queued.journalReady.await())
            check(queued.progress.value.phase == OpPhase.QUEUED)
            Runtime.getRuntime().halt(INTERRUPTED)
        }
        check(args[1] == "replace")
        val file = File(source, name).apply { writeText("копия") }
        check(target.mkdir())
        File(target, "данные").writeText("оригинал")
        engine.copy(listOf(file.path), dest.path, SilentControl(Answer(Choice.REPLACE)))
        check(false) { "Замена не дошла до первого переименования" }
    }
}
