package app.glassfm.core.network.discovery

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Кто отвечает на открытом порту — по первым байтам, как это делают сканеры: SSH и FTP
 * представляются сами, HTTP-сервер спрашиваем OPTIONS (WebDAV отвечает заголовком DAV).
 * Ни паролей, ни данных по этим соединениям не идёт.
 */
internal object Probes {
    /** SSH: строка «SSH-2.0-OpenSSH_9.6p1 Debian-3» → «OpenSSH 9.6p1». null — не SSH. */
    fun ssh(address: InetSocketAddress, timeoutMs: Int): String? = connect(address, timeoutMs) { s ->
        val input = s.getInputStream()
        // До строки версии сервер вправе прислать другие строки (RFC 4253 §4.2).
        repeat(8) {
            val line = readLine(input) ?: return@connect null
            if (line.startsWith("SSH-")) return@connect software(line.substringAfter('-').substringAfter('-'))
        }
        null
    }

    private fun software(id: String): String {
        val token = id.substringBefore(' ').trim()
        val (name, version) = if ('_' in token) token.substringBefore('_') to token.substringAfter('_') else token to ""
        val pretty = name.replaceFirstChar { it.uppercase() }
        return listOf(pretty, version).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** FTP: приветствие «220 …» и согласие на AUTH TLS (тогда это FTPS). null — не FTP. */
    fun ftp(address: InetSocketAddress, timeoutMs: Int): Pair<Boolean, String?>? = connect(address, timeoutMs) { s ->
        val input = s.getInputStream()
        val greeting = reply(input) ?: return@connect null
        if (!greeting.startsWith("220")) return@connect null
        s.getOutputStream().apply {
            write("AUTH TLS\r\n".toByteArray())
            flush()
        }
        val tls = reply(input)?.startsWith("234") == true
        tls to VERSION.find(greeting.drop(4))?.value
    }

    /** «vsFTPd 3.0.5», «ProFTPD 1.3.8»: имя программы и версия — остальное в приветствии шум. */
    private val VERSION = Regex("""[A-Za-z][\w.-]*[ /]v?\d+(\.\d+)+\w*""")

    /** Последняя строка многострочного ответа FTP («220-…», …, «220 …»). */
    private fun reply(input: InputStream): String? {
        repeat(32) {
            val line = readLine(input) ?: return null
            if (line.length >= 4 && line[3] == ' ' && line.take(3).all(Char::isDigit)) return line
            if (line.length == 3 && line.all(Char::isDigit)) return line
        }
        return null
    }

    /** Ответ HTTP-сервера: WebDAV ли он и что за программа (заголовок Server, продукт Nextcloud). */
    data class Http(val dav: Boolean, val server: String?, val nextcloud: String?, val tlsRejected: Boolean = false)

    /**
     * WebDAV: OPTIONS / → заголовок DAV. Nextcloud/ownCloud отвечают WebDAV не в корне,
     * их узнаём по /status.php. По HTTPS — сертификат проверяется системой; самоподписанный
     * (домашний NAS) — [Http.tlsRejected]: сервер есть, но что он такое, не спрашиваем.
     */
    fun http(address: InetSocketAddress, tls: Boolean, timeoutMs: Int): Http? {
        val options = try {
            request(address, tls, timeoutMs, "OPTIONS", "/")
        } catch (_: SSLException) {
            return Http(dav = false, server = null, nextcloud = null, tlsRejected = true)
        } ?: return null
        if (options.headers.containsKey("dav")) return Http(true, options.headers["server"], null)
        val status = runCatching { request(address, tls, timeoutMs, "GET", "/status.php") }.getOrNull()
        val product = status?.takeIf { it.code == 200 && "\"installed\"" in it.body }?.let {
            Regex(""""productname"\s*:\s*"([^"]{1,40})"""").find(it.body)?.groupValues?.get(1) ?: "Nextcloud"
        }
        return Http(false, options.headers["server"], product)
    }

    private class Response(val code: Int, val headers: Map<String, String>, val body: String)

    private fun request(address: InetSocketAddress, tls: Boolean, timeoutMs: Int, method: String, path: String): Response? {
        val socket = Socket()
        return try {
            socket.connect(address, timeoutMs)
            socket.soTimeout = timeoutMs
            val s = if (tls) {
                ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(socket, address.hostString, address.port, true) as SSLSocket).apply { startHandshake() }
            } else {
                socket
            }
            val host = address.address.hostAddress
            s.getOutputStream().apply {
                write("$method $path HTTP/1.1\r\nHost: $host:${address.port}\r\nUser-Agent: GlassFM\r\nAccept: */*\r\nConnection: close\r\n\r\n".toByteArray())
                flush()
            }
            val raw = readUpTo(s.getInputStream(), 16 * 1024)
            val text = String(raw, Charsets.ISO_8859_1)
            val head = text.substringBefore("\r\n\r\n")
            val status = head.substringBefore("\r\n")
            if (!status.startsWith("HTTP/")) return null
            val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: return null
            val headers = head.split("\r\n").drop(1).mapNotNull { line ->
                val i = line.indexOf(':')
                if (i <= 0) null else line.take(i).trim().lowercase() to line.substring(i + 1).trim()
            }.toMap()
            Response(code, headers, String(raw, Charsets.UTF_8).substringAfter("\r\n\r\n", ""))
        } catch (e: SSLException) {
            throw e
        } catch (_: IOException) {
            null
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun <T> connect(address: InetSocketAddress, timeoutMs: Int, block: (Socket) -> T?): T? {
        val socket = Socket()
        return try {
            socket.connect(address, timeoutMs)
            socket.soTimeout = timeoutMs
            block(socket)
        } catch (_: IOException) {
            null
        } finally {
            runCatching { socket.close() }
        }
    }

    /** Строка до \n (без \r), не длиннее 1 КБ; конец потока — null. */
    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (out.size() < 1024) {
            val b = input.read()
            if (b < 0) return if (out.size() > 0) out.toString(Charsets.UTF_8) else null
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString(Charsets.UTF_8)
    }

    private fun readUpTo(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        try {
            while (out.size() < limit) {
                val n = input.read(buf, 0, minOf(buf.size, limit - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
        } catch (_: IOException) {
            // Таймаут чтения после заголовков: что успели — то и разбираем.
        }
        return out.toByteArray()
    }
}
