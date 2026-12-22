package app.glassfm.core.archive

import app.glassfm.core.model.Names
import java.io.IOException

enum class ArchiveFormat(val label: String, val suffixes: List<String>, val writable: Boolean, val supportsPassword: Boolean = false) {
    ZIP("ZIP", listOf(".zip", ".jar", ".apk", ".apks", ".xapk", ".apkm", ".cbz"), writable = true, supportsPassword = true),
    SEVEN_Z("7z", listOf(".7z"), writable = true),
    TAR("TAR", listOf(".tar"), writable = true),
    TAR_GZ("TAR.GZ", listOf(".tar.gz", ".tgz"), writable = true),
    TAR_BZ2("TAR.BZ2", listOf(".tar.bz2", ".tbz2", ".tbz"), writable = true),
    TAR_XZ("TAR.XZ", listOf(".tar.xz", ".txz"), writable = true),
    /** RAR 4/5 — только чтение: создавать RAR лицензия UnRAR не позволяет. */
    RAR("RAR", listOf(".rar", ".cbr"), writable = false),
    GZ("GZ", listOf(".gz"), writable = false),
    BZ2("BZ2", listOf(".bz2"), writable = false),
    XZ("XZ", listOf(".xz"), writable = false);

    /** Расширение для нового архива. */
    val extension: String get() = suffixes.first()

    companion object {
        private val bySuffix = entries.flatMap { f -> f.suffixes.map { it to f } }.sortedByDescending { it.first.length }

        /** Формат по имени файла; составные ".tar.gz" узнаются раньше ".gz". */
        fun detect(name: String): ArchiveFormat? {
            val lower = name.lowercase()
            return bySuffix.firstOrNull { lower.endsWith(it.first) && lower.length > it.first.length }?.second
        }

        /** Что предлагать в диалоге «Сжать». */
        val forCompression = listOf(ZIP, SEVEN_Z, TAR_GZ, TAR_XZ)
    }
}

enum class CompressionLevel(val label: String) {
    STORE("Без сжатия"),
    NORMAL("Обычное"),
    MAX("Максимальное"),
}

/** Запись архива: путь без начального '/', у папок — без завершающего. */
data class ArchiveEntry(
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedMs: Long,
    val encrypted: Boolean = false,
    /** Размер одиночного сжатого потока до распаковки может быть неизвестен. */
    val sizeKnown: Boolean = true,
    /** Контрольная сумма из каталога обычного ZIP. */
    val crc32: Long? = null,
) {
    val name: String get() = path.substringAfterLast('/')
}

/** Заголовок записи RAR от нативного бэкенда. */
data class RarHeader(
    val name: String,
    val isDirectory: Boolean,
    val encrypted: Boolean,
    /** Ссылка (symlink/hardlink): данных нет, пропускается. */
    val redirect: Boolean,
    val size: Long,
    val modifiedMs: Long,
)

/** Чтение RAR — в Rust-ядре (UnRAR); здесь только контракт, чтобы модуль остался чистым JVM. */
interface RarBackend {
    /** Ошибки: [PasswordRequiredException] или [IOException] с текстом для человека. */
    fun open(file: java.io.File, password: String?): RarReader
}

/** Последовательный проход по RAR: после [next] — ровно один [skip] или [stream]. */
interface RarReader : java.io.Closeable {
    fun next(): RarHeader?
    fun skip()
    fun stream(sink: (ByteArray, Int) -> Unit)
}

/** Нужен пароль; [wrong] — введённый не подошёл. */
class PasswordRequiredException(val wrong: Boolean) :
    IOException(if (wrong) "Неверный пароль или архив повреждён" else "Архив защищён паролем")

internal object EntryNames {
    /** Безопасный относительный путь записи или null, если запись пытается выйти за папку («..», абсолютный путь). */
    fun normalize(raw: String): String? {
        val parts = raw.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { !Names.isSafeEntryName(it) }) return null
        return parts.joinToString("/")
    }

    fun isValidUtf8(bytes: ByteArray): Boolean = try {
        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes))
        true
    } catch (_: java.nio.charset.CharacterCodingException) {
        false
    }

    /** CP866 (DOS, так пишет имена «Сжатая папка» Windows с русской локалью). */
    fun cp866(bytes: ByteArray): String = buildString(bytes.size) {
        for (b in bytes) {
            val u = b.toInt() and 0xFF
            append(
                when (u) {
                    in 0x00..0x7F -> u.toChar()
                    in 0x80..0xAF -> (0x410 + (u - 0x80)).toChar()
                    in 0xE0..0xEF -> (0x440 + (u - 0xE0)).toChar()
                    0xF0 -> 'Ё'
                    0xF1 -> 'ё'
                    0xF2 -> 'Є'
                    0xF3 -> 'є'
                    0xF4 -> 'Ї'
                    0xF5 -> 'ї'
                    0xF6 -> 'Ў'
                    0xF7 -> 'ў'
                    0xFC -> '№'
                    0xFF -> ' '
                    else -> '_'
                }
            )
        }
    }
}
