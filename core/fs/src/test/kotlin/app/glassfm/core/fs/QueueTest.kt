package app.glassfm.core.fs

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlin.random.Random

/** Пауза, проверка копий и режим «по очереди». */
class QueueTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    private fun local() = LocalVfs(trashRootFor = { null })
    private fun engine(v: Vfs, verify: Boolean = false) = FileOperations(VfsResolver { v }, TrashStore(VfsResolver { v }, { emptyList() }), verify = { verify })

    /** Чтение с задержкой: копирование идёт достаточно долго, чтобы поймать его посередине. */
    private class SlowVfs(private val inner: Vfs) : Vfs by inner {
        override fun openRead(path: String): InputStream = object : FilterInputStream(inner.openRead(path)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                Thread.sleep(15)
                return super.read(b, off, minOf(len, 64 * 1024))
            }
        }
    }

    /** Запись портит первый байт: проверка копии должна это поймать. */
    private class CorruptingVfs(private val inner: Vfs) : Vfs by inner {
        override fun openWrite(path: String, size: Long): OutputStream = corrupt(inner.openWrite(path, size))
        private fun corrupt(out: OutputStream) = object : FilterOutputStream(out) {
            private var first = true
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (first && len > 0) {
                    val copy = b.copyOfRange(off, off + len)
                    copy[0] = (copy[0].toInt() xor 0xFF).toByte()
                    first = false
                    out.write(copy, 0, len)
                } else {
                    out.write(b, off, len)
                }
            }
        }
    }

    @Test
    fun pausedCopyStopsAndResumesToTheSameResult() = runBlocking {
        val data = Random(1).nextBytes(3 * 1024 * 1024)
        val src = File(tmp.root, "big.bin").apply { writeBytes(data) }
        val dest = tmp.newFolder("dest")
        val ops = engine(SlowVfs(local()))
        val queue = OperationQueue(scope)
        val op = queue.start(OpKind.COPY, "copy") { ctl -> ops.copy(listOf(src.path), dest.path, ctl) }
        withTimeout(10_000) { while (op.progress.value.doneBytes == 0L) Thread.sleep(5) }
        queue.pause(op.id)
        withTimeout(10_000) { while (op.progress.value.phase != OpPhase.PAUSED) Thread.sleep(5) }
        val stoppedAt = op.progress.value.doneBytes
        Thread.sleep(400)
        assertEquals("на паузе байты не идут", stoppedAt, op.progress.value.doneBytes)
        assertTrue(op.progress.value.paused)
        queue.resume(op.id)
        val summary = withTimeout(30_000) { op.result.await() }!!
        assertTrue(summary.errors.toString(), summary.errors.isEmpty())
        assertArrayEquals(data, File(dest, "big.bin").readBytes())
    }

    @Test
    fun verifiedCopyRejectsCorruptionAndKeepsTheSource() = runBlocking {
        val src = File(tmp.root, "photo.jpg").apply { writeBytes(Random(2).nextBytes(200_000)) }
        val dest = tmp.newFolder("dest")
        val bad = engine(CorruptingVfs(local()), verify = true)
        val copy = bad.copy(listOf(src.path), dest.path, SilentControl())
        assertEquals(1, copy.errors.size)
        assertTrue(copy.errors.single(), "не совпала" in copy.errors.single())
        assertFalse("испорченная копия не легла под настоящим именем", File(dest, "photo.jpg").exists())
        assertEquals("и временного не осталось", emptyList<String>(), dest.list()!!.toList())

        // Перенос между «томами» (копированием) с проверкой: оригинал на месте, раз копия плохая.
        val crossVolume = object : Vfs by CorruptingVfs(local()) {
            override fun canRename(from: String, to: String) = false
        }
        val move = engine(crossVolume, verify = true).move(listOf(src.path), dest.path, SilentControl())
        assertEquals(1, move.errors.size)
        assertTrue("оригинал не удалён", src.exists())

        // Без порчи проверка проходит, копия точная.
        val good = engine(local(), verify = true).copy(listOf(src.path), dest.path, SilentControl())
        assertTrue(good.errors.toString(), good.errors.isEmpty())
        assertArrayEquals(src.readBytes(), File(dest, "photo.jpg").readBytes())
    }

    @Test
    fun sequentialModeQueuesHeavyOperationsOnly() = runBlocking {
        val queue = OperationQueue(scope, sequential = { true })
        val gate = CompletableDeferred<Unit>()
        val first = queue.start(OpKind.COPY, "первая") { gate.await(); OpSummary() }
        withTimeout(5_000) { while (first.progress.value.phase == OpPhase.QUEUED) Thread.sleep(5) }
        val second = queue.start(OpKind.MOVE, "вторая") { OpSummary(skipped = 7) }
        val light = queue.start(OpKind.RENAME, "лёгкая") { OpSummary(skipped = 1) }
        assertEquals("лёгкая не ждёт", 1L, withTimeout(5_000) { light.result.await() }!!.skipped)
        Thread.sleep(200)
        assertEquals(OpPhase.QUEUED, second.progress.value.phase)
        gate.complete(Unit)
        assertEquals(7L, withTimeout(5_000) { second.result.await() }!!.skipped)
        assertEquals(OpPhase.DONE, first.progress.value.phase)
    }

    @Test
    fun queuedOperationCanBeCancelled() = runBlocking {
        val queue = OperationQueue(scope, sequential = { true })
        val gate = CompletableDeferred<Unit>()
        queue.start(OpKind.COPY, "держит очередь") { gate.await(); OpSummary() }
        Thread.sleep(50)
        val waiting = queue.start(OpKind.EXTRACT, "ждёт") { OpSummary() }
        Thread.sleep(50)
        queue.cancel(waiting.id)
        assertEquals(null, withTimeout(5_000) { waiting.result.await() })
        assertEquals(OpPhase.CANCELLED, waiting.progress.value.phase)
        gate.complete(Unit)
        Unit
    }
}
