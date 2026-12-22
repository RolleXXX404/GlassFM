package app.glassfm.core.network

import app.glassfm.core.fs.Vfs
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.internal.tls.OkHostnameVerifier
import okio.BufferedSink
import okio.Pipe
import okio.buffer
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.URI
import java.net.URLDecoder
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSession
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.xml.parsers.SAXParserFactory

/**
 * WebDAV (RFC 4918): Яндекс.Диск, Nextcloud/ownCloud, Synology/QNAP, Apache mod_dav, rclone.
 * Путь: dav[s]://пользователь@сервер:порт/путь → http[s]://сервер:порт/путь.
 *
 * Чтение — PROPFIND (Depth 0/1) и GET; запись — PUT потоком (размер известен — с Content-Length:
 * Яндекс.Диск иначе не принимает; неизвестен — сначала во временный файл); MKCOL, MOVE, DELETE.
 * Сертификат проверяется как в браузере; самоподписанный (домашний NAS) — только если в настройках
 * подключения разрешено, и тогда он запоминается при первом подключении, как ключ SSH.
 */
class WebDavVfs(private val server: RemoteServer, private val hostKeys: HostKeys) : Vfs {
    private val https = server.protocol == Protocol.WEBDAVS
    private val auth: String? = server.user.takeIf { it.isNotEmpty() }?.let { Credentials.basic(it, server.password, Charsets.UTF_8) }
    private val tlsId = HostKeys.tlsId(server.host, server.port)
    private val uploads = Executors.newCachedThreadPool { r -> Thread(r, "webdav-upload").apply { isDaemon = true } }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .apply {
            if (https) {
                val trust = SystemOrPinnedTrust(hostKeys, tlsId, server.allowSelfSigned)
                val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
                sslSocketFactory(ssl.socketFactory, trust)
                hostnameVerifier { host, session -> OkHostnameVerifier.verify(host, session) || trust.isPinned(session) }
            }
        }
        .build()

    /** Изменения OkHttp сам не повторяет: после обрыва сначала проверяем, сделано ли ([change]). */
    private val changes: OkHttpClient = client.newBuilder().retryOnConnectionFailure(false).build()

    /** Загрузка: большой файл сервер может проверять минутами, прежде чем ответить (Яндекс.Диск). */
    private val uploadsClient: OkHttpClient = changes.newBuilder().readTimeout(10, TimeUnit.MINUTES).build()

    fun close() {
        runCatching { client.connectionPool.evictAll() }
        runCatching { client.dispatcher.executorService.shutdown() }
        uploads.shutdown()
    }

    // ------------------------------------------------------------------ адреса

    private fun remoteSegments(path: String): List<String> =
        path.removePrefix(Paths.authorityPrefix(path)).split('/').filter { it.isNotEmpty() }

    private fun url(path: String, collection: Boolean = false): HttpUrl {
        val b = try {
            HttpUrl.Builder().scheme(if (https) "https" else "http").host(server.host).port(server.port)
        } catch (e: IllegalArgumentException) {
            throw NetError("Неверный адрес сервера: «${server.host}»", e)
        }
        remoteSegments(path).forEach { b.addPathSegment(it) }
        if (collection) b.addPathSegment("")
        return b.build()
    }

    private fun request(method: String, path: String, body: RequestBody? = null, collection: Boolean = false): Request.Builder =
        Request.Builder().url(url(path, collection)).method(method, body).apply { auth?.let { header("Authorization", it) } }

    // ------------------------------------------------------------------ выполнение

