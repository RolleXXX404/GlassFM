package app.glassfm.core.model

object Names {
    // Для создаваемых автоматически имён оставляем запас, как у partName и .trashinfo.
    private const val GENERATED_BYTES = 254
    private val compound = listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst")

    /** Символы, которые не принимает FAT/exFAT (SD-карты, флешки) — запрещаем везде, чтобы копия не ломалась. */
    private const val FORBIDDEN = "/\\:*?\"<>|"

    /** null — имя годится, иначе — что с ним не так. */
    fun validate(name: String): String? = when {
        name.isBlank() -> "Имя не может быть пустым"
        name == "." || name == ".." -> "Недопустимое имя"
        name.any { it in FORBIDDEN || it.code < 32 } -> "Нельзя использовать символы  \\ / : * ? \" < > |"
        name.endsWith(' ') || name.endsWith('.') -> "Имя не может заканчиваться пробелом или точкой"
        name.length > 255 || name.toByteArray().size > 255 -> "Слишком длинное имя"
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
        for (suffix in compound) {
            if (name.length > suffix.length && name.endsWith(suffix, ignoreCase = true)) {
                return name.dropLast(suffix.length) to name.takeLast(suffix.length)
            }
        }
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) name to "" else name.substring(0, dot) to name.substring(dot)
    }

    /** "отчёт (2).pdf" */
    fun numbered(name: String, n: Int, isDirectory: Boolean): String {
        val (base, ext) = split(name, isDirectory)
        return suffixed(base, ext, " ($n)")
    }

    /** Укорачиваем только придуманное имя копии. Оставляем расширение целиком,
     * пока оно само с суффиксом помещается вместе хотя бы с одним байтом имени. */
    private fun suffixed(base: String, ext: String, suffix: String): String {
        if (base.length + ext.length + suffix.length <= GENERATED_BYTES / 3) return base + suffix + ext
        val space = GENERATED_BYTES - suffix.toByteArray().size
        val extensionSize = ext.toByteArray().size
        val keep = extensionSize < space
        val stem = if (keep) base else base + ext
        val budget = if (keep) space - extensionSize else space
        var index = 0
        var bytes = 0
        while (index < stem.length) {
            val cp = stem.codePointAt(index)
            bytes += when {
                cp < 0x80 -> 1
                cp < 0x800 -> 2
                cp < 0x10000 -> 3
                else -> 4
            }
            if (bytes > budget) break
            index += Character.charCount(cp)
        }
        val end = textBoundary(stem, 0, index)
        val prefix = if (end > 0) stem.substring(0, end) else "_"
        return prefix + suffix + if (keep) ext else ""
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
            val candidate = suffixed(base, ext, if (i == 1) " (копия)" else " (копия $i)")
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
