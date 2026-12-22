package app.glassfm.core.model

import java.net.URLEncoder

enum class Protocol(val scheme: String, val label: String, val defaultPort: Int) {
    SFTP("sftp", "SFTP (SSH)", 22),
    SMB("smb", "SMB (Windows, NAS)", 445),
    FTP("ftp", "FTP", 21),
    FTPS("ftps", "FTPS (FTP с TLS)", 21),
    WEBDAV("dav", "WebDAV", 80),
    WEBDAVS("davs", "WebDAV (HTTPS)", 443),
}

/**
 * Сетевая папка, как «Подключить сетевой диск» в Проводнике. Пути внутри неё — URL вида
 * "sftp://user@host:2222/home/user"; по началу пути ([authority]) находится сервер.
 * Для SMB [path] начинается с имени общей папки: "Public/Фото".
 */
data class RemoteServer(
    val id: String,
    val protocol: Protocol,
    val host: String,
    val port: Int = protocol.defaultPort,
    val user: String = "",
    val password: String = "",
    val path: String = "",
    val label: String = "",
    /** Домен Windows для SMB (необязательно). */
    val domain: String = "",
    /**
     * WebDAV по HTTPS: сертификат, не подтверждённый центрами (самоподписанный у NAS), принимается
     * и запоминается при первом подключении. FTPS так делает всегда — у FTP-серверов иначе не бывает.
     */
    val allowSelfSigned: Boolean = false,
) {
    val authority: String
        get() = buildString {
            append(protocol.scheme).append("://")
            if (user.isNotEmpty()) append(URLEncoder.encode(user, "UTF-8").replace("+", "%20")).append('@')
            append(host.lowercase())
            if (port != protocol.defaultPort) append(':').append(port)
        }

    val rootUrl: String get() = "$authority/"

    /** С чего открывать: корень или указанная папка. */
    val startUrl: String get() = path.trim('/').let { if (it.isEmpty()) rootUrl else "$authority/$it" }

    val title: String get() = label.ifBlank { if (user.isNotEmpty()) "$user@$host" else host }

    // Объект входит в состояния экранов и сообщения об ошибках тестов.
    override fun toString() = "RemoteServer(protocol=$protocol, port=$port)"
}

/**
 * Адрес, вставленный целиком в поле «сервер»: ссылка из настроек Nextcloud
 * ("https://cloud.example.com/remote.php/dav/files/me/"), "sftp://me@nas:2222/home",
 * путь Windows "\\NAS\Public\Фото". Раскладывается по полям диалога подключения.
 */
data class ServerAddress(
    val protocol: Protocol,
    val host: String,
    /** null — порт по умолчанию для протокола. */
    val port: Int?,
    val user: String,
    val password: String,
    val path: String,
) {
    override fun toString() = "ServerAddress(protocol=$protocol, port=$port)"

    companion object {
        private val SCHEMES = mapOf(
            "http" to Protocol.WEBDAV, "dav" to Protocol.WEBDAV, "webdav" to Protocol.WEBDAV,
            "https" to Protocol.WEBDAVS, "davs" to Protocol.WEBDAVS, "webdavs" to Protocol.WEBDAVS,
            "sftp" to Protocol.SFTP, "ssh" to Protocol.SFTP,
            "smb" to Protocol.SMB, "cifs" to Protocol.SMB,
            "ftp" to Protocol.FTP, "ftps" to Protocol.FTPS, "ftpes" to Protocol.FTPS,
        )

        /** null — это не ссылка (просто имя или IP), поле остаётся как есть. */
        fun parse(text: String): ServerAddress? {
            val t = text.trim()
            if (t.startsWith("\\\\")) {
                val parts = t.trimStart('\\').split('\\').filter { it.isNotEmpty() }
                val host = parts.firstOrNull()?.takeIf(::validHost) ?: return null
                return ServerAddress(Protocol.SMB, host, null, "", "", parts.drop(1).joinToString("/"))
            }
            val scheme = t.substringBefore("://", "").lowercase()
            val protocol = SCHEMES[scheme] ?: return null
            val rest = t.substringAfter("://")
            val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
            val rawPath = rest.substring(authority.length).substringBefore('?').substringBefore('#')
            val userInfo = authority.substringBeforeLast('@', "")
            val hostPort = authority.substringAfterLast('@')
            val host: String
            val portText: String?
            if (hostPort.startsWith("[")) {
                val end = hostPort.indexOf(']')
                if (end <= 1) return null
                host = hostPort.substring(1, end)
                if (':' !in host) return null
                val tail = hostPort.substring(end + 1)
                if (tail.isNotEmpty() && !tail.startsWith(':')) return null
                portText = tail.takeIf { it.isNotEmpty() }?.drop(1)
            } else {
                host = hostPort.substringBefore(':')
                portText = if (':' in hostPort) hostPort.substringAfter(':') else null
            }
            if (!validHost(host)) return null
            val port = portText?.let { explicit ->
                if (explicit.any { it !in '0'..'9' }) return null
                val number = explicit.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                number.takeUnless { it == protocol.defaultPort }
            }
            val path = rawPath.split('/').filter { it.isNotEmpty() }.joinToString("/") { decode(it) }
            return ServerAddress(protocol, host, port, decode(userInfo.substringBefore(':')), decode(userInfo.substringAfter(':', "")), path)
        }

        fun validHost(value: String): Boolean {
            if (value.isBlank() || value.any { it.isWhitespace() || it.isISOControl() || it in "/\\@?#[]" }) return false
            // С двоеточием здесь допустим только IPv6. Разбор URI не выполняет сетевых запросов.
            return ':' !in value || runCatching { java.net.URI("http://[$value]/").host != null }.getOrDefault(false)
        }

        private fun decode(s: String): String =
            runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    }
}
