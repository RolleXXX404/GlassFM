package app.glassfm.feature.viewer

/**
 * Владение звуковым фокусом. Действия и ответы идут в основном потоке.
 * Android может доставить потерю фокуса после освобождения предыдущего запроса.
 */
internal class PlaybackFocus<T : Any>(
    private val acquire: (onLoss: () -> Unit) -> T?,
    private val release: (T) -> Unit,
) {
    private var current: T? = null
    private var generation = 0L

    fun request(pause: () -> Unit): Boolean {
        if (current != null) return true
        val owner = ++generation
        val granted = try {
            acquire {
                if (owner == generation) {
                    abandon()
                    pause()
                }
            }
        } catch (_: RuntimeException) {
            null
        }
        if (granted == null) {
            if (owner == generation) generation++
            return false
        }
        if (owner != generation) {
            // Отказ пришёл синхронно во время выдачи фокуса.
            releaseSafely(granted)
            return false
        }
        current = granted
        return true
    }

    fun abandon() {
        generation++
        val previous = current ?: return
        current = null
        releaseSafely(previous)
    }

    private fun releaseSafely(request: T) {
        try {
            release(request)
        } catch (_: RuntimeException) {
            // Система уже могла отозвать запрос. Его обработчик всё равно больше не действует.
        }
    }
}
