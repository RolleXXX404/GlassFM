package app.glassfm.core.media

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ThumbnailCacheInvariantTest {
    private val key = ThumbnailKey("/a/фото.jpg", 100, 4, 100)

    @Test
    fun smallHeapsUseAtMostTwoDecodersAndALowerCacheLimit() {
        for (mib in listOf(32, 64, 128, 256, 512, 1024)) {
            val heap = mib.toLong() shl 20
            val small = ThumbnailBudget(heap, lowRam = true)
            val normal = ThumbnailBudget(heap, lowRam = false)
            assertEquals(minOf(heap / 16, 8L shl 20), small.bytes)
            assertEquals(2, small.parallelism)
            assertEquals(1024, small.entries)
            assertEquals(heap / 8, normal.bytes)
            assertEquals(4, normal.parallelism)
            assertEquals(2048, normal.entries)
        }
    }

    @Test
    fun trimmingDropsOldestBitmapsAndMissesFirst() = runBlocking {
        val cache = ThumbnailCache<String>(8, maxEntries = 4) { it.length.toLong() }
        suspend fun read(path: String, data: String?) = cache.observe(key.copy(path = path)) { data }.first()
        for (path in listOf("aa", "bb", "cc", "dd")) read(path, path)
        assertEquals("bb", read("bb", null))
        cache.trim(keepRecent = true)
        assertEquals("dd", read("dd", null))
        assertEquals("bb", read("bb", null))
        assertEquals("11", read("aa", "11"))
        assertEquals("33", read("cc", "33"))
        cache.trim()
        for (path in listOf("1", "2", "3", "4")) read(path, null)
        cache.trim(keepRecent = true)
        assertEquals(null, read("4", "not yet"))
        assertEquals("ok", read("1", "ok"))
        cache.trim()
        assertEquals("new", read("4", "new"))
    }

    @Test
    fun anInFlightThumbnailCanReachItsObserverButCannotRefillATrimmedCache() = runBlocking {
        val cache = ThumbnailCache<String>(128) { it.length.toLong() }
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val waiting = async {
            cache.observe(key) {
                started.complete(Unit)
                finish.await()
                "first"
            }.first()
        }
        withTimeout(5_000) { started.await() }
        cache.trim()
        finish.complete(Unit)
        assertEquals("first", withTimeout(5_000) { waiting.await() })
        assertEquals("second", cache.observe(key) { "second" }.first())
        assertEquals("second", cache.observe(key) { "third" }.first())
    }

    @Test
    fun `two panels share one decode per size and refresh after an equal metadata rewrite`() = runBlocking {
        val cache = ThumbnailCache<String>(200) { it.length.toLong() }
        val count = AtomicInteger()
        val updates = Channel<String?>(Channel.UNLIMITED)
        val start = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val readers = List(2) {
            launch {
                cache.observe(key) {
                    val number = count.incrementAndGet()
                    start.complete(Unit)
                    proceed.await()
                    "image$number"
                }.collect { updates.send(it) }
            }
        }
        try {
            withTimeout(5_000) {
                start.await()
                proceed.complete(Unit)
                repeat(2) { assertEquals("image1", updates.receive()) }
                assertEquals(1, count.get())
                val large = key.copy(pixels = 250)
                assertEquals("big", cache.observe(large) { "big" }.first())
                cache.invalidate("/a/другое.jpg")
                cache.invalidate(key.path)
                val changes = List(4) { updates.receive() }
                assertEquals(2, changes.count { it == null })
                assertEquals(2, changes.count { it == "image2" })
                assertEquals(2, count.get())
                assertEquals("новое", cache.observe(large) { "новое" }.first())
            }
        } finally {
            readers.forEach { it.cancelAndJoin() }
        }
    }

    @Test
    fun `invalidation interrupts a blocked decoder and an obsolete answer cannot repopulate the cache`() = runBlocking {
        val cache = ThumbnailCache<String>(100) { 1 }
        val calls = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val signal = CountDownLatch(1)
        val value = async {
            cache.observe(key) {
                withContext(Dispatchers.IO) {
                    if (calls.incrementAndGet() == 1) cancellableRead({ signal.countDown() }) {
                        started.complete(Unit)
                        check(signal.await(4, TimeUnit.SECONDS))
                        "устарело"
                    } else "новое"
                }
            }.first { it != null }
        }
        try {
            withTimeout(6_000) {
                started.await()
                cache.invalidateTree("/a")
                assertEquals("новое", value.await())
                assertEquals("новое", cache.observe(key) { error("лишнее чтение") }.first())
                assertEquals(2, calls.get())
            }
        } finally {
            signal.countDown()
            value.cancelAndJoin()
        }
    }

    @Test
    fun `cancelling the last subscriber does not cache a miss`() = runBlocking {
        val cache = ThumbnailCache<String>(10) { 1 }
        val started = CompletableDeferred<Unit>()
        val signal = CountDownLatch(1)
        val job = launch(Dispatchers.IO) {
            cache.observe(key) {
                cancellableRead({ signal.countDown() }) {
                    started.complete(Unit)
                    signal.await(5, TimeUnit.SECONDS)
                    null
                }
            }.first()
        }
        withTimeout(4_000) {
            started.await()
            job.cancelAndJoin()
            assertEquals(0L, signal.count)
            assertEquals("ok", cache.observe(key) { "ok" }.first())
        }
    }

    @Test
    fun `weight count and temporary misses are independently bounded`() = runBlocking {
        var time = 0L
        val cache = ThumbnailCache<String>(4, maxEntries = 3, nowMs = { time }) { it.length.toLong() }
        suspend fun read(path: String, data: String?) = cache.observe(key.copy(path = path)) { data }.first()
        assertEquals("a", read("a", "a"))
        assertEquals("bb", read("b", "bb"))
        assertEquals("a", read("a", "cached"))
        assertEquals("cc", read("c", "cc"))
        assertEquals("d", read("b", "d")) // вытеснено по объёму
        assertEquals(null, read("n", null))
        assertEquals(null, read("n", "ещё рано"))
        time = 10_001
        assertEquals("ok", read("n", "ok"))
        assertEquals("xxxxx", read("large", "xxxxx"))
        assertEquals("y", read("large", "y"))
        for (i in 0..3) read("miss$i", null)
        assertEquals("1", read("miss0", "1"))
        cache.trim()
        assertEquals("2", read("miss0", "2"))
    }
}
