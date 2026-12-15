package app.glassfm.core.network.discovery

import java.io.IOException
import java.net.InetSocketAddress
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel

/**
 * Открытые порты: неблокирующие подключения (NIO) окном по [window] штук, на каждое не больше
 * [timeoutMs] — один поток держит сотни попыток сразу. Адресов без устройства в сети большинство,
 * они молчат до таймаута; закрытый порт живого устройства отвечает отказом сразу.
 *
 * [onOpen] вызывается в потоке сканирования — тяжёлое из него не делать. [denied] — система
 * запретила подключение (EPERM/EACCES: нет разрешения на локальную сеть).
 */
internal fun scanPorts(
    targets: List<InetSocketAddress>,
    timeoutMs: Long,
    window: Int,
    isActive: () -> Boolean,
    onProgress: (done: Int) -> Unit,
    denied: () -> Unit,
    onOpen: (InetSocketAddress) -> Unit,
) {
    val pending = ArrayDeque(targets)
    val deadlines = HashMap<SelectionKey, Long>()
    var done = 0

    fun refused(e: IOException) {
        val text = e.message.orEmpty()
        if ("EPERM" in text || "EACCES" in text || "not permitted" in text) denied()
    }

    Selector.open().use { selector ->
        fun fill() {
            while (deadlines.size < window && pending.isNotEmpty()) {
                val address = pending.removeFirst()
                val channel = SocketChannel.open()
                try {
                    channel.configureBlocking(false)
                    if (channel.connect(address)) {
                        channel.close()
                        done++
                        onOpen(address)
                    } else {
                        deadlines[channel.register(selector, SelectionKey.OP_CONNECT, address)] = System.nanoTime() / 1_000_000 + timeoutMs
                    }
                } catch (e: IOException) {
                    // Нет маршрута, сеть недоступна, запрет системы — сразу, без ожидания.
                    refused(e)
                    runCatching { channel.close() }
                    done++
                }
            }
        }

        try {
            fill()
            while (deadlines.isNotEmpty() && isActive()) {
                val now = System.nanoTime() / 1_000_000
                selector.select((deadlines.values.min() - now).coerceIn(1, timeoutMs))
                val ready = selector.selectedKeys().toList()
                selector.selectedKeys().clear()
                for (key in ready) {
                    val channel = key.channel() as SocketChannel
                    val open = try {
                        channel.finishConnect()
                    } catch (e: IOException) {
                        refused(e)
                        false
                    }
                    deadlines.remove(key)
                    key.cancel()
                    runCatching { channel.close() }
                    done++
                    if (open) onOpen(key.attachment() as InetSocketAddress)
                }
                val t = System.nanoTime() / 1_000_000
                val expired = deadlines.filterValues { it <= t }.keys
                for (key in expired) {
                    deadlines.remove(key)
                    key.cancel()
                    runCatching { key.channel().close() }
                    done++
                }
                onProgress(done)
                fill()
            }
        } finally {
            deadlines.keys.forEach { runCatching { it.channel().close() } }
        }
    }
}
