package app.glassfm.core.nativebridge

import app.glassfm.core.archive.PasswordRequiredException
import app.glassfm.core.archive.RarBackend
import app.glassfm.core.archive.RarHeader
import app.glassfm.core.archive.RarReader
import java.io.File
import java.io.IOException

/** RAR через UnRAR в Rust-ядре. */
class NativeRarBackend : RarBackend {
    override fun open(file: File, password: String?): RarReader {
        if (!NativeBridge.isLoaded) throw IOException("RAR недоступен: не загрузилось ядро приложения")
        val handle = NativeBridge.nativeRarOpen(file.path, password)
        if (handle == 0L) throw rarError(NativeBridge.nativeRarLastError())
        return NativeRarReader(handle)
    }
}

private class NativeRarReader(private var handle: Long) : RarReader {
    private fun live(): Long = handle.takeIf { it != 0L } ?: throw IOException("Архив уже закрыт")

    override fun next(): RarHeader? {
        val record = NativeBridge.nativeRarNext(live()) ?: return null
        if (record.startsWith('!')) throw rarError(record.substring(1))
        val f = record.split('/', limit = 4)
        if (f.size < 4) throw IOException("RAR: непонятный заголовок")
        return RarHeader(
            name = f[3],
            isDirectory = 'd' in f[0],
            encrypted = 'e' in f[0],
            redirect = 'l' in f[0],
            size = f[1].toLongOrNull() ?: 0,
            modifiedMs = f[2].toLongOrNull() ?: 0,
        )
    }

    override fun skip() {
        NativeBridge.nativeRarSkip(live())?.let { throw rarError(it.substring(1)) }
    }

    override fun stream(sink: (ByteArray, Int) -> Unit) {
        var failure: Throwable? = null
        val receiver = object : RarSink {
            override fun write(buffer: ByteArray, length: Int): Boolean = try {
                sink(buffer, length)
                true
            } catch (t: Throwable) {
                // Отмена или ошибка записи: исключение не должно пересечь JNI — бросим после.
                failure = t
                false
            }
        }
        val result = NativeBridge.nativeRarStream(live(), receiver)
        failure?.let { throw it }
        if (result != null) throw rarError(result.substring(1))
    }

    override fun close() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            NativeBridge.nativeRarClose(h)
        }
    }
}

internal fun rarError(code: String): IOException = when {
    code == "PASSWORD_MISSING" -> PasswordRequiredException(wrong = false)
    code == "PASSWORD_WRONG" -> PasswordRequiredException(wrong = true)
    code == "VOLUME" -> IOException("Нет следующей части архива — положите все тома (part1, part2…) в одну папку")
    code == "DICT" -> IOException("Архиву нужен словарь больше 4 ГБ — на телефоне его не распаковать")
    code == "ABORTED" -> IOException("Распаковка прервана")
    else -> IOException("RAR: " + code.removePrefix("ERROR:"))
}
