package app.glassfm.core.nativebridge

import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.UnsupportedCharsetException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.CoroutineContext

/** Запасной поиск как в content.rs. Экземпляр и оба буфера принадлежат одному обходу. */
internal class ContentMatcher(text: String) {
    private val needle = fold(text.trim())
    private val bytes by lazy(LazyThreadSafetyMode.NONE) { ByteBuffer.allocate(BLOCK + 3) }
    private val chars by lazy(LazyThreadSafetyMode.NONE) { CharBuffer.allocate(BLOCK + 3) }
    private val utf8 = Charsets.UTF_8.newDecoder()
    private val windows by lazy(LazyThreadSafetyMode.NONE) {
        Charset.forName("windows-1251").newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
    }

    // Префикс-функция Кнута — Морриса — Пратта. На стыке блоков храним только длину совпадения.
    private val prefix = IntArray(needle.length).apply {
        var matched = 0
        for (i in 1 until needle.length) {
            while (matched > 0 && needle[i] != needle[matched]) matched = this[matched - 1]
            if (needle[i] == needle[matched]) matched++
            this[i] = matched
        }
    }

    fun matches(path: Path, expected: BasicFileAttributes, context: CoroutineContext): Boolean {
        context.ensureActive()
        val size = expected.size()
        if (!expected.isRegularFile || size !in 1..MAX_BYTES || needle.isEmpty()) return false
        return try {
            Files.newByteChannel(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
                if (channel.size() != size) return false
                val found = pass(channel, size.toInt(), context, false)
                    ?: pass(channel.position(0), size.toInt(), context, true)
                context.ensureActive()
                if (found != true) return false
                val now = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                now.isRegularFile && now.size() == size && now.fileKey() == expected.fileKey() &&
                    now.lastModifiedTime() == expected.lastModifiedTime()
            }
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: UnsupportedOperationException) {
            // Провайдер не поддерживает чтение без перехода по ссылке.
            false
        } catch (_: UnsupportedCharsetException) {
            false
        }
    }

    /** null — неверный UTF-8 после первого блока. Раннее совпадение тогда недействительно. */
    private fun pass(channel: SeekableByteChannel, size: Int, context: CoroutineContext, cp1251: Boolean): Boolean? {
        var decoder = if (cp1251) windows.reset() else utf8.reset()
        var left = size
        var matched = 0
        val input = bytes
        input.clear()
        val output = chars
        while (left > 0) {
            context.ensureActive()
            val first = left == size
            val n = minOf(left, BLOCK)
            input.limit(input.position() + n)
            while (input.hasRemaining()) {
                context.ensureActive()
                if (channel.read(input) <= 0) return false
            }
            input.flip()
            if (first) for (i in 0 until minOf(n, 8192)) if (input[i].toInt() == 0) return false
            left -= n
            output.clear()
            var result = decoder.decode(input, output, left == 0)
            if (result.isError && decoder === utf8) {
                if (!first) return null
                // Обычно Windows-1251 различим уже в первом блоке. Второго чтения не требуется.
                decoder = windows.reset()
                input.rewind()
                output.clear()
                result = decoder.decode(input, output, left == 0)
            }
            if (!result.isUnderflow || input.remaining() > 3) return false
            input.compact()
            if (matched == needle.length) continue // UTF-8 проверяется до конца файла.
            output.flip()
            for (ch in fold(output)) {
                while (matched > 0 && ch != needle[matched]) matched = prefix[matched - 1]
                if (ch == needle[matched]) matched++
                if (matched == needle.length) break
            }
            if (matched == needle.length && decoder !== utf8) return true
        }
        return matched == needle.length
    }

    private companion object {
        const val BLOCK = 64 * 1024
        const val MAX_BYTES = 16L * 1024 * 1024
        fun fold(value: String) = value.lowercase().replace('ς', 'σ')

        /** ASCII и кириллицу переводим в нижний регистр на месте. Для остальных алфавитов
         * сохраняем полное преобразование Unicode, которое может менять длину строки. */
        fun fold(value: CharBuffer): CharSequence {
            for (i in 0 until value.limit()) {
                val ch = value[i]
                if (ch.code >= 128 && ch !in '\u0400'..'\u04ff') return fold(value.toString())
                val lower = ch.lowercaseChar()
                if (lower != ch) value.put(i, lower)
            }
            return value
        }
    }
}
