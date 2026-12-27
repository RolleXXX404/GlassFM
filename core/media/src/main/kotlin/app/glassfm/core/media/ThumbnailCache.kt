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

/** На Android TV с малым объёмом ОЗУ оставляем больше памяти декодеру и интерфейсу. */
internal class ThumbnailBudget(heapBytes: Long, val lowRam: Boolean) {
    val bytes = if (lowRam) minOf(heapBytes / 16, 8L shl 20) else heapBytes / 8
    val entries = if (lowRam) 1024 else 2048
    val parallelism = if (lowRam) 2 else 4
}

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
    private var generation = 0L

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
                val started = synchronized(this@ThumbnailCache) { generation }
                val result = slot.readers.withLock {
                    if (slot.revision.value != version) return@withLock null
                    cached(key) ?: run {
                        val value = decode()
                        currentCoroutineContext().ensureActive()
                        val entry = Entry(value, value?.let(sizeOf)?.coerceAtLeast(1L) ?: 0L, nowMs())
                        synchronized(this@ThumbnailCache) {
                            if (generation == started && slot.revision.value == version && entry.weight <= maxBytes) {
                                put(key, slot, entry)
                            }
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
        evictTo(maxBytes, maxEntries)
    }

    private fun remove(key: ThumbnailKey) {
        forget(key, ready.remove(key) ?: return)
    }

    private fun evictTo(limit: Long, count: Int) {
        if (bytes <= limit && ready.size <= count) return
        val iterator = ready.entries.iterator()
        while (bytes > limit || ready.size > count) {
            val (key, entry) = iterator.next()
            iterator.remove()
            forget(key, entry)
        }
    }

    private fun forget(key: ThumbnailKey, entry: Entry<T>) {
        bytes -= entry.weight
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

    /** Видимый снимок остаётся у подписчика. Сброс не запускает повторные чтения
     * и не позволяет уже начатой загрузке немедленно заполнить кэш заново. */
    @Synchronized
    fun trim(keepRecent: Boolean = false) {
        generation++
        if (keepRecent) evictTo(maxBytes / 2, maxEntries / 2) else evictTo(0, 0)
    }
}

/** Передаёт отмену Android во время блокирующего вызова. Выполнять на Dispatchers.IO. */
internal suspend fun <T> cancellableRead(cancel: () -> Unit, read: () -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        if (continuation.isActive) continuation.resumeWith(runCatching(read))
    }
