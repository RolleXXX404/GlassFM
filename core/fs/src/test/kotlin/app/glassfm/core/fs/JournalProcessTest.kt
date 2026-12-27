package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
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
            override fun vfsFor(path: String) = v
            override val journal = OperationJournal(File(root, "journal"), this)
        }
        val engine = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        check(args[1] == "replace")
        val file = File(source, name).apply { writeText("копия") }
        check(target.mkdir())
        File(target, "данные").writeText("оригинал")
        engine.copy(listOf(file.path), dest.path, SilentControl(Answer(Choice.REPLACE)))
        check(false) { "Замена не дошла до первого переименования" }
    }
}
