package app.glassfm.feature.viewer

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class RasterBudgetInvariantTest {
    @Test
    fun `a rendered PDF page fits half the byte cache at every aspect ratio`() {
        val rng = Random(271004)
        for (mib in listOf(16, 64, 128, 256, 512, 2048)) {
            val budget = RasterBudget(mib.toLong() shl 20)
            for ((width, height) in listOf(1 to Int.MAX_VALUE, Int.MAX_VALUE to 1, 595 to 842, 842 to 595) +
                List(1000) { rng.nextInt(1, 200_000) to rng.nextInt(1, 200_000) }) {
                for (request in listOf(-1, 0, 256, 1080, 2400, Int.MAX_VALUE)) {
                    val size = budget.pdf(width, height, request)
                    assertTrue(size.width in 1..2400 && size.height in 1..4096)
                    assertTrue(size.width * size.height * 8L <= budget.pdfBytes)
                }
            }
        }
        assertEquals(RasterSize(1080, 1528), RasterBudget(256L shl 20).pdf(595, 842, 1080))
    }

    @Test
    fun `zero width and extreme dimensions never wrap a sample size or exceed the budget`() {
        val budget = RasterBudget(128L shl 20)
        val sides = listOf(1, 2, 128, 1024, 4096, 50_000, Int.MAX_VALUE)
        for (w in sides) for (h in sides) for (target in listOf(-1, 0, 1, 768, Int.MAX_VALUE)) {
            val n = budget.sample(w, h, maxOf(w, h), target)
            assertTrue(n > 0 && Integer.bitCount(n) == 1)
            val actualW = (w.toLong() + n - 1) / n
            val actualH = (h.toLong() + n - 1) / n
            assertTrue(actualW <= 8192 && actualH <= 8192 && actualW * actualH <= (4L shl 20))
        }
        assertEquals(2, budget.sample(4000, 3000, 4000, 1800))
        assertEquals(1, budget.sample(1920, 1080, 1920, 1600))
    }

    @Test
    fun `cancellation during an uninterruptible open closes the unclaimed resource exactly once`() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = AtomicInteger()
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            openForRendering {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                Closeable { closed.incrementAndGet() }
            }
            error("Не должно быть передачи после отмены")
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            task.cancel()
        } finally {
            release.countDown()
        }
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(1, closed.get())
        val owned = openForRendering { Closeable { closed.incrementAndGet() } }
        assertEquals(1, closed.get())
        owned.close()
        assertEquals(2, closed.get())
    }
}
