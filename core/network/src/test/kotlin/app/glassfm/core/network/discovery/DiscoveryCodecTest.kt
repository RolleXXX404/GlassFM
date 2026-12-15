package app.glassfm.core.network.discovery

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Inet4Address

/** Пакеты собираются здесь вручную, по RFC, — не тем же кодом, что разбирает. */
class DiscoveryCodecTest {
    private class Bytes {
        val out = ByteArrayOutputStream()
        val size get() = out.size()
        fun u8(v: Int) = apply { out.write(v and 0xFF) }
        fun u16(v: Int) = apply { u8(v ushr 8).u8(v) }
        fun u32(v: Long) = apply { u16((v ushr 16).toInt()).u16(v.toInt()) }
        fun label(s: String) = apply { s.toByteArray().let { u8(it.size); out.write(it) } }
        fun ptr(offset: Int) = u16(0xC000 or offset)
        fun raw(b: ByteArray) = apply { out.write(b) }
        fun bytes(): ByteArray = out.toByteArray()
    }

    @Test
    fun `dns query carries the questions in wire format`() {
        val q = Dns.query(0x1234, listOf("_smb._tcp.local" to Dns.PTR))
        val expected = Bytes().u16(0x1234).u16(0).u16(1).u16(0).u16(0).u16(0)
            .label("_smb").label("_tcp").label("local").u8(0).u16(12).u16(1).bytes()
        assertArrayEquals(expected, q)
    }

    @Test
    fun `dns-sd answer with compressed names is understood`() {
        // Вопрос повторён в ответе (так отвечают на запрос не с порта 5353) — его имя и сжимается.
        val b = Bytes().u16(7).u16(0x8400).u16(1).u16(1).u16(0).u16(2)
        val service = b.size
        b.label("_smb").label("_tcp").label("local").u8(0).u16(12).u16(1)
        // PTR: тип службы → экземпляр «Домашний NAS» + ссылка на «_smb._tcp.local».
        val ptrName = b.size
        b.ptr(service).u16(12).u16(1).u32(120)
        val instanceRdata = Bytes().label("Домашний NAS").bytes()
        b.u16(instanceRdata.size + 2)
        val instance = b.size
        b.raw(instanceRdata).ptr(service)
        // SRV экземпляра: порт 445, хост nas-home.local («local» — ссылкой).
        b.ptr(instance).u16(33).u16(0x8001).u32(120)
        val target = Bytes().label("nas-home").bytes()
        b.u16(6 + target.size + 2).u16(0).u16(0).u16(445)
        val host = b.size
        b.raw(target).ptr(service + 10)
        // A хоста.
        b.ptr(host).u16(1).u16(0x8001).u32(120).u16(4).u8(192).u8(168).u8(1).u8(20)
        assertTrue(ptrName > 0)

        val m = Dns.parse(b.bytes())!!
        assertTrue(m.isResponse)
        assertEquals(
            listOf(
                PtrRecord("_smb._tcp.local", "Домашний NAS._smb._tcp.local"),
                SrvRecord("Домашний NAS._smb._tcp.local", "nas-home.local", 445),
                ARecord("nas-home.local", "192.168.1.20"),
            ),
            m.records,
        )
    }

    @Test
    fun `txt entries and unknown records are handled`() {
        val b = Bytes().u16(1).u16(0x8400).u16(0).u16(2).u16(0).u16(0)
        b.label("x").u8(0).u16(16).u16(1).u32(1)
        val txt = Bytes().label("path=/dav").label("u=me").bytes()
        b.u16(txt.size).raw(txt)
        b.label("x").u8(0).u16(28).u16(1).u32(1).u16(16).raw(ByteArray(16)) // AAAA — пропускается
        assertEquals(listOf(TxtRecord("x", listOf("path=/dav", "u=me"))), Dns.parse(b.bytes())!!.records)
    }

    @Test
    fun `broken packets are rejected instead of crashing`() {
        // Петля ссылок сжатия.
        val loop = Bytes().u16(1).u16(0x8400).u16(0).u16(1).u16(0).u16(0).ptr(12).u16(12).u16(1).u32(1).u16(0).bytes()
        assertNull(Dns.parse(loop))
        // Обрезанный.
        assertNull(Dns.parse(Dns.query(1, listOf("a.local" to Dns.A)).copyOf(15)))
        // Длина данных за концом пакета.
        val over = Bytes().u16(1).u16(0x8400).u16(0).u16(1).u16(0).u16(0).label("a").u8(0).u16(1).u16(1).u32(1).u16(400).bytes()
        assertNull(Dns.parse(over))
        // Мусор.
        repeat(200) { seed -> Dns.parse(kotlin.random.Random(seed).nextBytes(60)) }
    }

    @Test
    fun `netbios status request asks for all names`() {
        val r = NetBios.request(0x0102)
        assertEquals(50, r.size)
        assertEquals(0x20, r[12].toInt())
        assertEquals("CK" + "A".repeat(30), String(r, 13, 32, Charsets.US_ASCII))
        assertEquals(0x21, r[47].toInt())
    }

    private fun netbiosReply(id: Int, names: List<Triple<ByteArray, Int, Int>>): ByteArray {
        val b = Bytes().u16(id).u16(0x8400).u16(0).u16(1).u16(0).u16(0)
        b.u8(0x20).raw(("CK" + "A".repeat(30)).toByteArray()).u8(0)
        b.u16(0x21).u16(1).u32(0).u16(1 + names.size * 18 + 6).u8(names.size)
        for ((name, suffix, flags) in names) b.raw(name.copyOf(15).also { it.fill(' '.code.toByte(), name.size, 15) }).u8(suffix).u16(flags)
        return b.raw(ByteArray(6)).bytes()
    }

    @Test
    fun `netbios reply gives computer name and workgroup`() {
        val reply = netbiosReply(
            9,
            listOf(
                Triple("WORKGROUP".toByteArray(), 0x00, 0x8400),
                Triple("NAS-HOME".toByteArray(), 0x00, 0x0400),
                Triple("NAS-HOME".toByteArray(), 0x20, 0x0400),
            ),
        )
        assertEquals(NetBiosName("NAS-HOME", "WORKGROUP"), NetBios.parse(reply, reply.size))
        // Русская Windows: имя в CP866.
        val cyr = netbiosReply(9, listOf(Triple("ДОМ-ПК".toByteArray(charset("IBM866")), 0x00, 0x0400)))
        assertEquals("ДОМ-ПК", NetBios.parse(cyr, cyr.size)!!.name)
        assertNull(NetBios.parse(reply, 40))
    }

    @Test
    fun `local network covers its slash 24 around the phone`() {
        val ip = InetAddress.getByName("192.168.1.37") as Inet4Address
        val net = LocalNetwork("wlan0", ip, 24)
        val hosts = net.hosts().map { it.hostAddress }
        assertEquals(254, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
        assertEquals("192.168.1.254", hosts.last())
        assertTrue("свой адрес тоже: на телефоне бывает Termux", "192.168.1.37" in hosts)
        assertEquals("192.168.1.0/24", net.subnet)
        // Широкая сеть — только своя /24; узкая — как есть.
        assertEquals("192.168.1.0/24", LocalNetwork("wlan0", ip, 16).subnet)
        assertEquals(listOf("192.168.1.37", "192.168.1.38"), LocalNetwork("wlan0", ip, 30).hosts().map { it.hostAddress })
        assertEquals(listOf("192.168.1.37"), LocalNetwork("lo", ip, 32).hosts().map { it.hostAddress })
    }
}
