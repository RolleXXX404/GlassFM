package app.glassfm.core.network

import app.glassfm.core.model.SmbShare
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Список общих папок SMB-сервера: DCE/RPC-служба SRVSVC, вызов NetrShareEnum уровня 1
 * ([MS-SRVS] 3.1.4.8) по именованному каналу \PIPE\srvsvc ресурса IPC$ — так «\\NAS»
 * показывают Проводник и smbclient -L. Сам SMB (smbj) список ресурсов не отдаёт.
 *
 * Здесь только кодирование и разбор (NDR, [C706] гл. 14) — проверяются тестами без сервера;
 * обмен по каналу — в [SmbVfs.shares].
 */
internal object SrvSvc {
    private const val BIND = 11
    private const val BIND_ACK = 12
    private const val BIND_NAK = 13
    private const val REQUEST = 0
    private const val RESPONSE = 2
    private const val FAULT = 3
    private const val FIRST_FRAG = 0x01
    private const val LAST_FRAG = 0x02
    private const val NET_SHARE_ENUM = 15
    const val MAX_FRAGMENT = 4280

    private val SRVSVC = uuid("4b324fc8-1670-01d3-1278-5a47bf6ee188") // версия 3.0
    private val NDR = uuid("8a885d04-1ceb-11c9-9fe8-08002b104860") // версия 2.0

    /** UUID в порядке байтов DCE (первые три поля — младшим байтом вперёд). */
    private fun uuid(text: String): ByteArray {
        val hex = text.replace("-", "")
        val b = ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        fun swap(i: Int, j: Int) {
            val t = b[i]
            b[i] = b[j]
            b[j] = t
        }
        swap(0, 3)
        swap(1, 2)
        swap(4, 5)
        swap(6, 7)
        return b
    }

    /** Запись NDR: младший байт вперёд, выравнивание от начала тела. */
    private class Ndr {
        val out = ByteArrayOutputStream()
        fun u8(v: Int) = out.write(v and 0xFF)
        fun u16(v: Int) {
            u8(v)
            u8(v ushr 8)
        }
        fun u32(v: Long) {
            u16((v and 0xFFFF).toInt())
            u16((v ushr 16 and 0xFFFF).toInt())
        }
        fun bytes(b: ByteArray) = out.write(b)
        fun align(n: Int) {
            while (out.size() % n != 0) u8(0)
        }
        /** Строка wchar_t* (conformant varying): длины, UTF-16LE с завершающим нулём. */
        fun wstring(s: String) {
            val chars = s.length + 1L
            align(4)
            u32(chars)
            u32(0)
            u32(chars)
            bytes((s + "\u0000").toByteArray(Charsets.UTF_16LE))
            align(4)
        }
        fun size() = out.size()
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun header(type: Int, body: ByteArray, callId: Int): ByteArray {
        val h = Ndr()
        h.u8(5) // версия
        h.u8(0)
        h.u8(type)
        h.u8(FIRST_FRAG or LAST_FRAG)
        h.bytes(byteArrayOf(0x10, 0, 0, 0)) // little-endian, ASCII, IEEE
        h.u16(16 + body.size)
        h.u16(0) // без аутентификации
        h.u32(callId.toLong())
        h.bytes(body)
        return h.toByteArray()
    }

    /** Привязка к интерфейсу SRVSVC с синтаксисом NDR. */
    fun bind(callId: Int): ByteArray {
        val b = Ndr()
        b.u16(MAX_FRAGMENT)
        b.u16(MAX_FRAGMENT)
        b.u32(0) // группа ассоциаций
        b.u8(1) // один контекст
        b.u8(0)
        b.u16(0)
        b.u16(0) // id контекста
        b.u8(1) // один синтаксис передачи
        b.u8(0)
        b.bytes(SRVSVC)
        b.u16(3)
        b.u16(0)
        b.bytes(NDR)
        b.u32(2)
        return header(BIND, b.toByteArray(), callId)
    }

    /** Ответ на привязку: принят ли наш контекст. */
    fun checkBindAck(pdu: ByteArray) {
        val type = pdu.getOrNull(2)?.toInt()
        if (type == BIND_NAK) throw NetError("Сервер не дал список общих папок (служба SRVSVC отклонила запрос)")
        if (type != BIND_ACK || pdu.size < 26) throw IOException("SRVSVC: неожиданный ответ на привязку")
        val r = Reader(pdu, 24)
        r.skip(r.u16()) // адрес порта: «\PIPE\srvsvc»
        r.align4From(0)
        val results = r.u8()
        r.skip(3)
        if (results < 1 || r.u16() != 0) throw NetError("Сервер не дал список общих папок (служба SRVSVC отклонила запрос)")
    }

