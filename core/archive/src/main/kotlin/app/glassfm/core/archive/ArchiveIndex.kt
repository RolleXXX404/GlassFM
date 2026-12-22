package app.glassfm.core.archive

import java.io.IOException

/** Один путь — одна строка панели и одна запись для открытия. Порядок внутри папки сохраняется. */
internal class ArchiveIndex(raw: List<ArchiveEntry>, checkpoint: () -> Unit) {
    private val folders = HashMap<String, LinkedHashMap<String, ArchiveEntry>>()
    val entries: List<ArchiveEntry>

    init {
        var unique: ArrayList<ArchiveEntry>? = null
        for ((i, entry) in raw.withIndex()) {
            checkpoint()
            val path = entry.path
            if (path.isEmpty() || path == "." || path == "..") throw IOException("Недопустимое имя записи в архиве")
            val group = folders.getOrPut(path.substringBeforeLast('/', "")) { LinkedHashMap(4) }
            val previous = group.putIfAbsent(path, entry)
            when {
                previous == null -> unique?.add(entry)
                // Некоторые архиваторы повторно объявляют одну папку перед разными файлами.
                previous.isDirectory && entry.isDirectory -> if (unique == null) unique = ArrayList(raw.subList(0, i))
                else -> throw IOException("В архиве несколько записей с путём «$path» — проверьте архив")
            }
        }
        for (parent in folders.keys) {
            checkpoint()
            if (parent.isNotEmpty() && get(parent)?.isDirectory != true) {
                throw IOException("В архиве «$parent» используется как файл и как папка")
            }
        }
        entries = unique ?: raw
    }

    operator fun get(path: String): ArchiveEntry? = folders[path.substringBeforeLast('/', "")]?.get(path)

    fun children(parent: String): Collection<ArchiveEntry> = folders[parent]?.values.orEmpty()

    /** Исключаем перекрытия выбранных ветвей до чтения данных. Соседняя папка с общим
     * началом имени не входит в выборку. Порядок распаковки задаётся проходом архиватора. */
    fun select(selection: List<String>?, base: String, checkpoint: () -> Unit): MutableMap<String, ArchiveEntry> {
        if (base.isNotEmpty() && get(base)?.isDirectory != true) throw IOException("Папка не найдена в архиве")
        val prefix = if (base.isEmpty()) "" else "$base/"
        val selected = HashMap<String, ArchiveEntry>()
        if (selection == null) {
            for (entry in entries) {
                checkpoint()
                if (entry.path.startsWith(prefix)) selected[entry.path] = entry
            }
            return selected
        }
        val stack = ArrayDeque<ArchiveEntry>()
        for (path in selection) {
            checkpoint()
            if (!path.startsWith(prefix)) throw IOException("Запись вне выбранной папки архива")
            stack.add(get(path) ?: throw IOException("Запись «$path» не найдена в архиве"))
        }
        while (stack.isNotEmpty()) {
            checkpoint()
            val entry = stack.removeLast()
            if (selected.putIfAbsent(entry.path, entry) != null) continue
            if (entry.isDirectory) stack.addAll(children(entry.path))
        }
        return selected
    }
}

/** Между оглавлением и проходом по данным нельзя незаметно подменить тип или размер. */
internal fun ArchiveEntry.checkHeader(expected: ArchiveEntry) {
    if (isDirectory != expected.isDirectory || (!isDirectory &&
        (sizeKnown != expected.sizeKnown || size != expected.size || crc32 != expected.crc32 || encrypted != expected.encrypted))
    ) {
        throw IOException("Запись «$name» изменилась во время чтения — откройте архив заново")
    }
}
