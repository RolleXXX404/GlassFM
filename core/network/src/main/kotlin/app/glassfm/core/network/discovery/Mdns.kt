package app.glassfm.core.network.discovery

import app.glassfm.core.model.FoundService
import app.glassfm.core.model.Protocol
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.io.Closeable
import java.net.DatagramPacket
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Службы DNS-SD, которые ищем, и во что они превращаются. */
internal val MDNS_SERVICES: Map<String, Protocol> = linkedMapOf(
    "_smb._tcp.local" to Protocol.SMB,
    "_sftp-ssh._tcp.local" to Protocol.SFTP,
    "_ssh._tcp.local" to Protocol.SFTP,
    "_ftp._tcp.local" to Protocol.FTP,
    "_webdav._tcp.local" to Protocol.WEBDAV,
    "_webdavs._tcp.local" to Protocol.WEBDAVS,
)

internal val MDNS_GROUP = InetSocketAddress("224.0.0.251", 5353)

/** Что узнали из mDNS об адресе: имя (экземпляра службы или хоста) и, может быть, службу. */
internal data class MdnsFinding(val address: String, val name: String?, val fromInstance: Boolean, val service: FoundService?)

/**
 * mDNS «по-старому» (legacy unicast, RFC 6762 §6.7): запрос уходит в группу 224.0.0.251:5353,
 * но с обычного порта — и ответчики (Avahi, Bonjour, Windows) отвечают прямо нам. Принимать
 * групповую рассылку не нужно, а значит, не нужна и блокировка MulticastLock Wi-Fi.
 *
 * Ответ на «какие есть _smb._tcp» обычно сразу несёт PTR, SRV и A; если чего-то нет —
 * досылается отдельный вопрос (по разу на имя).
 */
internal class MdnsSession(private val target: InetSocketAddress, iface: NetworkInterface?) : Closeable {
    private val socket = MulticastSocket(0).apply {
        soTimeout = 250
        timeToLive = 255
        if (iface != null) runCatching { networkInterface = iface }
    }
    private val ids = AtomicInteger(0x4700)
    private val asked = ConcurrentHashMap.newKeySet<String>()
    private val emitted = ConcurrentHashMap.newKeySet<String>()

    // Собранное из всех ответов (имена DNS — без учёта регистра).
    private val instances = ConcurrentHashMap<String, Pair<String, String>>() // экземпляр → (как написан, тип службы)
    private val srv = ConcurrentHashMap<String, SrvRecord>()
    private val txt = ConcurrentHashMap<String, List<String>>()
    private val hosts = ConcurrentHashMap<String, String>() // имя хоста → IPv4
    private val sources = ConcurrentHashMap<String, String>() // экземпляр → кто прислал SRV

    fun browse() = send(MDNS_SERVICES.keys.map { it to Dns.PTR })

    /** Имя по адресу: PTR для d.c.b.a.in-addr.arpa — отвечает тот, чей это адрес. */
    fun reverse(ip: String) = send(listOf(ip.split('.').reversed().joinToString(".") + ".in-addr.arpa" to Dns.PTR))

    private fun send(questions: List<Pair<String, Int>>) {
        val data = Dns.query(ids.incrementAndGet() and 0xFFFF, questions)
        runCatching { socket.send(DatagramPacket(data, data.size, target)) }
    }

    private fun askOnce(name: String, type: Int) {
        if (asked.add("$type:$name")) send(listOf(name to type))
    }

    /** Принимать ответы, пока корутина жива; находки — в [onFinding] (каждая по разу). */
    suspend fun listen(onFinding: suspend (MdnsFinding) -> Unit) {
        val buf = ByteArray(9000)
        while (currentCoroutineContext().isActive) {
            val packet = DatagramPacket(buf, buf.size)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: SocketException) {
                return // сокет закрыт
            }
            val message = Dns.parse(buf, packet.length) ?: continue
            if (!message.isResponse) continue
            for (f in absorb(message, packet.address.hostAddress)) onFinding(f)
        }
    }

    private fun absorb(message: DnsMessage, from: String): List<MdnsFinding> {
        val out = ArrayList<MdnsFinding>()
        for (r in message.records) {
            val name = r.name.lowercase()
            when (r) {
                is PtrRecord -> when {
                    name in MDNS_SERVICES -> instances[r.target.lowercase()] = r.target to name
                    name.endsWith(".in-addr.arpa") -> {
                        val ip = name.removeSuffix(".in-addr.arpa").split('.').reversed().joinToString(".")
                        val host = label(r.target)
                        if (ip.count { it == '.' } == 3 && host.isNotEmpty() && emitted.add("host:$ip")) {
                            out += MdnsFinding(ip, host, fromInstance = false, service = null)
                        }
                    }
                }
                is SrvRecord -> {
                    srv[name] = r
                    sources.putIfAbsent(name, from)
                }
                is ARecord -> hosts[name] = r.address
                is TxtRecord -> txt[name] = r.entries
            }
        }
        for ((instance, entry) in instances) {
            val (written, type) = entry
            val s = srv[instance]
            if (s == null) {
                askOnce(instance, Dns.SRV)
                continue
            }
            // Адрес — из записи A; нет её — спросить, а пока считать адресом того, кто ответил.
            val ip = hosts[s.target.lowercase()] ?: run {
                askOnce(s.target, Dns.A)
                sources[instance]
            } ?: continue
            if (!emitted.add("$instance@$ip:${s.port}")) continue
            val protocol = MDNS_SERVICES.getValue(type)
            val path = txt[instance].orEmpty().firstOrNull { it.startsWith("path=", ignoreCase = true) }
                ?.substringAfter('=')?.trim('/').orEmpty()
            out += MdnsFinding(
                address = ip,
                // «DiskStation._smb._tcp.local» → «DiskStation» (точка внутри имени экранирована «\.»).
                name = written.take((written.length - type.length - 1).coerceAtLeast(0)).replace("\\.", ".").ifEmpty { null } ?: label(s.target),
                fromInstance = true,
                service = FoundService(protocol, s.port, path = path),
            )
        }
        return out
    }

    /** «DiskStation.local» → «DiskStation». */
    private fun label(host: String) = host.removeSuffix(".").removeSuffix(".local")

    override fun close() = socket.close()
}
