package app.glassfm.core.network.discovery

import app.glassfm.core.model.DiscoveryEvent
import app.glassfm.core.model.FoundServer
import app.glassfm.core.model.FoundService
import app.glassfm.core.model.Protocol
import app.glassfm.core.network.TestDavServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Поиск в сети на localhost: настоящие TCP-серверы с правдоподобными приветствиями,
 * WebDAV — тестовый сервер, mDNS и NetBIOS — поддельные ответчики на UDP.
 */
class LanDiscoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val closeables = ArrayList<Closeable>()

    @After
    fun tearDown() = closeables.forEach { runCatching { it.close() } }

    private val loopback = LocalNetwork("lo", InetAddress.getByName("127.0.0.1") as Inet4Address, 32)

    /** Соединение тестового сервера: один читатель на всё соединение (буфер не теряет строк). */
    private class Conn(val socket: Socket) {
        private val reader = socket.getInputStream().bufferedReader()
        fun say(text: String) = socket.getOutputStream().apply { write(text.toByteArray()); flush() }
        fun line(): String? = reader.readLine()
    }

    /** TCP-сервер, который каждому подключившемуся отвечает по сценарию [talk]. */
    private fun tcp(talk: (Conn) -> Unit): Int {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        closeables += server
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { s.use { runCatching { talk(Conn(it)) } } }
            }
        }
        return server.localPort
    }

    private fun udp(reply: (DatagramPacket) -> ByteArray?): Int {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        closeables += socket
        thread(isDaemon = true) {
            val buf = ByteArray(2048)
            while (!socket.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                runCatching { socket.receive(p) }.getOrNull() ?: break
                reply(p)?.let { socket.send(DatagramPacket(it, it.size, p.socketAddress)) }
            }
        }
        return socket.localPort
    }

    private class Bytes {
        val out = ByteArrayOutputStream()
        val size get() = out.size()
        fun u8(v: Int) = apply { out.write(v and 0xFF) }
        fun u16(v: Int) = apply { u8(v ushr 8).u8(v) }
        fun u32(v: Long) = apply { u16((v ushr 16).toInt()).u16(v.toInt()) }
        fun label(s: String) = apply { s.toByteArray().let { u8(it.size); out.write(it) } }
        fun raw(b: ByteArray) = apply { out.write(b) }
        fun bytes(): ByteArray = out.toByteArray()
    }

    /** Ответчик mDNS: «_smb._tcp — Домашний NAS на 127.0.0.1:[smbPort]», и имя хоста по адресу. */
    private fun mdnsResponder(smbPort: Int): Int = udp { p ->
        val q = Dns.parse(p.data, p.length) ?: return@udp null
        val id = (p.data[0].toInt() and 0xFF shl 8) or (p.data[1].toInt() and 0xFF)
        when {
            q.questions.any { it.first == "_smb._tcp.local" } -> {
                val b = Bytes().u16(id).u16(0x8400).u16(0).u16(1).u16(0).u16(2)
                b.label("_smb").label("_tcp").label("local").u8(0).u16(12).u16(1).u32(10)
                val inst = Bytes().label("Домашний NAS").bytes()
                b.u16(inst.size + 2)
                val instance = b.size
                b.raw(inst).u16(0xC00C)
                b.u16(0xC000 or instance).u16(33).u16(0x8001).u32(10)
                val target = Bytes().label("nas-home").bytes()
                b.u16(6 + target.size + 2).u16(0).u16(0).u16(smbPort)
                val host = b.size
                b.raw(target).u16(0xC000 or 22)
                b.u16(0xC000 or host).u16(1).u16(0x8001).u32(10).u16(4).u8(127).u8(0).u8(0).u8(1)
                b.bytes()
            }
            q.questions.any { it.first == "1.0.0.127.in-addr.arpa" } -> {
                val b = Bytes().u16(id).u16(0x8400).u16(0).u16(1).u16(0).u16(0)
                b.label("1").label("0").label("0").label("127").label("in-addr").label("arpa").u8(0).u16(12).u16(1).u32(10)
                val target = Bytes().label("nas-home").label("local").u8(0).bytes()
                b.u16(target.size).raw(target).bytes()
            }
            else -> null
        }
    }

    /** Ответчик NetBIOS: имя NAS-HOME в группе WORKGROUP. */
    private fun netbiosResponder(): Int = udp { p ->
        val id = (p.data[0].toInt() and 0xFF shl 8) or (p.data[1].toInt() and 0xFF)
        val b = Bytes().u16(id).u16(0x8400).u16(0).u16(1).u16(0).u16(0)
        b.u8(0x20).raw(("CK" + "A".repeat(30)).toByteArray()).u8(0).u16(0x21).u16(1).u32(0).u16(1 + 2 * 18 + 6).u8(2)
        b.raw("NAS-HOME       ".toByteArray()).u8(0).u16(0x0400)
        b.raw("WORKGROUP      ".toByteArray()).u8(0).u16(0x8400)
        b.raw(ByteArray(6)).bytes()
    }

    private fun closedPort() = ServerSocket(0).use { it.localPort }

    private fun discover(ports: Map<Int, LanDiscovery.Probe>, mdns: Int = closedPort(), netbios: Int = closedPort()): Pair<FoundServer?, List<Float>> = runBlocking {
        val events = LanDiscovery(
            ports = ports,
            connectTimeoutMs = 300,
            probeTimeoutMs = 1500,
            window = 8,
            mdnsTarget = InetSocketAddress("127.0.0.1", mdns),
            netbiosPort = netbios,
            reverseDns = false,
            mdnsWindowMs = 1500,
        ).scan(loopback).toList()
        val last = events.filterIsInstance<DiscoveryEvent.Found>().lastOrNull()?.server
        last to events.filterIsInstance<DiscoveryEvent.Progress>().map { it.fraction }
    }

    @Test
    fun `servers are found, recognised and named`() {
        val ssh = tcp { it.say("SSH-2.0-OpenSSH_9.6p1 Debian-3\r\n"); Thread.sleep(200) }
        val ftp = tcp { s ->
            s.say("220-Добро пожаловать\r\n220 (vsFTPd 3.0.5)\r\n")
            if (s.line() == "AUTH TLS") s.say("234 Proceed with negotiation.\r\n")
        }
        val smb = tcp { Thread.sleep(100) }
        val dav = TestDavServer(tmp.newFolder("dav"), "me", "secret").also { closeables += it }.port
        val (server, progress) = discover(
            mapOf(smb to LanDiscovery.Probe.SMB, ssh to LanDiscovery.Probe.SSH, ftp to LanDiscovery.Probe.FTP, dav to LanDiscovery.Probe.HTTP),
            mdns = mdnsResponder(smb),
            netbios = netbiosResponder(),
        )
        server!!
        assertEquals("127.0.0.1", server.address)
        assertTrue("свой адрес помечен", server.isSelf)
        assertEquals("имя экземпляра mDNS важнее NetBIOS и имени хоста", "Домашний NAS", server.name)
        assertEquals(
            listOf(
                FoundService(Protocol.SMB, smb),
                FoundService(Protocol.SFTP, ssh, "OpenSSH 9.6p1"),
                FoundService(Protocol.WEBDAV, dav, "TestDav/1.0"),
                FoundService(Protocol.FTPS, ftp, "vsFTPd 3.0.5"),
            ),
            server.services,
        )
        assertEquals(1f, progress.last())
    }

    @Test
    fun `names come from netbios when there is no mdns`() {
        val smb = tcp { Thread.sleep(100) }
        val (server, _) = discover(mapOf(smb to LanDiscovery.Probe.SMB), netbios = netbiosResponder())
        assertEquals("NAS-HOME", server!!.name)
    }

    @Test
    fun `nextcloud is recognised and opens the files folder`() {
        val web = tcp { s ->
            val request = s.line().orEmpty()
            while (s.line().orEmpty().isNotEmpty()) Unit
            if (request.startsWith("GET /status.php")) {
                val body = """{"installed":true,"maintenance":false,"version":"30.0.1.2","productname":"Nextcloud"}"""
                s.say("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body")
            } else {
                s.say("HTTP/1.1 200 OK\r\nServer: nginx\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            }
        }
        val router = tcp { s ->
            while (s.line().orEmpty().isNotEmpty()) Unit
            s.say("HTTP/1.1 200 OK\r\nServer: RouterOS\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
        }
        val (server, _) = discover(mapOf(web to LanDiscovery.Probe.HTTP, router to LanDiscovery.Probe.HTTP))
        assertEquals(
            "веб-интерфейс роутера — не WebDAV",
            listOf(FoundService(Protocol.WEBDAV, web, "Nextcloud", path = "remote.php/dav/files/")),
            server!!.services,
        )
    }

    @Test
    fun `silent network ends with full progress and nothing found`() {
        val started = System.currentTimeMillis()
        val (server, progress) = discover(mapOf(closedPort() to LanDiscovery.Probe.SMB, closedPort() to LanDiscovery.Probe.SSH))
        assertEquals(null, server)
        assertEquals(1f, progress.last())
        assertTrue("не дольше окна mDNS с запасом", System.currentTimeMillis() - started < 5_000)
    }
}
