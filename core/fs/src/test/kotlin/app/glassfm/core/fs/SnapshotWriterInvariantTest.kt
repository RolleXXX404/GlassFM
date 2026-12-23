package app.glassfm.core.fs

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SnapshotWriterInvariantTest {
    @Test
    fun `a delayed write cannot overwrite a more recent deletion`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val saved = mutableListOf<List<String>>()
        var inflight = 0
        val writer = SnapshotWriter<List<String>>(backgroundScope, onFailure = { throw it }) { snapshot ->
            assertEquals(1, ++inflight)
            if (saved.isEmpty()) {
                started.complete(Unit)
                release.await()
            }
            saved.add(snapshot)
            inflight--
            if (snapshot.isEmpty()) done.complete(Unit)
        }
        writer.submit(listOf("первый"))
        started.await()
        repeat(5_000) { writer.submit(listOf("обновление $it")) }
        writer.submit(emptyList())
        release.complete(Unit)
        done.await()
        assertEquals(listOf(listOf("первый"), emptyList()), saved)
        assertEquals(0, inflight)
    }

    @Test
    fun `different stores cannot discard one another and writing continues after a failure`() = runTest {
        val error = CompletableDeferred<Exception>()
        val first = CompletableDeferred<Int>()
        val second = CompletableDeferred<Int>()
        val tabs = SnapshotWriter<Int>(backgroundScope, onFailure = { error.complete(it) }) { number ->
            if (number == 1) throw IOException("недостаточно места")
            first.complete(number)
        }
        val servers = SnapshotWriter<Int>(backgroundScope, onFailure = { throw it }) { second.complete(it) }
        tabs.submit(1)
        assertTrue(error.await() is IOException)
        tabs.submit(2)
        servers.submit(3)
        assertEquals(2, first.await())
        assertEquals(3, second.await())
    }

    @Test
    fun `owner cancellation releases pending work with no false error`() = runTest {
        val job = Job()
        val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + job)
        val entered = CompletableDeferred<Unit>()
        val writer = SnapshotWriter<Int>(scope, onFailure = { throw AssertionError(it) }) {
            entered.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        }
        assertTrue(writer.submit(1))
        entered.await()
        assertTrue(writer.submit(2))
        job.cancelAndJoin()
        assertFalse(writer.submit(3))
    }
}
