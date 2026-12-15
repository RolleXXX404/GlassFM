package app.glassfm.core.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes Б"
    val units = arrayOf("КБ", "МБ", "ГБ", "ТБ")
    var v = bytes / 1024.0
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return String.format(Locale.getDefault(), "%.1f %s", v, units[i])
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

private val dateFormat = ThreadLocal.withInitial { SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault()) }
private val fullDateFormat = ThreadLocal.withInitial { SimpleDateFormat("d MMMM yyyy, HH:mm:ss", Locale.getDefault()) }

fun formatDate(ms: Long): String = if (ms <= 0) "—" else dateFormat.get()!!.format(Date(ms))
fun formatFullDate(ms: Long): String = if (ms <= 0) "—" else fullDateFormat.get()!!.format(Date(ms))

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
