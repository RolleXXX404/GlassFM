package app.glassfm.core.model

import java.text.BreakIterator
import java.util.Locale

/**
 * Последняя граница составного знака в пределах [start, limit] (смещения UTF-16).
 * Проверяем только текущий фрагмент и следующий символ, не копируем весь документ.
 */
fun textBoundary(text: String, start: Int, limit: Int): Int {
    require(start in 0..limit && limit <= text.length)
    if (limit == start || limit == text.length) return limit
    val current = text[limit]
    val previous = text[limit - 1]
    if (previous.code < 128 && current.code < 128) {
        return if (previous == '\r' && current == '\n') limit - 1 else limit
    }
    // Частый случай длинных кириллических журналов без диакритики.
    if (previous.code < 0x530 && current.code < 0x530 && previous.isLetterOrDigit() && current.isLetterOrDigit()) return limit
    val after = limit + Character.charCount(text.codePointAt(limit))
    val cursor = BreakIterator.getCharacterInstance(Locale.ROOT)
    cursor.setText(text.substring(start, after))
    val relative = limit - start
    if (cursor.isBoundary(relative)) return limit
    return start + cursor.preceding(relative).coerceAtLeast(0)
}
