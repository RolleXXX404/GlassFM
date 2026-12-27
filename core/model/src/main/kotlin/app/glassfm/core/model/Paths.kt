package app.glassfm.core.model

/**
 * Пути без java.io: локальные ("/storage/emulated/0/Download") и сетевые
 * ("sftp://user@host:22/home/user"). У сетевого пути корень — "схема://сервер/".
 */
object Paths {
    fun isRemote(path: String): Boolean = "://" in path

    /** "sftp://user@host:22" для сетевого пути, "" для локального. */
    fun authorityPrefix(path: String): String {
        val schemeEnd = path.indexOf("://")
        if (schemeEnd < 0) return ""
        val slash = path.indexOf('/', schemeEnd + 3)
        return if (slash < 0) path else path.substring(0, slash)
    }

    /** Часть пути после сервера: всегда начинается с '/'. */
    private fun localPart(path: String): String {
        val prefix = authorityPrefix(path)
        val rest = path.substring(prefix.length)
        return rest.ifEmpty { "/" }
    }

    fun isRoot(path: String): Boolean = localPart(path).trimEnd('/').isEmpty()

    fun parent(path: String): String? {
        if (isRoot(path)) return null
        val prefix = authorityPrefix(path)
        val local = localPart(path).trimEnd('/')
        val cut = local.lastIndexOf('/')
        val parentLocal = if (cut <= 0) "/" else local.substring(0, cut)
        return if (prefix.isEmpty()) parentLocal else prefix + parentLocal
    }

    fun name(path: String): String {
        if (isRoot(path)) {
            val prefix = authorityPrefix(path)
            return if (prefix.isEmpty()) "/" else prefix.substringAfter("://").substringAfter('@')
        }
        return localPart(path).trimEnd('/').substringAfterLast('/')
    }

    fun join(dir: String, name: String): String =
        if (dir.endsWith('/')) dir + name else "$dir/$name"

    /** true, если [path] лежит внутри [ancestor] (сам [ancestor] — нет). */
    fun isInside(path: String, ancestor: String): Boolean {
        val a = ancestor.trimEnd('/')
        return path.length > a.length + 1 && path[a.length] == '/' && path.startsWith(a)
    }

    fun isSameOrInside(path: String, ancestor: String): Boolean = path == ancestor || isInside(path, ancestor)

    /** Другие имена памяти устройства: под ними не узнаются корзина, подписи томов и закладки. */
    private val homeAliases = listOf("/sdcard", "/storage/self/primary", "/mnt/sdcard", "/mnt/user/0/primary")

    /** Имена основной памяти одинаково распознаются при вводе пути и выборе файловой системы. */
    fun expandHomeAlias(local: String, home: String): String {
        val alias = homeAliases.firstOrNull { isSameOrInside(local, it) } ?: return local
        return home.trimEnd('/') + local.removePrefix(alias)
    }

    /**
     * Путь, введённый человеком или пришедший из другого приложения: «~» и синонимы
     * памяти («/sdcard»…) — к [home], «.» и «..» схлопываются (выше корня не поднимают),
     * лишние '/' убираются. Относительный путь отсчитывается от [base].
     */
    fun normalize(input: String, home: String, base: String = home): String {
        val text = input.trim()
        val absolute = when {
            text.isEmpty() || text == "~" -> home
            text.startsWith("~/") -> home.trimEnd('/') + text.substring(1)
            isRemote(text) || text.startsWith("/") -> text
            else -> join(base, text)
        }
        val prefix = authorityPrefix(absolute)
        val parts = ArrayList<String>()
        for (segment in localPart(absolute).split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += segment
            }
        }
        val local = "/" + parts.joinToString("/")
        if (prefix.isNotEmpty()) return prefix + local
        return expandHomeAlias(local, home)
    }

    /** Путь [path] с заменой начала [from] на [to] (для отмены перемещений вложенных объектов). */
    fun rebase(path: String, from: String, to: String): String =
        if (path == from) to else to.trimEnd('/') + path.substring(from.trimEnd('/').length)
}

data class Crumb(val label: String, val path: String)

/**
 * Хлебные крошки: начинаются с самого длинного известного корня ([roots]: путь → подпись),
 * иначе — с "/" («Корень») или с сервера для сетевых путей.
 */
fun breadcrumbs(path: String, roots: Map<String, String>): List<Crumb> {
    val root = roots.keys.filter { Paths.isSameOrInside(path, it) }.maxByOrNull { it.length }
    val out = ArrayList<Crumb>()
    val start: String
    if (root != null) {
        out += Crumb(roots.getValue(root), root)
        start = root
    } else if (Paths.isRemote(path)) {
        start = Paths.authorityPrefix(path) + "/"
        out += Crumb(Paths.name(start), start)
    } else {
        start = "/"
        out += Crumb("Корень", "/")
    }
    if (path == start || path.trimEnd('/') == start.trimEnd('/')) return out
    var current = start.trimEnd('/')
    for (segment in path.substring(current.length).split('/').filter { it.isNotEmpty() }) {
        current = "$current/$segment"
        out += Crumb(segment, current)
    }
    return out
}
