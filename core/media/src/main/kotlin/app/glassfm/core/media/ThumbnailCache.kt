package app.glassfm.core.media

import app.glassfm.core.model.Paths
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class ThumbnailKey(val path: String, val modifiedMs: Long, val bytes: Long, val pixels: Int)

/**
 * Один декодер на файл, отдельные результаты для разных размеров плитки.
 * Смена поколения аннулирует и готовые снимки, и незавершённое чтение.
 * Журнал всех встреченных путей не нужен: остаются только подписчики и записи LRU.
 */
internal class ThumbnailCache<T : Any>(
    private val maxBytes: Long,
    private val maxEntries: Int = 2048,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sizeOf: (T) -> Long,
) {
    private class Slot {
        val revision = MutableStateFlow(0L)
        val readers = Mutex()
        val keys = HashSet<ThumbnailKey>()
        var users = 0
    }

    private class Entry<T>(val value: T?, val weight: Long, val created: Long)
    private val slots = HashMap<String, Slot>()
    private val ready = LinkedHashMap<ThumbnailKey, Entry<T>>(16, 0.75f, true)
    private var bytes = 0L

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(key: ThumbnailKey, decode: suspend () -> T?): Flow<T?> = flow {
        val slot = synchronized(this@ThumbnailCache) {
            slots.getOrPut(key.path) { Slot() }.also { it.users++ }
        }
        try {
            var first = true
            emitAll(slot.revision.transformLatest { version ->
                if (!first) emit(null)
                first = false
                val result = slot.readers.withLock {
                    if (slot.revision.value != version) return@withLock null
                    cached(key) ?: run {
                        val value = decode()
                        currentCoroutineContext().ensureActive()
                        val entry = Entry(value, value?.let(sizeOf)?.coerceAtLeast(1L) ?: 0L, nowMs())
                        synchronized(this@ThumbnailCache) {
                            if (slot.revision.value == version && entry.weight <= maxBytes) put(key, slot, entry)
                        }
                        entry
                    }
                }
                if (result != null && slot.revision.value == version) emit(result.value)
            }.buffer(0))
        } finally {
            synchronized(this@ThumbnailCache) {
                slot.users--
                release(key.path, slot)
            }
        }
    }.distinctUntilChanged()

    @Synchronized
    private fun cached(key: ThumbnailKey): Entry<T>? {
        val entry = ready[key] ?: return null
        // Ошибка может быть временной, например пока камера дописывает файл.
        if (entry.value != null || nowMs() - entry.created < 10_000L) return entry
        remove(key)
        return null
    }

    private fun put(key: ThumbnailKey, slot: Slot, entry: Entry<T>) {
        ready[key] = entry
        slot.keys += key
        bytes += entry.weight
        while (bytes > maxBytes || ready.size > maxEntries) remove(ready.keys.first())
    }

    private fun remove(key: ThumbnailKey) {
        bytes -= ready.remove(key)?.weight ?: return
        val slot = slots.getValue(key.path)
        slot.keys.remove(key)
        release(key.path, slot)
    }

    private fun release(path: String, slot: Slot) {
        if (slot.users == 0 && slot.keys.isEmpty()) slots.remove(path)
    }

    @Synchronized
    fun invalidate(path: String) {
        val slot = slots[path] ?: return
        for (key in slot.keys.toList()) remove(key)
        slot.revision.value++
    }

    @Synchronized
    fun invalidateTree(root: String) {
        for (path in slots.keys.filter { Paths.isSameOrInside(it, root) }) invalidate(path)
    }

    @Synchronized
    fun trim() {
        while (ready.isNotEmpty()) remove(ready.keys.first())
    }
}

/** Передаёт отмену Android во время блокирующего вызова. Выполнять на Dispatchers.IO. */
internal suspend fun <T> cancellableRead(cancel: () -> Unit, read: () -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        if (continuation.isActive) continuation.resumeWith(runCatching(read))
    }
