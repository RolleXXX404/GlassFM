package app.glassfm.feature.editor

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.UnmappableCharacterException

/** Как файл был записан — чтобы сохранить его так же. */
data class TextFormat(val charset: String, val bom: Boolean, val lineEnding: String) {
    val label: String
        get() = buildString {
            append(if (charset == "windows-1251") "Windows-1251" else charset)
            if (bom) append(" с BOM")
            append(" · ")
            append(
                when (lineEnding) {
                    "\r\n" -> "CRLF (Windows)"
                    "\r" -> "CR"
                    MIXED -> "Разные переносы"
                    else -> "LF"
                },
            )
        }

    companion object {
        /** В смешанном файле не заменяем переводы строк ни при открытии, ни при записи. */
        const val MIXED = ""
    }
}

class EncodingConflict(cause: UnmappableCharacterException) :
    IOException("Некоторые символы нельзя записать в Windows-1251", cause)

/** UTF-8 с BOM или без него, а для старых текстов без BOM — Windows-1251. */
object TextCodec {
    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun decode(bytes: ByteArray): Pair<String, TextFormat> {
        val bom = bytes.size >= 3 && bytes[0] == UTF8_BOM[0] && bytes[1] == UTF8_BOM[1] && bytes[2] == UTF8_BOM[2]
        var charset = "UTF-8"
        val text = try {
            read(bytes, if (bom) 3 else 0, Charsets.UTF_8)
        } catch (e: CharacterCodingException) {
            if (bom) throw IOException("Повреждён UTF-8 — проверьте кодировку файла", e)
            charset = "windows-1251"
            try {
                read(bytes, 0, Charset.forName(charset))
            } catch (legacy: CharacterCodingException) {
                throw IOException("Не удалось прочитать текст без потерь — проверьте кодировку файла", legacy)
            }
        }
        val ending = lineEnding(text)
        val editable = when (ending) {
            "\r\n" -> text.replace("\r\n", "\n")
            "\r" -> text.replace('\r', '\n')
            else -> text
        }
        return editable to TextFormat(charset, bom, ending)
    }

    /** Проверяем весь текст до открытия временного файла. Непредставимые буквы
     * нельзя молча заменить вопросительными знаками, даже при перезаписи. */
    fun encode(text: String, format: TextFormat): ByteArray {
        val normalized = when (format.lineEnding) {
            "\r\n" -> text.replace("\r\n", "\n").replace("\n", "\r\n")
            "\r" -> text.replace("\r\n", "\n").replace('\n', '\r')
            else -> text
        }
        val body = try {
            Charset.forName(format.charset).newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(normalized))
        } catch (e: UnmappableCharacterException) {
            if (format.charset == "windows-1251") throw EncodingConflict(e)
            throw IOException("Некоторые символы нельзя записать в выбранной кодировке", e)
        } catch (e: CharacterCodingException) {
            throw IOException("В тексте есть неполный символ — исправьте его и повторите", e)
        }
        val offset = if (format.bom) UTF8_BOM.size else 0
        val bytes = ByteArray(offset + body.remaining())
        if (format.bom) UTF8_BOM.copyInto(bytes)
        body.get(bytes, offset, body.remaining())
        return bytes
    }

    /** Похоже ли на текст: нет NUL в начале файла. */
    fun looksLikeText(head: ByteArray): Boolean = head.none { it == 0.toByte() }

    private fun read(bytes: ByteArray, offset: Int, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
            .toString()

    private fun lineEnding(text: String): String {
        if ('\r' !in text) return "\n"
        var ending: String? = null
        var i = 0
        while (i < text.length) {
            val current = when (text[i++]) {
                '\r' -> if (text.getOrNull(i) == '\n') {
                    i++
                    "\r\n"
                } else "\r"
                '\n' -> "\n"
                else -> continue
            }
            if (ending != null && ending != current) return TextFormat.MIXED
            ending = current
        }
        return ending ?: "\n"
    }
}
