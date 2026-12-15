package app.glassfm.core.model

object Names {
    /** Символы, которые не принимает FAT/exFAT (SD-карты, флешки) — запрещаем везде, чтобы копия не ломалась. */
    private const val FORBIDDEN = "/\\:*?\"<>|"

    /** null — имя годится, иначе — что с ним не так. */
    fun validate(name: String): String? = when {
        name.isBlank() -> "Имя не может быть пустым"
        name == "." || name == ".." -> "Недопустимое имя"
        name.any { it in FORBIDDEN || it.code < 32 } -> "Нельзя использовать символы  \\ / : * ? \" < > |"
        name.endsWith(' ') || name.endsWith('.') -> "Имя не может заканчиваться пробелом или точкой"
        name.toByteArray().size > 255 -> "Слишком длинное имя"
        else -> null
    }

    /**
     * Имя объекта из чужого источника (сервер, архив) годится как одно звено пути: без «/»,
     * не «.» и не «..». Иначе копия папки с такого сервера легла бы мимо выбранной папки.
     */
    fun isSafeEntryName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name

    /** ("отчёт", ".pdf"); у папок и «.bashrc» расширения нет. Составные ".tar.gz" держатся вместе. */
    fun split(name: String, isDirectory: Boolean): Pair<String, String> {
        if (isDirectory) return name to ""
        val lower = name.lowercase()
        for (double in listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst")) {
            if (lower.endsWith(double) && lower.length > double.length) return name.dropLast(double.length) to name.takeLast(double.length)
        }
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) name to "" else name.substring(0, dot) to name.substring(dot)
    }

    /** "отчёт (2).pdf" */
    fun numbered(name: String, n: Int, isDirectory: Boolean): String {
        val (base, ext) = split(name, isDirectory)
        return "$base ($n)$ext"
    }

    /** Первое свободное имя: name, name (1), name (2)... */
    fun unique(name: String, isDirectory: Boolean, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        var i = 1
        while (true) {
            val candidate = numbered(name, i, isDirectory)
            if (!taken(candidate)) return candidate
            i++
        }
    }

    /** Имя дубликата: "отчёт (копия).pdf", затем "(копия 2)"... */
    fun duplicate(name: String, isDirectory: Boolean, taken: (String) -> Boolean): String {
        val (base, ext) = split(name, isDirectory)
        var i = 1
        while (true) {
            val candidate = if (i == 1) "$base (копия)$ext" else "$base (копия $i)$ext"
            if (!taken(candidate)) return candidate
            i++
        }
    }
}

/** Пакетное переименование: шаблон с # (номер) или замена текста. Расширения сохраняются. */
object BatchRename {
    /**
     * "Отпуск #" → "Отпуск 1.jpg", "Отпуск 2.jpg"; "### Отпуск" → "001 Отпуск.jpg" (число # — ширина номера).
     * Без # — как в Проводнике: "Отпуск (1).jpg", "Отпуск (2).jpg".
     */
    fun template(items: List<FileItem>, template: String, start: Int = 1): List<String> {
        val run = Regex("#+").find(template)
        return items.mapIndexed { i, item ->
            val n = start + i
            val base = if (run != null) {
                template.replaceRange(run.range, n.toString().padStart(run.value.length, '0'))
            } else {
                "${template.trim()} ($n)"
            }
            base.trim() + Names.split(item.name, item.isDirectory).second
        }
    }

    /** Замена подстроки в имени (без расширения, если [includeExtension] = false). */
    fun replace(items: List<FileItem>, find: String, replacement: String, ignoreCase: Boolean, includeExtension: Boolean = false): List<String> =
        items.map { item ->
            if (find.isEmpty()) return@map item.name
            if (includeExtension) {
                item.name.replace(find, replacement, ignoreCase)
            } else {
                val (base, ext) = Names.split(item.name, item.isDirectory)
                base.replace(find, replacement, ignoreCase) + ext
            }
        }

    /**
     * Ошибки для каждого нового имени (null — всё хорошо): недопустимые символы и совпадения
     * с другими новыми именами или с объектами, которые остаются в папке ([others]).
     */
    fun problems(newNames: List<String>, oldNames: List<String>, others: Set<String>): List<String?> {
        val counts = newNames.groupingBy { it.lowercase() }.eachCount()
        val untouched = others.map { it.lowercase() }.toSet() - oldNames.map { it.lowercase() }.toSet()
        return newNames.map { name ->
            Names.validate(name)
                ?: if (counts.getValue(name.lowercase()) > 1) "Имя повторяется"
                else if (name.lowercase() in untouched) "Такой объект уже есть"
                else null
        }
    }
}