    /** NetrShareEnum(ServerName, InfoStruct{Level 1, пустой контейнер}, MAX, ResumeHandle). */
    fun shareEnum(callId: Int, server: String): ByteArray {
        val stub = Ndr()
        stub.u32(0x00020000) // ServerName: уникальный указатель
        stub.wstring("\\\\$server")
        stub.u32(1) // Level
        stub.u32(1) // ветка объединения
        stub.u32(0x00020004) // указатель на SHARE_INFO_1_CONTAINER
        stub.u32(0) // EntriesRead
        stub.u32(0) // Buffer = NULL
        stub.u32(0xFFFFFFFFL) // PreferedMaximumLength
        stub.u32(0x00020008) // ResumeHandle: указатель
        stub.u32(0)
        val body = Ndr()
        body.u32(stub.size().toLong()) // alloc_hint
        body.u16(0) // контекст
        body.u16(NET_SHARE_ENUM)
        body.bytes(stub.toByteArray())
        return header(REQUEST, body.toByteArray(), callId)
    }

    /**
     * Сборка тела ответа из фрагментов: [next] отдаёт очередные байты канала (null — конец).
     * Каждый фрагмент — заголовок 24 байта и кусок тела; последний помечен LAST_FRAG.
     */
    fun readResponse(first: ByteArray, next: () -> ByteArray?): ByteArray {
        val stub = ByteArrayOutputStream()
        var buf = first
        while (true) {
            while (buf.size < 10) buf += next() ?: throw IOException("SRVSVC: ответ оборвался")
            val fragLength = (buf[8].toInt() and 0xFF) or ((buf[9].toInt() and 0xFF) shl 8)
            while (buf.size < fragLength) buf += next() ?: throw IOException("SRVSVC: ответ оборвался")
            val type = buf[2].toInt()
            if (type == FAULT) {
                val status = if (fragLength >= 28) Reader(buf, 24).u32() else 0
                throw NetError("Сервер не дал список общих папок (ошибка RPC 0x%08x)".format(status))
            }
            if (type != RESPONSE || fragLength < 24) throw IOException("SRVSVC: неожиданный ответ")
            val authLength = (buf[10].toInt() and 0xFF) or ((buf[11].toInt() and 0xFF) shl 8)
            stub.write(buf, 24, fragLength - 24 - authLength)
            val last = buf[3].toInt() and LAST_FRAG != 0
            buf = buf.copyOfRange(fragLength, buf.size)
            if (last) return stub.toByteArray()
        }
    }

    /** Разбор тела ответа NetrShareEnum: общие папки с файлами (без принтеров, IPC$ и скрытых «C$»). */
    fun parseShares(stub: ByteArray): List<SmbShare> {
        val r = Reader(stub, 0)
        r.u32() // Level
        r.u32() // ветка
        val out = ArrayList<SmbShare>()
        // Контейнер и массив бывают NULL (отказ, пусто) — тогда сразу итог вызова.
        if (r.u32() != 0L) {
            val count = r.u32().toInt()
            if (r.u32() != 0L) {
                val max = r.u32().toInt()
                if (count < 0 || count > max || count > 10_000) throw IOException("SRVSVC: странное число ресурсов: $count")
                class Raw(val name: Boolean, val type: Long, val remark: Boolean)
                val raws = List(count) { Raw(r.u32() != 0L, r.u32(), r.u32() != 0L) }
                for (raw in raws) {
                    val name = if (raw.name) r.wstring() else ""
                    val remark = if (raw.remark) r.wstring() else ""
                    // Тип — младший байт (STYPE_DISKTREE = 0); старшие биты — признаки (кластер, временный, служебный).
                    val disk = raw.type and 0xFF == 0L
                    val special = raw.type and 0x80000000L != 0L || name.endsWith('$')
                    if (disk && !special && name.isNotEmpty()) out += SmbShare(name, remark)
                }
            }
        }
        r.u32() // TotalEntries
        if (r.u32() != 0L) r.u32() // ResumeHandle
        val status = r.u32()
        if (status != 0L) {
            throw NetError(if (status == 5L) "Сервер не показывает список общих папок этому пользователю" else "Сервер не дал список общих папок (код %d)".format(status))
        }
        return out.sortedBy { it.name.lowercase() }
    }

    /** Чтение NDR: младший байт вперёд, u32 выравниваются по 4 от начала тела. */
    private class Reader(private val b: ByteArray, private var pos: Int) {
        private val start = pos
        fun u8(): Int {
            if (pos >= b.size) throw IOException("SRVSVC: ответ короче, чем должен быть")
            return b[pos++].toInt() and 0xFF
        }
        fun u16() = u8() or (u8() shl 8)
        fun u32(): Long {
            align4From(start)
            return (u16().toLong()) or (u16().toLong() shl 16)
        }
        fun skip(n: Int) {
            pos += n
        }
        fun align4From(origin: Int) {
            while ((pos - origin) % 4 != 0) pos++
        }
        fun wstring(): String {
            val max = u32()
            u32() // смещение
            val actual = u32().toInt()
            if (actual < 0 || actual > max || pos + actual * 2 > b.size) throw IOException("SRVSVC: строка за пределами ответа")
            val s = String(b, pos, actual * 2, Charsets.UTF_16LE)
            pos += actual * 2
            return s.trimEnd('\u0000')
        }
    }
}
