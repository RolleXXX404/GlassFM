package app.glassfm.core.fs

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class JournalSelectionInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun aSharedParentIsReadTwiceAndAllObjectVersionsAreIndividual() {
        val folders = List(3) { tmp.newFolder() }
        val calls = mutableMapOf<String, Int>()
        val scan = JournalSelection { dir ->
            calls[dir] = (calls[dir] ?: 0) + 1
            directoryKey(dir)
        }
        val versions = List(72) { i ->
            val file = File(folders[i % 3], "запись $i").apply { writeText("x".repeat(i)) }
            val saved = scan.capture(file.path)!!
            assertEquals(journalStamp(file.path), saved)
            saved.key
        }
        scan.verify()
        assertEquals(72, versions.distinct().size)
        assertEquals(folders.associate { it.path to 2 }, calls)
        assertNull(scan.capture("sftp://host/file"))
        assertNull(scan.capture("/a/../b"))
        assertEquals(3, calls.size)
    }

    @Test
    fun aParentReplacedMidScanNeverGivesAValidPlan() {
        val folder = tmp.newFolder()
        val first = File(folder, "1").apply { writeText("первый") }
        val scan = JournalSelection()
        val old = scan.capture(first.path)!!
        assertTrue(folder.renameTo(File(tmp.root, "прежде")))
        assertTrue(folder.mkdir())
        val second = File(folder, "2").apply { writeText("второй") }
        scan.capture(second.path)
        assertTrue(runCatching { scan.verify() }.exceptionOrNull() is IOException)
        assertTrue(old.parentKey != journalStamp(second.path)!!.parentKey)
        val next = JournalSelection()
        assertEquals(journalStamp(second.path), next.capture(second.path))
        next.verify()
        assertEquals("второй", second.readText())
    }

    @Test
    fun largeSelectionHasAReceiptBeforeItsScanAndDoesNotBlockOtherRegistrations() = runBlocking {
        withTimeout(30_000) {
            for (cancel in listOf(false, true)) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                val src = tmp.newFolder()
                val dest = tmp.newFolder()
                val paths = List(80) { File(src, "файл $it").apply { writeText("x") }.path }
                val log = tmp.newFolder()
                val local = LocalVfs()
                val scanning = CountDownLatch(1)
                val resume = CountDownLatch(1)
                val entered = CompletableDeferred<Unit>()
                val resolver = VfsResolver { path ->
                    if (path == paths[1]) {
                        scanning.countDown()
                        check(resume.await(15, TimeUnit.SECONDS))
                    }
                    local
                }
                val journal = OperationJournal(log, resolver)
                val queue = OperationQueue(scope, journal = journal)
                val store = JournalStore(log)
                try {
                    val op = queue.start(OpKind.COPY, "копия", OperationPlan.transfer(paths, dest.path)) {
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                    assertTrue(scanning.await(8, TimeUnit.SECONDS))
                    assertFalse(op.journalReady.isCompleted)
                    val id = store.ids().single()
                    val receipt = store.read(id).change as JournalChange.Work
                    assertTrue(receipt.waiting && receipt.sources.isEmpty())
                    assertEquals(paths.size, receipt.count)
                    assertFalse(entered.isCompleted)
                    val independent = queue.start(OpKind.RENAME, "другая задача") { OpSummary() }
                    assertEquals(OpSummary(), independent.result.await())
                    assertEquals(listOf(id), store.ids())
                    if (cancel) queue.cancel(op.id)
                    resume.countDown()
                    if (!cancel) {
                        entered.await()
                        val plan = store.read(id).change as JournalChange.Work
                        assertFalse(plan.waiting)
                        assertEquals(paths, plan.sources.map { it.path })
                        queue.cancel(op.id)
                    }
                    assertNull(op.result.await())
                    assertEquals(!cancel, op.journalReady.await())
                    assertEquals(!cancel, entered.isCompleted)
                    assertTrue(store.ids().isEmpty())
                    assertTrue(journal.pending.value.isEmpty())
                } finally {
                    resume.countDown()
                    scope.cancel()
                }
            }
        }
    }
}
