package app.glassfm.debug

import app.glassfm.core.model.DiscoveryEvent
import app.glassfm.core.model.FoundServer
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.network.NetworkFileSystems
import app.glassfm.core.network.discovery.LanDiscovery
import app.glassfm.core.network.discovery.LocalNetwork
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import java.nio.file.Files

/**
 * «Найти в сети» тем же кодом, что в приложении: какие серверы видны из сети телефона (proot
 * делит сеть с Android), что на них отвечает и как они названы. С --shares — ещё и общие
 * папки SMB (гостем или с --user/--password).
 */
object Lan {
    fun run(report: Report, args: Args) {
        val networks = LocalNetwork.detect()
        val network = args.str("subnet")?.let(::manual)
            ?: args.str("interface")?.let { name -> networks.firstOrNull { it.interfaceName == name } }
            ?: networks.firstOrNull()
        report.check("lan.scan", "Поиск серверов в локальной сети") { c ->
            c.details["networks"] = networks.map { "${it.interfaceName} ${it.address.hostAddress}/${it.prefix}" }
            if (network == null) {
                c.warn("NET-006", "Нет локальной сети (Wi-Fi, Ethernet, точка доступа)", "Подключитесь к Wi-Fi; мобильная сеть не ищется")
                return@check
            }
            c.details["subnet"] = network.subnet
            Out.line("Сеть ${network.interfaceName}: ${network.subnet}, свой адрес ${network.address.hostAddress}")
            val found = LinkedHashMap<String, FoundServer>()
            val t0 = System.nanoTime()
            try {
                runBlocking {
                    LanDiscovery().scan(network).collect { e ->
                        if (e is DiscoveryEvent.Found) found[e.server.address] = e.server
                    }
                }
            } catch (e: Exception) {
                c.error("NET-001", e.message ?: e.javaClass.simpleName)
                return@check
            }
            val ms = (System.nanoTime() - t0) / 1_000_000
            c.details["scan_ms"] = ms
            c.details["found"] = found.size
            if (found.isEmpty()) c.info("NET-007", "Серверов не найдено", "Включены ли общие папки, SSH или FTP на компьютерах сети?")
            report.data = found.values.map { s ->
                mapOf(
                    "address" to s.address, "name" to s.name, "self" to s.isSelf,
                    "services" to s.services.map { mapOf("protocol" to it.protocol.name, "port" to it.port, "detail" to it.detail, "path" to it.path) },
                )
            }
            for (s in found.values.sortedBy { it.address.split('.').map(String::toInt).fold(0L) { a, b -> a * 256 + b } }) {
                val what = s.services.joinToString(" · ") { it.label + (it.detail?.let { d -> " ($d)" } ?: "") }
                Out.line("  ${s.address.padEnd(15)}  ${s.title.take(24).padEnd(24)}  $what")
            }
            Out.line("Проверено за $ms мс")
            if (args.has("shares")) shares(c, found.values, args)
        }
    }

    /** «192.168.1.0/24», «127.0.0.1/32» — проверить и такую сеть (свой телефон, другая подсеть). */
    private fun manual(text: String): LocalNetwork {
        val ip = runCatching { java.net.InetAddress.getByName(text.substringBefore('/')) as java.net.Inet4Address }.getOrNull()
            ?: throw UsageError("--subnet: адрес IPv4 с маской, например 192.168.1.0/24")
        return LocalNetwork("manual", ip, text.substringAfter('/', "24").toIntOrNull() ?: 24)
    }

    private fun shares(c: Check, servers: Collection<FoundServer>, args: Args) {
        val known = Files.createTempFile("glassfm-known", ".txt").toFile()
        try {
            val net = NetworkFileSystems({ emptyList() }, known)
            for (s in servers) {
                val smb = s.services.firstOrNull { it.protocol == Protocol.SMB } ?: continue
                val server = RemoteServer("lan", Protocol.SMB, s.address, smb.port, args.str("user").orEmpty(), args.str("password").orEmpty())
                try {
                    val list = net.smbShares(server)
                    Out.line("  \\\\${s.title}: " + list.joinToString(", ") { it.name }.ifEmpty { "(нет общих папок)" })
                    c.details["shares ${s.address}"] = list.map { it.name }
                } catch (e: Exception) {
                    c.info("NET-008", "\\\\${s.title}: ${e.message}", "Гостю список могут не показывать — укажите --user и --password")
                }
            }
        } finally {
            known.delete()
        }
    }
}
