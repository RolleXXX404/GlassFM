package app.glassfm.feature.editor

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Как файл был записан — чтобы сохранить его так же. */
data class TextFormat(val charset: String, val bom: Boolean, val lineEnding: String) {
    val label: String
        get() = buildString {
            append(if (charset == "windows-1251") "Windows-1251" else charset)
            if (bom) append(" с BOM")
            append(" · ")
            append(if (lineEnding == "\r\n") "CRLF (Windows)" else "LF")
        }
}

/**
 * Текст из байтов: UTF-8 (с BOM или без), иначе Windows-1251 — так сохраняют
 * русские тексты старые программы Windows. Переводы строк внутри — всегда \n.
 */
object TextCodec {
    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun decode(bytes: ByteArray): Pair<String, TextFormat> {
        val bom = bytes.size >= 3 && bytes[0] == UTF8_BOM[0] && bytes[1] == UTF8_BOM[1] && bytes[2] == UTF8_BOM[2]
        val body = if (bom) bytes.copyOfRange(3, bytes.size) else bytes
        val (text, charset) = strictUtf8(body)?.let { it to "UTF-8" } ?: (String(body, Charset.forName("windows-1251")) to "windows-1251")
        val crlf = text.contains("\r\n")
        return text.replace("\r\n", "\n") to TextFormat(charset, bom, if (crlf) "\r\n" else "\n")
    }

    fun encode(text: String, format: TextFormat): ByteArray {
        val normalized = if (format.lineEnding == "\r\n") text.replace("\r\n", "\n").replace("\n", "\r\n") else text
        val body = normalized.toByteArray(Charset.forName(format.charset))
        return if (format.bom) UTF8_BOM + body else body
    }

    /** Похоже ли на текст: нет NUL в начале файла. */
    fun looksLikeText(head: ByteArray): Boolean = head.none { it == 0.toByte() }

    private fun strictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
