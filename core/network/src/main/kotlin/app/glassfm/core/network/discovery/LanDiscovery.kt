package app.glassfm.core.network.discovery

import app.glassfm.core.model.DiscoveryEvent
import app.glassfm.core.model.FoundServer
import app.glassfm.core.model.FoundService
import app.glassfm.core.model.Protocol
import app.glassfm.core.network.NetError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * «Найти в сети»: серверы SMB, SFTP, FTP и WebDAV в локальной сети телефона. Сразу три пути:
 *  - mDNS/DNS-SD — серверы, которые объявляют себя сами (NAS, Mac, Linux с Avahi), с именами;
 *  - перебор портов подсети — все остальные (Windows, роутеры, Termux на этом же телефоне);
 *  - имена найденных — из NetBIOS (Windows, Samba), mDNS и обратного DNS роутера.
 * Находки приходят по мере появления; тот же адрес — снова, когда о нём узнали больше.
 */
class LanDiscovery(
    private val ports: Map<Int, Probe> = DEFAULT_PORTS,
    private val connectTimeoutMs: Long = 600,
    private val probeTimeoutMs: Int = 1500,
    private val window: Int = 256,
    private val mdnsTarget: InetSocketAddress = MDNS_GROUP,
    private val netbiosPort: Int = 137,
    private val reverseDns: Boolean = true,
    /** Сколько ждать ответов mDNS, даже если перебор портов кончился раньше. */
    private val mdnsWindowMs: Long = 2500,
) {
    /** Как узнать, что за служба на порту. */
    enum class Probe { SMB, SSH, FTP, HTTP, HTTPS }

    fun scan(network: LocalNetwork): Flow<DiscoveryEvent> = channelFlow {
        val started = System.currentTimeMillis()
        val self = network.address.hostAddress
        val hosts = HashMap<String, Host>()
        val lock = Mutex()

        suspend fun update(ip: String, change: (Host) -> Unit) {
            val snapshot = lock.withLock { hosts.getOrPut(ip) { Host(ip, ip == self) }.also(change).snapshot() }
            // Без служб адрес неинтересен: телефон или телевизор, к которому не подключиться.
            if (snapshot.services.isNotEmpty()) send(DiscoveryEvent.Found(snapshot))
        }

        val mdns = runCatching { MdnsSession(mdnsTarget, runCatching { NetworkInterface.getByName(network.interfaceName) }.getOrNull()) }.getOrNull()
        val listener = mdns?.let { m ->
            launch(Dispatchers.IO) {
                m.listen { f ->
                    update(f.address) { h ->
                        h.name(f.name, if (f.fromInstance) RANK_INSTANCE else RANK_MDNS_HOST)
                        f.service?.let(h::add)
                    }
                }
            }
        }
        mdns?.browse()
        // Ответ на групповой запрос теряется чаще обычного — повторить.
        val again = launch {
            delay(1000)
            mdns?.browse()
        }

        val work = SupervisorJob(coroutineContext[kotlinx.coroutines.Job])
        val probes = CoroutineScope(coroutineContext + work + Dispatchers.IO)
        val gate = Semaphore(32)
        val named = ConcurrentHashMap.newKeySet<String>()
        val targets = network.hosts().flatMap { h -> ports.keys.map { InetSocketAddress(h, it) } }
        var denied = false
        var reported = -1
        runInterruptible(Dispatchers.IO) {
            scanPorts(
                targets, connectTimeoutMs, window,
                isActive = { probes.isActive },
                onProgress = { done ->
                    val percent = done * 100 / targets.size.coerceAtLeast(1)
                    if (percent != reported) {
                        reported = percent
                        trySend(DiscoveryEvent.Progress(percent / 100f))
                    }
                },
                denied = { denied = true },
            ) { address ->
                val ip = address.address.hostAddress
                probes.launch { gate.withPermit { identify(address)?.let { s -> update(ip) { it.add(s) } } } }
                if (named.add(ip)) {
                    mdns?.reverse(ip)
                    probes.launch { gate.withPermit { NetBios.query(InetSocketAddress(address.address, netbiosPort), 800) }?.let { n -> update(ip) { it.name(n.name, RANK_NETBIOS) } } }
                    if (reverseDns) probes.launch { reverseName(ip)?.let { n -> update(ip) { it.name(n, RANK_DNS) } } }
                }
            }
        }
        try {
            work.complete()
            work.join()
            delay((mdnsWindowMs - (System.currentTimeMillis() - started)).coerceAtLeast(0))
            again.cancel()
            listener?.cancel()
            mdns?.close()
            val anything = lock.withLock { hosts.values.any { it.services.isNotEmpty() } }
            if (denied && !anything) {
                throw NetError("Нет доступа к локальной сети — разрешите Glass FM «Устройства поблизости»: Настройки → Приложения → Glass FM → Разрешения")
            }
        } finally {
            again.cancel()
            listener?.cancel()
            mdns?.close()
        }
    }.flowOn(Dispatchers.IO)

    private fun identify(address: InetSocketAddress): FoundService? {
        val port = address.port
        return when (ports[port]) {
            Probe.SMB -> FoundService(Protocol.SMB, port)
            Probe.SSH -> Probes.ssh(address, probeTimeoutMs)?.let { FoundService(Protocol.SFTP, port, it.ifEmpty { null }) }
            Probe.FTP -> Probes.ftp(address, probeTimeoutMs)?.let { (tls, detail) -> FoundService(if (tls) Protocol.FTPS else Protocol.FTP, port, detail) }
            Probe.HTTP -> web(address, tls = false)
            Probe.HTTPS -> web(address, tls = true)
            null -> null
        }
    }

    private fun web(address: InetSocketAddress, tls: Boolean): FoundService? {
        val protocol = if (tls) Protocol.WEBDAVS else Protocol.WEBDAV
        val port = address.port
        val r = Probes.http(address, tls, probeTimeoutMs) ?: return null
        val server = r.server?.substringBefore(' ')?.take(30)
        return when {
            r.dav -> FoundService(protocol, port, server)
            r.nextcloud != null -> FoundService(protocol, port, r.nextcloud, path = "remote.php/dav/files/")
            // Порты WebDAV Server у Synology DSM; веб-интерфейсы роутеров на них не живут.
            port in SYNOLOGY_PORTS -> FoundService(protocol, port, if (r.tlsRejected) "самоподписанный" else server)
            else -> null
        }
    }

    /** Имя из обратного DNS роутера («nas.lan» → «nas»); поиск по адресу бывает долгим — не ждём. */
    private suspend fun reverseName(ip: String): String? {
        val result = CompletableDeferred<String?>()
        thread(isDaemon = true, name = "glassfm-rdns") {
            result.complete(runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrNull())
        }
        return withTimeoutOrNull(2500) { result.await() }
            ?.takeIf { it != ip && !it.first().isDigit() }
            ?.substringBefore('.')
            ?.takeIf { it.isNotBlank() && !it.equals("localhost", ignoreCase = true) }
    }

    /** Что известно об адресе. Имя — из самого надёжного источника. */
    private class Host(val address: String, val self: Boolean) {
        private var name: String? = null
        private var rank = -1
        val services = LinkedHashMap<Int, FoundService>()

        fun name(value: String?, from: Int) {
            if (!value.isNullOrBlank() && from > rank) {
                name = value
                rank = from
            }
        }

        fun add(s: FoundService) {
            val old = services[s.port]
            services[s.port] = if (old == null) {
                s
            } else {
                old.copy(
                    // mDNS и проба порта говорят об одном: защищённый вариант точнее.
                    protocol = if (SECURE[old.protocol] == s.protocol) s.protocol else old.protocol,
                    detail = old.detail ?: s.detail,
                    path = old.path.ifEmpty { s.path },
                )
            }
        }

        fun snapshot() = FoundServer(address, name, services.values.sortedBy { ORDER.indexOf(it.protocol) }, self)
    }

    companion object {
        val DEFAULT_PORTS: Map<Int, Probe> = linkedMapOf(
            445 to Probe.SMB,
            22 to Probe.SSH, 2222 to Probe.SSH, 8022 to Probe.SSH, // 8022 — Termux
            21 to Probe.FTP,
            80 to Probe.HTTP, 8080 to Probe.HTTP, 5005 to Probe.HTTP,
            443 to Probe.HTTPS, 5006 to Probe.HTTPS, 8443 to Probe.HTTPS,
        )
        private val SYNOLOGY_PORTS = setOf(5005, 5006)
        private val SECURE = mapOf(Protocol.FTP to Protocol.FTPS, Protocol.WEBDAV to Protocol.WEBDAVS)
        private val ORDER = listOf(Protocol.SMB, Protocol.SFTP, Protocol.WEBDAVS, Protocol.WEBDAV, Protocol.FTPS, Protocol.FTP)
        private const val RANK_DNS = 1
        private const val RANK_NETBIOS = 2
        private const val RANK_MDNS_HOST = 3
        private const val RANK_INSTANCE = 4
    }
}
