package app.glassfm.core.network.discovery

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.charset.Charset

/** Имя компьютера и рабочая группа из ответа NetBIOS (Windows, Samba). */
internal data class NetBiosName(val name: String, val workgroup: String?)

/**
 * Запрос состояния узла NetBIOS (NBSTAT, RFC 1002 §4.2.17) на UDP 137: так Проводник узнаёт
 * имена компьютеров в сети. Отвечают Windows и Samba (nmbd).
 */
internal object NetBios {
    /** Запрос на имя «*»: в ответе — все имена узла. */
    fun request(id: Int): ByteArray {
        val name = ByteArray(16).also { it[0] = '*'.code.toByte() }
        val out = ByteArray(50)
        out[0] = (id ushr 8).toByte()
        out[1] = id.toByte()
        out[5] = 1 // один вопрос
        out[12] = 0x20
        // Кодирование имени «первого уровня»: каждый байт — две буквы 'A' + полубайт.
        for (i in 0 until 16) {
            val b = name[i].toInt() and 0xFF
            out[13 + 2 * i] = ('A'.code + (b ushr 4)).toByte()
            out[14 + 2 * i] = ('A'.code + (b and 0x0F)).toByte()
        }
        out[45] = 0
        out[47] = 0x21 // NBSTAT
        out[49] = 0x01 // IN
        return out
    }

    /** Разбор ответа; не тот пакет или обрезанный — null. */
    fun parse(data: ByteArray, length: Int): NetBiosName? {
        fun u8(i: Int) = if (i < length) data[i].toInt() and 0xFF else throw IndexOutOfBoundsException()
        return try {
            if (u8(2) and 0x80 == 0 || (u8(6) shl 8 or u8(7)) < 1) return null // не ответ или нет записей
            var p = 12
            // Имя записи: метки или ссылка сжатия.
            while (true) {
                val l = u8(p)
                if (l == 0) {
                    p++
                    break
                }
                if (l and 0xC0 == 0xC0) {
                    p += 2
                    break
                }
                p += 1 + l
            }
            if ((u8(p) shl 8 or u8(p + 1)) != 0x21) return null
            p += 10 // тип, класс, TTL, длина
            val count = u8(p++)
            var name: String? = null
            var group: String? = null
            repeat(count) { i ->
                val at = p + i * 18
                val suffix = u8(at + 15)
                val flags = u8(at + 16) shl 8 or u8(at + 17)
                val text = decode(data, at, 15).trimEnd(' ', '\u0000')
                if (suffix == 0x00 && text.isNotEmpty()) {
                    if (flags and 0x8000 == 0) name = name ?: text else group = group ?: text
                }
            }
            name?.let { NetBiosName(it, group) }
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    /** Имена NetBIOS — в кодовой странице OEM: у русской Windows это CP866. */
    private fun decode(data: ByteArray, at: Int, size: Int): String {
        val bytes = data.copyOfRange(at, at + size)
        if (bytes.all { it >= 0 }) return String(bytes, Charsets.US_ASCII)
        val oem = runCatching { Charset.forName("IBM866") }.getOrNull() ?: Charsets.ISO_8859_1
        return String(bytes, oem)
    }

    /** Спросить узел [address]; молчит дольше [timeoutMs] — null. */
    fun query(address: InetSocketAddress, timeoutMs: Int): NetBiosName? = runCatching {
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            val id = (System.nanoTime() and 0x7FFF).toInt()
            val req = request(id)
            socket.send(DatagramPacket(req, req.size, address))
            val buf = ByteArray(1024)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    return@use null
                }
                if (packet.length >= 2 && (buf[0].toInt() and 0xFF) == (id ushr 8) && (buf[1].toInt() and 0xFF) == (id and 0xFF)) {
                    return@use parse(buf, packet.length)
                }
            }
            null
        }
    }.getOrNull()
}
