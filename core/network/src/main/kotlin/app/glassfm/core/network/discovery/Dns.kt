package app.glassfm.core.network.discovery

import java.io.ByteArrayOutputStream

/** Записи DNS, которые нужны для mDNS/DNS-SD; остальные типы пропускаются. */
internal sealed interface DnsRecord {
    val name: String
}

internal data class PtrRecord(override val name: String, val target: String) : DnsRecord
internal data class SrvRecord(override val name: String, val target: String, val port: Int) : DnsRecord
internal data class ARecord(override val name: String, val address: String) : DnsRecord
internal data class TxtRecord(override val name: String, val entries: List<String>) : DnsRecord

internal class DnsMessage(val id: Int, val isResponse: Boolean, val questions: List<Pair<String, Int>>, val records: List<DnsRecord>)

/** Кодирование запросов и разбор ответов DNS (RFC 1035) — без зависимостей, чтобы проверялось тестами. */
internal object Dns {
    const val A = 1
    const val PTR = 12
    const val TXT = 16
    const val SRV = 33

    fun query(id: Int, questions: List<Pair<String, Int>>): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) {
            out.write(v ushr 8 and 0xFF)
            out.write(v and 0xFF)
        }
        u16(id)
        u16(0) // обычный запрос
        u16(questions.size)
        u16(0)
        u16(0)
        u16(0)
        for ((name, type) in questions) {
            for (label in name.trimEnd('.').split('.')) {
                val bytes = label.toByteArray(Charsets.UTF_8)
                require(bytes.size in 1..63) { "метка DNS: $label" }
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0)
            u16(type)
            u16(1) // IN
        }
        return out.toByteArray()
    }

    /** Разбор пакета; чужой, обрезанный или с петлёй сжатия имён — null, а не исключение. */
    fun parse(data: ByteArray, length: Int = data.size): DnsMessage? = try {
        Reader(data, minOf(length, data.size)).message()
    } catch (_: Malformed) {
        null
    }

    private class Malformed : Exception()

    private class Reader(private val b: ByteArray, private val len: Int) {
        private var pos = 0

        private fun u8(): Int {
            if (pos >= len) throw Malformed()
            return b[pos++].toInt() and 0xFF
        }

        private fun u16() = (u8() shl 8) or u8()

        private fun name(): String {
            val labels = ArrayList<String>()
            var p = pos
            var resume = -1
            var jumps = 0
            while (true) {
                if (p >= len) throw Malformed()
                val l = b[p].toInt() and 0xFF
                when {
                    l == 0 -> {
                        p++
                        break
                    }
                    l and 0xC0 == 0xC0 -> {
                        // Сжатие: ссылка на имя раньше в пакете. Петля ссылок — признак мусора.
                        if (p + 1 >= len || ++jumps > 32) throw Malformed()
                        if (resume < 0) resume = p + 2
                        p = ((l and 0x3F) shl 8) or (b[p + 1].toInt() and 0xFF)
                    }
                    l and 0xC0 != 0 -> throw Malformed()
                    else -> {
                        if (p + 1 + l > len || labels.size >= 128) throw Malformed()
                        labels += String(b, p + 1, l, Charsets.UTF_8)
                        p += 1 + l
                    }
                }
            }
            pos = if (resume >= 0) resume else p
            return labels.joinToString(".")
        }

        fun message(): DnsMessage {
            val id = u16()
            val flags = u16()
            val qd = u16()
            val counts = u16() + u16() + u16()
            val questions = List(qd) {
                val n = name()
                val type = u16()
                u16()
                n to type
            }
            val records = ArrayList<DnsRecord>()
            repeat(counts) {
                val n = name()
                val type = u16()
                u16() // класс (в mDNS старший бит — «сбросить кеш»)
                u16()
                u16() // TTL
                val size = u16()
                val start = pos
                val end = start + size
                if (end > len) throw Malformed()
                when (type) {
                    A -> if (size == 4) records += ARecord(n, "${u8()}.${u8()}.${u8()}.${u8()}")
                    PTR -> records += PtrRecord(n, name())
                    SRV -> {
                        u16() // приоритет
                        u16() // вес
                        val port = u16()
                        records += SrvRecord(n, name(), port)
                    }
                    TXT -> {
                        val entries = ArrayList<String>()
                        while (pos < end) {
                            val l = u8()
                            if (pos + l > end) throw Malformed()
                            entries += String(b, pos, l, Charsets.UTF_8)
                            pos += l
                        }
                        records += TxtRecord(n, entries)
                    }
                }
                pos = end
            }
            return DnsMessage(id, flags and 0x8000 != 0, questions, records)
        }
    }
}
