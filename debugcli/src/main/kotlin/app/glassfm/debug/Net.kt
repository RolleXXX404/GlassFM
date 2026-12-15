package app.glassfm.debug

import app.glassfm.core.model.Paths
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.network.NetworkFileSystems
import java.io.File
import java.net.URLDecoder
import java.nio.file.Files
import kotlin.random.Random

/**
 * Сетевая папка тем же кодом, что в приложении: подключение (с текстом ошибки для человека),
 * список, по --write — запись, чтение и удаление пробного файла. Ключи серверов — во временном
 * known_hosts: проверка не трогает ключи приложения.
 */
object Net {
    fun run(report: Report, url: String, args: Args) {
        val server = parse(url, args.str("password").orEmpty())
        val known = Files.createTempFile("glassfm-known", ".txt").toFile()
        try {
            val net = NetworkFileSystems({ listOf(server) }, known)
            report.check("net.connect", "Подключение к ${server.title} (${server.protocol.label})") { c ->
                c.details["url"] = server.startUrl
                if (server.protocol == Protocol.FTP) c.warn("NET-004", "FTP передаёт пароль и данные открытым текстом")
                val t0 = System.nanoTime()
                val items = try {
                    net.vfsFor(server.startUrl).list(server.startUrl)
                } catch (e: Exception) {
                    c.error("NET-001", e.message ?: e.javaClass.simpleName)
                    return@check
                }
                val ms = (System.nanoTime() - t0) / 1_000_000
                c.details["first_list_ms"] = ms
                c.details["entries"] = items.size
                if (ms > 1_000) c.info("NET-005", "Подключение и первый список — $ms мс")
                val t1 = System.nanoTime()
                runCatching { net.vfsFor(server.startUrl).list(server.startUrl) }.onFailure { c.error("NET-002", "Повторный список: ${it.message}") }
                c.details["second_list_ms"] = (System.nanoTime() - t1) / 1_000_000
                report.data = items.map { mapOf("name" to it.name, "dir" to it.isDirectory, "size" to it.sizeBytes, "modified" to it.modifiedMs) }
                items.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).take(50).forEach {
                    Out.line("  " + (if (it.isDirectory) "папка    " else it.sizeBytes.toString().padStart(9)) + "  " + it.name)
                }
                if (args.has("write")) write(c, net, server)
            }
        } finally {
            known.delete()
            File(known.path + ".tmp").delete()
        }
    }

    private fun write(c: Check, net: NetworkFileSystems, server: RemoteServer) {
        val path = Paths.join(server.startUrl, ".glassfm-debug-${System.currentTimeMillis()}.bin")
        val data = Random(1).nextBytes(300_000)
        val vfs = net.vfsFor(path)
        try {
            val t0 = System.nanoTime()
            vfs.openWrite(path).use { it.write(data) }
            val back = vfs.openRead(path).use { it.readBytes() }
            val ms = (System.nanoTime() - t0) / 1_000_000
            c.details["write_read_300k_ms"] = ms
            if (!back.contentEquals(data)) c.error("NET-003", "Прочитано ${back.size} байт, записано ${data.size}, содержимое " + if (back.size == data.size) "другое" else "обрезано")
            val stat = vfs.stat(path)
            if (stat?.sizeBytes != data.size.toLong()) c.error("NET-003", "Размер на сервере ${stat?.sizeBytes}, ожидалось ${data.size}")
        } catch (e: Exception) {
            c.error("NET-003", "Запись/чтение: ${e.message}")
        } finally {
            runCatching { vfs.delete(path) }.onFailure { c.warn("NET-003", "Пробный файл не удалился: $path") }
        }
    }

    /** sftp://user@host:port/path → RemoteServer. */
    fun parse(url: String, password: String): RemoteServer {
        val scheme = url.substringBefore("://", "").lowercase()
        val protocol = Protocol.entries.firstOrNull { it.scheme == scheme } ?: throw UsageError("Адрес вида sftp|smb|ftp|ftps|dav|davs://[пользователь@]сервер[:порт]/путь")
        val rest = url.substringAfter("://")
        val authority = rest.substringBefore('/')
        val path = rest.substringAfter('/', "")
        val user = authority.substringBefore('@', "").let { URLDecoder.decode(it, "UTF-8") }
        val hostPort = authority.substringAfter('@')
        val host = hostPort.substringBefore(':').ifEmpty { throw UsageError("Нет сервера в адресе") }
        val port = hostPort.substringAfter(':', "").toIntOrNull() ?: protocol.defaultPort
        return RemoteServer("debug", protocol, host, port, user, password, path)
    }
}