    /** Чтение: протухшее соединение из пула OkHttp переоткрывает сам — повтор чтения безвреден. */
    private fun <T> read(request: Request, handle: (Response) -> T): T {
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw explain(e)
        }
        return response.use { handled(it, handle) }
    }

    /**
     * Изменение вслепую не повторяется: если связь оборвалась уже после того, как сервер его
     * выполнил, повтор ответил бы «уже существует» или «не найдено». Поэтому после обрыва —
     * проверка [done]; повтор — только если не сделано (как у SFTP и SMB).
     */
    private fun change(request: Request, done: () -> Boolean, handle: (Response) -> Unit) {
        val response = try {
            changes.newCall(request).execute()
        } catch (e: IOException) {
            // До сервера запрос не дошёл (или это ответ TLS) — проверять нечего.
            if (e is SSLException || e is ConnectException || e is UnknownHostException || e is NoRouteToHostException) throw explain(e)
            val already = try {
                done()
            } catch (_: IOException) {
                throw explain(e)
            }
            if (already) return
            try {
                changes.newCall(request).execute()
            } catch (e2: IOException) {
                throw explain(e2)
            }
        }
        response.use { handled(it, handle) }
    }

    /** Обрыв посреди ответа (список ещё читается) — тоже по-человечески. */
    private fun <T> handled(r: Response, handle: (Response) -> T): T = try {
        handle(r)
    } catch (e: NetError) {
        throw e
    } catch (e: IOException) {
        throw explain(e)
    }

    private fun explain(e: IOException): IOException {
        val chain = generateSequence<Throwable>(e) { it.cause }.take(8).toList()
        if (chain.any { it is CertificateChangedException }) {
            return NetError("Сертификат сервера «${server.host}» изменился. Если его обновляли — удалите сервер в «Местах» и добавьте снова.", e)
        }
        if (chain.any { it is UntrustedCertificateException }) {
            return NetError(
                "Сертификат «${server.host}» не подтверждён (самоподписанный?). Если это ваш NAS — отметьте «Доверять самоподписанному сертификату» в настройках подключения.",
                e,
            )
        }
        return networkError(e, server.host)
    }

    private fun failure(r: Response, path: String, what: String? = null): IOException {
        val name = Paths.name(path)
        val text = when (r.code) {
            401 -> "Неверное имя пользователя или пароль для «${server.title}»" + if (server.host.contains("yandex")) " (для Яндекс.Диска нужен пароль приложения)" else ""
            403 -> "Сервер запретил доступ к «$name»"
            404 -> "Не найдено на сервере: $name"
            405 -> what ?: "Сервер не поддерживает это действие"
            409 -> "Нет папки, в которой лежит «$name»"
            412 -> "Уже существует: $name"
            413 -> "Файл «$name» слишком большой для сервера"
            423 -> "«$name» заблокирован другим пользователем"
            507 -> "На сервере нет места"
            in 500..599 -> "Ошибка сервера (${r.code}) — повторите позже"
            else -> "WebDAV: ${r.code} ${r.message}".trim()
        }
        return NetError(text)
    }

    // ------------------------------------------------------------------ PROPFIND

    private class Entry(val path: List<String>, val isDirectory: Boolean, val size: Long?, val modifiedMs: Long)

    private fun propfind(path: String, depth: Int, collection: Boolean): List<Entry>? {
        val body = PROPFIND_BODY.toRequestBody(XML)
        val req = request("PROPFIND", path, body, collection).header("Depth", depth.toString()).build()
        return read(req) { r ->
            when {
                r.code == 404 -> null
                r.code == 207 -> parse(r.body.byteStream())
                r.code == 200 && depth == 0 -> null
                else -> throw failure(r, path)
            }
        }
    }

    /**
     * Разбор ответа потоком (SAX): в папке Nextcloud бывают десятки тысяч файлов, и дерево
     * DOM всего ответа не поместилось бы в память. Свойства — из propstat со статусом 200
     * (у некоторых серверов рядом есть propstat 404 для отсутствующих свойств).
     */
    private fun parse(xml: InputStream): List<Entry> {
        val out = ArrayList<Entry>()
        val handler = object : DefaultHandler() {
            private val text = StringBuilder()
            private var collecting = false
            private var href: String? = null
            private var status = ""
            private var isDir = false
            private var size: Long? = null
            private var modified = 0L
            private var inPropstat = false
            private var propStatus = ""
            private var propDir = false
            private var propSize: Long? = null
            private var propModified: Long? = null

            // Внешние сущности и DTD чужого сервера (XXE) не загружаются: вместо них — пусто.
            override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                if (uri != DAV) return
                when (localName) {
                    "response" -> {
                        href = null
                        status = ""
                        isDir = false
                        size = null
                        modified = 0
                    }
                    "propstat" -> {
                        inPropstat = true
                        propStatus = ""
                        propDir = false
                        propSize = null
                        propModified = null
                    }
                    "collection" -> if (inPropstat) propDir = true
                    "href", "status", "getcontentlength", "getlastmodified" -> {
                        text.setLength(0)
                        collecting = true
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (collecting && text.length < 8192) text.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                if (uri != DAV) return
                val value = text.toString().trim()
                when (localName) {
                    "href" -> if (href == null) href = value
                    "status" -> if (inPropstat) propStatus = value else status = value
                    "getcontentlength" -> if (inPropstat) propSize = value.toLongOrNull()?.takeIf { it >= 0 }
                    "getlastmodified" -> if (inPropstat) propModified = parseDate(value)
                    "propstat" -> {
                        inPropstat = false
                        if (ok(propStatus)) {
                            if (propDir) isDir = true
                            propSize?.let { size = it }
                            propModified?.let { modified = it }
                        }
                    }
                    "response" -> {
                        val h = href
                        if (h != null && ok(status)) out += Entry(hrefSegments(h), isDir, if (isDir) 0 else size, modified)
                    }
                }
                collecting = false
            }

            private fun ok(status: String) = status.isEmpty() || " 200 " in "$status "
        }
        try {
            SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().parse(xml, handler)
        } catch (e: SAXException) {
            throw NetError("Сервер ответил не по протоколу WebDAV", e)
        }
        return out
    }

    private fun hrefSegments(href: String): List<String> {
        val raw = runCatching { URI(href).rawPath }.getOrNull() ?: href.substringBefore('?')
        return raw.split('/').filter { it.isNotEmpty() }.map { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
    }

    private fun parseDate(text: String): Long =
        runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrDefault(0L)

    private fun item(path: String, e: Entry, name: String = Paths.name(path)) = FileItem(
        path = path,
        name = name,
        isDirectory = e.isDirectory,
        sizeBytes = e.size ?: 0,
        sizeKnown = e.size != null,
        modifiedMs = e.modifiedMs,
    )

    // ------------------------------------------------------------------ Vfs

    override fun stat(path: String): FileItem? {
        if (remoteSegments(path).isEmpty()) return FileItem(path, Paths.name(path), isDirectory = true, sizeBytes = 0, modifiedMs = 0)
        val entries = propfind(path, 0, collection = false) ?: return null
        val self = entries.firstOrNull() ?: return null
        return item(path, self)
    }

    override fun list(path: String): List<FileItem> {
        val entries = propfind(path, 1, collection = true) ?: throw NetError("Папка не найдена на сервере: ${Paths.name(path)}")
        if (entries.isEmpty()) return emptyList()
        // Сама папка — самый короткий href (обычно первый). Сравнивать с нашим путём нельзя:
        // обратный прокси может добавлять к адресам свой префикс, но внутри ответа они согласованы.
        val own = remoteSegments(path)
        val self = entries.firstOrNull { it.path == own } ?: entries.minBy { it.path.size }
        return entries
            .filter { it !== self && it.path.size == self.path.size + 1 }
            .mapNotNull { e ->
                val name = e.path.last()
                // «..» и «/» в имени от чужого сервера увели бы копию за пределы папки.
                if (!Names.isSafeEntryName(name)) null else item(Paths.join(path, name), e, name)
            }
    }

    override fun mkdir(path: String) {
        change(request("MKCOL", path).build(), done = { stat(path)?.isDirectory == true }) { r ->
            when {
                r.isSuccessful -> Unit
                r.code == 405 -> throw NetError("Уже существует: ${Paths.name(path)}")
                else -> throw failure(r, path)
            }
        }
    }

    override fun createFile(path: String) {
        if (stat(path) != null) throw NetError("Уже существует: ${Paths.name(path)}")
        val req = request("PUT", path, ByteArray(0).toRequestBody(OCTET)).header("If-None-Match", "*").build()
        change(req, done = { stat(path) != null }) { r -> if (!r.isSuccessful) throw failure(r, path) }
    }

    override fun rename(from: String, to: String) {
        val target = stat(from)?.isDirectory == true
        val req = request("MOVE", from, collection = target)
            .header("Destination", url(to, collection = target).toString())
            .header("Overwrite", "F")
            .build()
        change(req, done = { stat(from) == null && stat(to) != null }) { r ->
            when {
                r.isSuccessful -> Unit
                r.code == 412 -> throw NetError("Уже существует: ${Paths.name(to)}")
                else -> throw failure(r, from)
            }
        }
    }

    override fun delete(path: String) {
        val dir = stat(path)?.isDirectory == true
        change(request("DELETE", path, collection = dir).build(), done = { stat(path) == null }) { r ->
            if (!r.isSuccessful && r.code != 404) throw failure(r, path)
        }
    }

    override fun openRead(path: String): InputStream {
        val req = request("GET", path).build()
        val response = try {
            client.newCall(req).execute()
        } catch (e: IOException) {
            throw explain(e)
        }
        if (!response.isSuccessful) {
            response.close()
            throw failure(response, path)
        }
        return response.body.byteStream()
    }

    override fun openWrite(path: String, size: Long): OutputStream = if (size >= 0) streamed(path, size) else spooled(path)

    /** Размер известен: PUT потоком с Content-Length — прогресс честный, памяти не нужно. */
    private fun streamed(path: String, size: Long): OutputStream {
        val pipe = Pipe(256 * 1024)
        val body = object : RequestBody() {
            override fun contentType() = OCTET
            override fun contentLength() = size
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                pipe.source.use { sink.writeAll(it) }
            }
        }
        val call = uploadsClient.newCall(request("PUT", path, body).build())
        val upload: Future<Unit> = uploads.submit<Unit> {
            val response = try {
                call.execute()
            } catch (e: IOException) {
                throw explain(e)
            }
            response.use { r -> if (!r.isSuccessful) throw failure(r, path) }
        }
        val out = pipe.sink.buffer().outputStream()
        return object : OutputStream() {
            private var written = 0L
            private var closed = false

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                try {
                    out.write(b, off, len)
                    written += len
                } catch (e: IOException) {
                    // Сервер оборвал приём (отказал, нет места): его ответ понятнее, чем «канал закрыт».
                    throw outcome(upload, call, waitSeconds = 30) ?: e
                }
            }

            override fun close() {
                if (closed) return
                closed = true
                if (written != size) {
                    // Запись оборвали (отмена, ошибка чтения источника): кусок не должен лечь на сервер.
                    call.cancel()
                    runCatching { out.close() }
                    throw IOException("Загрузка «${Paths.name(path)}» прервана")
                }
                try {
                    out.close()
                } catch (e: IOException) {
                    throw outcome(upload, call, waitSeconds = 30) ?: e
                }
                outcome(upload, call, waitSeconds = 11 * 60)?.let { throw it }
            }
        }
    }

    /** Размер неизвестен (архив пишется, редактор сохраняет): сначала во временный файл, потом PUT с длиной. */
    private fun spooled(path: String): OutputStream {
        val temp = File.createTempFile("glassfm-dav", ".part")
        val out = temp.outputStream().buffered(1 shl 16)
        return object : FilterOutputStream(out) {
            private var closed = false

            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

            override fun close() {
                if (closed) return
                closed = true
                try {
                    out.close()
                    val response = try {
                        uploadsClient.newCall(request("PUT", path, temp.asRequestBody(OCTET)).build()).execute()
                    } catch (e: IOException) {
                        throw explain(e)
                    }
                    response.use { r -> if (!r.isSuccessful) throw failure(r, path) }
                } finally {
                    temp.delete()
                }
            }
        }
    }

    /** Итог фоновой загрузки: null — успех (или ещё идёт); иначе — ошибка для человека. */
    private fun outcome(upload: Future<Unit>, call: okhttp3.Call, waitSeconds: Long): IOException? = try {
        upload.get(waitSeconds, TimeUnit.SECONDS)
        null
    } catch (e: ExecutionException) {
        (e.cause as? IOException) ?: IOException(e.cause?.message ?: "Загрузка не удалась", e.cause)
    } catch (_: TimeoutException) {
        call.cancel()
        upload.cancel(true)
        NetError("Сервер не подтвердил, что принял файл, — проверьте его на сервере")
    }

    override fun setModified(path: String, ms: Long) {
        // Nextcloud/ownCloud принимают время изменения как «lastmodified» (секунды); остальные — пропускают.
        val body = """<?xml version="1.0" encoding="utf-8"?><d:propertyupdate xmlns:d="DAV:"><d:set><d:prop><d:lastmodified>${ms / 1000}</d:lastmodified></d:prop></d:set></d:propertyupdate>"""
        runCatching { change(request("PROPPATCH", path, body.toRequestBody(XML)).build(), done = { true }) { } }
    }

    override fun canRename(from: String, to: String): Boolean = Paths.authorityPrefix(from) == Paths.authorityPrefix(to)

    override fun home(path: String): String? = null

    private companion object {
        const val DAV = "DAV:"
        val XML = "application/xml; charset=utf-8".toMediaType()
        val OCTET = "application/octet-stream".toMediaType()
        const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"""
    }
}

/** Сертификат не подтверждён центрами, а доверять самоподписанным для этого сервера не разрешено. */
internal class UntrustedCertificateException(cause: Throwable) : CertificateException("Сертификат не подтверждён", cause)

/**
 * Проверка сертификата: сначала как в браузере (центры сертификации системы); не прошла — и
 * разрешено доверять сертификату этого сервера ([allowSelfSigned]) — тогда «по первому
 * подключению» с запоминанием отпечатка ([PinnedCertificates]).
 */
internal class SystemOrPinnedTrust(private val keys: HostKeys, private val id: String, private val allowSelfSigned: Boolean) : X509TrustManager {
    private val system: X509TrustManager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }
        .trustManagers.filterIsInstance<X509TrustManager>().first()
    private val pinned = PinnedCertificates(keys, id)

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        try {
            system.checkServerTrusted(chain, authType)
        } catch (e: CertificateException) {
            if (!allowSelfSigned) throw UntrustedCertificateException(e)
            pinned.checkServerTrusted(chain, authType)
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = system.checkClientTrusted(chain, authType)

    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

    /** Сертификат сессии — тот, что запомнен для сервера (самоподписанному имя хоста не проверить). */
    fun isPinned(session: SSLSession): Boolean {
        if (!allowSelfSigned) return false
        val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull() ?: return false
        val print = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(leaf.encoded))
        return keys.isTrusted(id, print)
    }
}
