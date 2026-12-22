package app.glassfm.core.network

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.Closeable
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyStore
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Маленький WebDAV-сервер для тестов (JDK HttpServer поверх папки): PROPFIND (Depth 0/1), GET,
 * PUT, DELETE, MKCOL, MOVE, PROPPATCH; Basic-авторизация. [requireLength] — как Яндекс.Диск:
 * PUT без Content-Length отвергается (411). [hrefPrefix] — как за обратным прокси: в ответах
 * адреса с лишним префиксом. [tls] — хранилище PKCS12 с ключом (тогда HTTPS, см. NetworkVfsTest.keystore).
 */
class TestDavServer(
    private val root: File,
    private val user: String,
    private val password: String,
    private val requireLength: Boolean = false,
    private val hrefPrefix: String = "",
    tls: File? = null,
    private val omitLength: Boolean = false,
) : Closeable {
    private val server: HttpServer = if (tls == null) {
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    } else {
        HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            val store = KeyStore.getInstance("PKCS12").apply { tls.inputStream().use { load(it, PASS) } }
            val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, PASS) }
            httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) })
        }
    }
    val port: Int get() = server.address.port
    @Volatile var chunkedPuts = 0

    /** Методы, после которых сервер выполнит запрос, но оборвёт связь, не ответив (по разу). */
    val dropAfter: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private class Drop : RuntimeException()

    init {
        server.createContext("/") { ex -> handle(ex) }
        server.executor = Executors.newFixedThreadPool(4)
        server.start()
    }

    override fun close() = server.stop(0)

    private val silent = ThreadLocal.withInitial { false }

    private fun send(ex: HttpExchange, code: Int, body: ByteArray? = null, type: String = "application/xml; charset=utf-8") {
        if (silent.get()) return
        if (body != null) ex.responseHeaders.add("Content-Type", type)
        ex.sendResponseHeaders(code, body?.size?.toLong() ?: -1)
        body?.let { ex.responseBody.write(it) }
        ex.close()
    }

    private fun fileOf(rawPath: String): File =
        File(root, rawPath.split('/').filter { it.isNotEmpty() }.joinToString("/") { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") })

    private fun href(f: File): String {
        val rel = f.relativeTo(root).path.split('/').filter { it.isNotEmpty() }
        return hrefPrefix + "/" + rel.joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } + if (f.isDirectory && rel.isNotEmpty()) "/" else ""
    }

    private fun response(f: File): String {
        val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(f.lastModified()).atOffset(ZoneOffset.UTC))
        val type = when {
            f.isDirectory -> "<d:resourcetype><d:collection/></d:resourcetype>"
            omitLength -> "<d:resourcetype/>"
            else -> "<d:resourcetype/><d:getcontentlength>${f.length()}</d:getcontentlength>"
        }
        // Как Nextcloud: у папки размера нет — отдельный propstat 404 (его значения не берутся).
        val missing = if (f.isDirectory) "<d:propstat><d:prop><d:getcontentlength>999</d:getcontentlength></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat>" else ""
        return "<d:response><d:href>${href(f)}</d:href><d:propstat><d:prop>$type<d:getlastmodified>$date</d:getlastmodified></d:prop>" +
            "<d:status>HTTP/1.1 200 OK</d:status></d:propstat>$missing</d:response>"
    }

    private fun handle(ex: HttpExchange) {
        try {
            // OPTIONS — без пароля, как у большинства серверов: по заголовку DAV клиент узнаёт WebDAV.
            if (ex.requestMethod == "OPTIONS") {
                ex.responseHeaders.add("DAV", "1, 2")
                ex.responseHeaders.add("Allow", "OPTIONS, GET, PUT, DELETE, PROPFIND, PROPPATCH, MKCOL, MOVE")
                ex.responseHeaders.add("Server", "TestDav/1.0")
                send(ex, 200)
                return
            }
            val expected = "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray())
            if (ex.requestHeaders.getFirst("Authorization") != expected) {
                ex.responseHeaders.add("WWW-Authenticate", "Basic realm=\"test\"")
                send(ex, 401)
                return
            }
            val f = fileOf(ex.requestURI.rawPath)
            if (ex.requestMethod in dropAfter) {
                // Выполнить как обычно, но ответ «потерять».
                silent.set(true)
                try {
                    handleMethod(ex, f)
                } finally {
                    silent.set(false)
                }
                dropAfter.remove(ex.requestMethod)
                throw Drop()
            }
            handleMethod(ex, f)
        } catch (e: Drop) {
            throw e
        } catch (e: Exception) {
            runCatching { send(ex, 500) }
        }
    }

    private fun handleMethod(ex: HttpExchange, f: File) {
        run {
            when (ex.requestMethod) {
                "PROPFIND" -> {
                    ex.requestBody.readBytes()
                    if (!f.exists()) return send(ex, 404)
                    val depth = ex.requestHeaders.getFirst("Depth") ?: "1"
                    val list = if (depth == "1" && f.isDirectory) listOf(f) + f.listFiles().orEmpty().sortedBy { it.name } else listOf(f)
                    val xml = """<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:">""" + list.joinToString("") { response(it) } + "</d:multistatus>"
                    send(ex, 207, xml.toByteArray())
                }
                "GET" -> if (f.isFile) send(ex, 200, f.readBytes(), "application/octet-stream") else send(ex, 404)
                "PUT" -> {
                    val length = ex.requestHeaders.getFirst("Content-Length")
                    if (length == null) chunkedPuts++
                    if (requireLength && length == null) {
                        ex.requestBody.readBytes()
                        return send(ex, 411)
                    }
                    if (ex.requestHeaders.getFirst("If-None-Match") == "*" && f.exists()) return send(ex, 412)
                    if (f.parentFile?.isDirectory != true) return send(ex, 409)
                    val existed = f.exists()
                    f.writeBytes(ex.requestBody.readBytes())
                    send(ex, if (existed) 204 else 201)
                }
                "DELETE" -> if (f.exists()) {
                    f.deleteRecursively()
                    send(ex, 204)
                } else {
                    send(ex, 404)
                }
                "MKCOL" -> when {
                    f.exists() -> send(ex, 405)
                    f.parentFile?.isDirectory != true -> send(ex, 409)
                    else -> {
                        f.mkdir()
                        send(ex, 201)
                    }
                }
                "MOVE" -> {
                    val dest = fileOf(URI(ex.requestHeaders.getFirst("Destination")).rawPath)
                    val overwrite = ex.requestHeaders.getFirst("Overwrite") != "F"
                    when {
                        !f.exists() -> send(ex, 404)
                        dest.exists() && !overwrite -> send(ex, 412)
                        dest.parentFile?.isDirectory != true -> send(ex, 409)
                        else -> {
                            if (dest.exists()) dest.deleteRecursively()
                            f.renameTo(dest)
                            send(ex, 201)
                        }
                    }
                }
                "PROPPATCH" -> {
                    ex.requestBody.readBytes()
                    send(ex, 207, """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"/>""".toByteArray())
                }
                else -> send(ex, 405)
            }
        }
    }

    private companion object {
        /** Пароль хранилища из NetworkVfsTest.keystore. */
        val PASS = "secret".toCharArray()
    }
}
