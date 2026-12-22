package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class OpProgressInvariantTest {
    private var now = -10_000_000_000L
    private val ctl = SilentControl()
    private val run = OpRun(ctl) { now }

    @Test
    fun `a failed operation does not fabricate full progress`() {
        run.start(3, 12)
        run.bytes(4)
        run.item()
        run.error("ошибка")
        run.summary()
        assertEquals(1L, ctl.last.doneItems)
        assertEquals(4L, ctl.last.doneBytes)
        assertEquals(1f / 3, ctl.last.fraction)
        assertEquals(0L, ctl.last.bytesPerSecond)
    }

    @Test
    fun `a large transfer cannot wrap rate or accumulated bytes`() {
        run.start(1, Long.MAX_VALUE)
        now += 1_000_000_000L
        run.bytes(12_000_000_000L)
        assertEquals(12_000_000_000L, ctl.last.bytesPerSecond)
        now += 800_000_000L
        run.bytes(Long.MAX_VALUE - run.doneBytes)
        assertTrue(ctl.last.bytesPerSecond > 0)
        assertThrows(IOException::class.java) { run.bytes(1) }
        assertThrows(IOException::class.java) { run.bytes(-1) }
        assertEquals(Long.MAX_VALUE, run.doneBytes)
    }

    @Test
    fun `skips never inflate throughput and unknown bytes use item progress`() {
        run.start(3, 42, sizeKnown = false)
        now += 1_000_000_000L
        run.advance(1, 42)
        assertEquals(0L, ctl.last.bytesPerSecond)
        assertEquals(42L, run.plannedBytes)
        assertEquals(1f / 3, ctl.last.fraction)
        assertEquals("1 из 3", ctl.last.amountLabel())
        now += 1_000_000_000L
        run.bytes(125)
        assertEquals(125L, ctl.last.bytesPerSecond)
        assertEquals(1f / 3, ctl.last.fraction)
    }

    @Test
    fun `waiting for a prompt is excluded from the next speed interval`() = runTest {
        val control = object : OpControl by ctl {
            override suspend fun ask(prompt: Prompt): Answer {
                now += 80_000_000_000L
                return Answer(Choice.SKIP)
            }
        }
        val op = OpRun(control) { now }
        op.start(2, 1500)
        now += 1_000_000_000L
        op.bytes(1000)
        assertEquals(1000L, ctl.last.bytesPerSecond)
        op.resolve(Prompt.NoTrash(FileItem("/a", "a", false, 0, 0), "нет корзины"))
        now += 1_000_000_000L
        op.bytes(500)
        assertEquals(500L, ctl.last.bytesPerSecond)
    }

    @Test
    fun `a partial second is rounded up and a missing byte estimate has no ETA`() {
        val p = OpProgress(OpPhase.RUNNING, 1000, 999, 2, 1, bytesPerSecond = 1000)
        assertTrue(p.transferLabel().endsWith("≈ 1 с"))
        assertTrue("≈" !in p.copy(totalBytes = 0).transferLabel())
        assertEquals("На паузе · 1 из 2", p.copy(phase = OpPhase.PAUSED, totalBytes = 0).transferLabel())
    }

    @Test
    fun `a counting job is indeterminate and a byte estimate never exceeds the denominator`() {
        assertNull(OpProgress(OpPhase.PREPARING, totalItems = 40).fraction)
        val p = OpProgress(OpPhase.RUNNING, totalBytes = 5, doneBytes = 8, totalItems = 3, doneItems = 1)
        assertEquals("1 из 3", p.amountLabel())
        assertEquals(1f / 3, p.fraction)
    }
}
