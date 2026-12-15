package app.glassfm.core.network

import app.glassfm.core.model.SmbShare
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Ответы SRVSVC собираются здесь вручную по [MS-SRVS]/NDR — не тем кодом, что их разбирает. */
class SrvSvcTest {
    private class Le {
        val out = ByteArrayOutputStream()
        val size get() = out.size()
        fun u8(v: Int) = apply { out.write(v and 0xFF) }
        fun u16(v: Int) = apply { u8(v).u8(v ushr 8) }
        fun u32(v: Long) = apply { u16((v and 0xFFFF).toInt()).u16((v ushr 16).toInt()) }
        fun raw(b: ByteArray) = apply { out.write(b) }
        fun pad4() = apply { while (size % 4 != 0) u8(0) }
        fun wstr(s: String) = apply {
            val n = s.length + 1L
            pad4().u32(n).u32(0).u32(n).raw((s + "\u0000").toByteArray(Charsets.UTF_16LE)).pad4()
        }
        fun bytes(): ByteArray = out.toByteArray()
    }

    private val ndrUuid = byteArrayOf(0x04, 0x5d, 0x88.toByte(), 0x8a.toByte(), 0xeb.toByte(), 0x1c, 0xc9.toByte(), 0x11, 0x9f.toByte(), 0xe8.toByte(), 0x08, 0x00, 0x2b, 0x10, 0x48, 0x60)

    @Test
    fun `bind asks for srvsvc 3_0 over ndr`() {
        val b = SrvSvc.bind(1)
        assertEquals(72, b.size)
        assertEquals(11, b[2].toInt())
        assertEquals(72, (b[8].toInt() and 0xFF) or (b[9].toInt() shl 8))
        val srvsvc = byteArrayOf(0xc8.toByte(), 0x4f, 0x32, 0x4b, 0x70, 0x16, 0xd3.toByte(), 0x01, 0x12, 0x78, 0x5a, 0x47, 0xbf.toByte(), 0x6e, 0xe1.toByte(), 0x88.toByte())
        assertArrayEquals(srvsvc, b.copyOfRange(32, 48))
        assertArrayEquals(ndrUuid, b.copyOfRange(52, 68))
    }

    private fun bindAck(type: Int = 12, result: Int = 0): ByteArray {
        val body = Le().u16(4280).u16(4280).u32(0x12345)
        val port = "\\PIPE\\srvsvc\u0000".toByteArray(Charsets.US_ASCII)
        body.u16(port.size).raw(port)
        while ((16 + body.size) % 4 != 0) body.u8(0)
        body.u8(1).u8(0).u16(0).u16(result).u16(0).raw(ndrUuid).u32(2)
        val h = Le().u8(5).u8(0).u8(type).u8(3).raw(byteArrayOf(0x10, 0, 0, 0)).u16(16 + body.size).u16(0).u32(1)
        return h.raw(body.bytes()).bytes()
    }

    @Test
    fun `bind acknowledgement is checked`() {
        SrvSvc.checkBindAck(bindAck())
        for (bad in listOf(bindAck(result = 2), bindAck(type = 13))) {
            try {
                SrvSvc.checkBindAck(bad)
                fail("отказ в привязке — ошибка")
            } catch (e: NetError) {
                assertTrue(e.message, e.message!!.contains("список общих папок"))
            }
        }
    }

    @Test
    fun `share enum request is opnum 15 with the server name`() {
        val r = SrvSvc.shareEnum(2, "nas")
        assertEquals(0, r[2].toInt())
        assertEquals(15, r[22].toInt())
        assertEquals(r.size - 24, (r[16].toInt() and 0xFF) or ((r[17].toInt() and 0xFF) shl 8))
        val name = String(r, 40, 10, Charsets.UTF_16LE)
        assertEquals("\\\\nas", name)
    }

    /** Тело ответа NetrShareEnum уровня 1: (имя, тип, описание или null). */
    private fun stub(shares: List<Triple<String, Long, String?>>, status: Long = 0): ByteArray {
        val b = Le().u32(1).u32(1).u32(0x20000).u32(shares.size.toLong()).u32(0x20004).u32(shares.size.toLong())
        var ref = 0x20008L
        for ((_, type, remark) in shares) {
            b.u32(ref++).u32(type).u32(if (remark == null) 0 else ref++)
        }
        for ((name, _, remark) in shares) {
            b.wstr(name)
            if (remark != null) b.wstr(remark)
        }
        return b.u32(shares.size.toLong()).u32(0x20100).u32(0).u32(status).bytes()
    }

    private val sample = listOf(
        Triple("Фото", 0L, null),
        Triple("Public", 0L, "Общая папка"),
        Triple("IPC$", 0x80000003L, "IPC Service"),
        Triple("C$", 0x80000000L, "Default share"),
        Triple("HP LaserJet", 1L, "Принтер"),
        Triple("Кластер", 0x02000000L, "x"),
        Triple("Видео$", 0L, "скрытая"),
    )

    @Test
    fun `only visible disk shares are listed`() {
        assertEquals(
            listOf(SmbShare("Public", "Общая папка"), SmbShare("Кластер", "x"), SmbShare("Фото", "")),
            SrvSvc.parseShares(stub(sample)),
        )
        assertEquals(emptyList<SmbShare>(), SrvSvc.parseShares(stub(emptyList())))
        try {
            SrvSvc.parseShares(stub(emptyList(), status = 5))
            fail("ERROR_ACCESS_DENIED — ошибка")
        } catch (e: NetError) {
            assertTrue(e.message, e.message!!.contains("не показывает"))
        }
    }

    private fun fragment(stub: ByteArray, flags: Int, type: Int = 2): ByteArray =
        Le().u8(5).u8(0).u8(type).u8(flags).raw(byteArrayOf(0x10, 0, 0, 0)).u16(24 + stub.size).u16(0).u32(2)
            .u32(stub.size.toLong()).u16(0).u8(0).u8(0).raw(stub).bytes()

    @Test
    fun `fragmented reply arriving in pieces is reassembled`() {
        val whole = stub(sample)
        val one = fragment(whole.copyOfRange(0, 40), flags = 1)
        val two = fragment(whole.copyOfRange(40, whole.size), flags = 2)
        val stream = one + two
        val first = stream.copyOfRange(0, 30)
        val rest = ArrayDeque(listOf(stream.copyOfRange(30, 70), stream.copyOfRange(70, stream.size)))
        val stub = SrvSvc.readResponse(first) { rest.removeFirstOrNull() }
        assertArrayEquals(whole, stub)
        assertEquals(3, SrvSvc.parseShares(stub).size)
    }

    @Test
    fun `rpc fault is explained`() {
        val fault = Le().u8(5).u8(0).u8(3).u8(3).raw(byteArrayOf(0x10, 0, 0, 0)).u16(32).u16(0).u32(2)
            .u32(0).u16(0).u8(0).u8(0).u32(5).u32(0).bytes()
        try {
            SrvSvc.readResponse(fault) { null }
            fail("отказ RPC — ошибка")
        } catch (e: NetError) {
            assertTrue(e.message, e.message!!.contains("0x00000005"))
        }
    }
}
