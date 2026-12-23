package app.glassfm.core.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val byteUnits = arrayOf("КБ", "МБ", "ГБ", "ТБ")

@JvmOverloads
fun formatBytes(bytes: Long, locale: Locale = Locale.getDefault()): String {
    if (bytes < 1024) return "$bytes Б"
    var v = bytes / 1024.0
    var i = 0
    while (v >= 1024 && i < byteUnits.lastIndex) { v /= 1024; i++ }
    return String.format(locale, "%.1f %s", v, byteUnits[i])
}

fun formatExactBytes(bytes: Long, locale: Locale): String {
    val count = String.format(locale, "%,d", bytes)
    val unit = plural(bytes, "байт", "байта", "байт")
    return "${formatBytes(bytes, locale)} ($count $unit)"
}

fun formatSpeed(bytesPerSecond: Long): String = formatBytes(bytesPerSecond) + "/с"

/** Русское множественное число: plural(5, "файл", "файла", "файлов") → "файлов". */
fun plural(n: Long, one: String, few: String, many: String): String {
    val mod100 = n % 100
    val mod10 = n % 10
    return when {
        mod100 in 11..14 -> many
        mod10 == 1L -> one
        mod10 in 2..4 -> few
        else -> many
    }
}

fun countLabel(n: Long, one: String, few: String, many: String) = "$n ${plural(n, one, few, many)}"

fun objectsLabel(n: Long) = countLabel(n, "объект", "объекта", "объектов")

/** SimpleDateFormat принадлежит потоку. При смене языка обновляем и уже созданный экземпляр. */
private class DateFormatter(private val pattern: String) {
    private val cache = ThreadLocal<Pair<Locale, SimpleDateFormat>>()

    fun format(ms: Long, locale: Locale): String {
        if (ms <= 0) return "—"
        val last = cache.get()
        val formatter = if (last != null && last.first == locale) last.second
        else SimpleDateFormat(pattern, locale).also { cache.set(locale to it) }
        return formatter.format(Date(ms))
    }
}

private val dateFormat = DateFormatter("dd.MM.yy HH:mm")
private val fullDateFormat = DateFormatter("d MMMM yyyy, HH:mm:ss")

fun formatDate(ms: Long): String = dateFormat.format(ms, Locale.getDefault())

@JvmOverloads
fun formatFullDate(ms: Long, locale: Locale = Locale.getDefault()): String = fullDateFormat.format(ms, locale)

/** "1:05:09" или "5:09". */
fun formatDuration(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = s % 3600 / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%d:%02d", m, sec)
}

/** Оставшееся время операции: "≈ 2 мин", "≈ 40 с". */
fun formatEta(seconds: Long): String = when {
    seconds < 60 -> "≈ $seconds с"
    seconds < 3600 -> "≈ ${seconds / 60} мин"
    else -> "≈ ${seconds / 3600} ч ${seconds % 3600 / 60} мин"
}
