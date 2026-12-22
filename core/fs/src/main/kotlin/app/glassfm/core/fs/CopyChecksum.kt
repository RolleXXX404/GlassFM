package app.glassfm.core.fs

import java.util.zip.Checksum

/**
 * CRC32C доступен в JDK и с Android API 34. Ищем конструктор один раз, чтобы на API 30–33
 * загрузка движка не требовала отсутствующего класса. Алгоритм у обеих реализаций один.
 */
private val systemCrc32c = try {
    Class.forName("java.util.zip.CRC32C").asSubclass(Checksum::class.java).getConstructor()
} catch (_: ReflectiveOperationException) {
    null
}

internal fun copyChecksum(): Checksum = systemCrc32c?.newInstance() ?: PortableCrc32c()

/** CRC-32C (Castagnoli), младший бит вперёд. Общая таблица занимает 1 КиБ. */
internal class PortableCrc32c : Checksum {
    private var state = -1

    override fun update(b: Int) {
        state = (state ushr 8) xor table[(state xor b) and 255]
    }

    override fun update(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || off > b.size - len) throw IndexOutOfBoundsException()
        var crc = state
        for (i in off until off + len) {
            crc = (crc ushr 8) xor table[(crc xor b[i].toInt()) and 255]
        }
        state = crc
    }

    override fun getValue(): Long = state.inv().toLong() and 0xffff_ffffL

    override fun reset() {
        state = -1
    }

    private companion object {
        val table = IntArray(256) { index ->
            var v = index
            repeat(8) { v = (v ushr 1) xor if (v and 1 == 0) 0 else 0x82f63b78.toInt() }
            v
        }
    }
}
