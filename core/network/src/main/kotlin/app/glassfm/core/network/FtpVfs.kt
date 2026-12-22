package app.glassfm.core.network

import app.glassfm.core.fs.Vfs
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * FTP и FTPS. Команды идут по одному управляющему соединению, а каждая передача
 * файла — по своему: FTP не умеет две передачи разом, а копирование и листинг
 * соседней панели не должны мешать друг другу.
 */
class FtpVfs(private val server: RemoteServer, private val hostKeys: HostKeys) : Vfs {
    private var control: FTPClient? = null
    private var mlsd: Boolean? = null

    private fun connect(): FTPClient {
        val c = if (server.protocol == Protocol.FTPS) {
            FTPSClient(false).apply { trustManager = PinnedCertificates(hostKeys, HostKeys.tlsId(server.host, server.port)) }
        } else {
            FTPClient()
        }
        c.controlEncoding = "UTF-8"
        c.connectTimeout = 10_000
        c.defaultTimeout = 30_000
        try {
            c.connect(server.host, server.port)
            if (!FTPReply.isPositiveCompletion(c.replyCode)) throw NetError("FTP-сервер «${server.host}» отказал в подключении")
            c.soTimeout = 60_000
            val user = server.user.ifEmpty { "anonymous" }
            val pass = if (server.user.isEmpty()) "glassfm@" else server.password
            if (!c.login(user, pass)) throw NetError("Неверное имя пользователя или пароль для «${server.title}»")
            if (c is FTPSClient) {
                c.execPBSZ(0)
                c.execPROT("P")
            }
            runCatching { c.sendCommand("OPTS UTF8 ON") }
            c.enterLocalPassiveMode()
            c.setFileType(FTP.BINARY_FILE_TYPE)
            return c
        } catch (e: Exception) {
            runCatching { c.disconnect() }
            if (generateSequence<Throwable>(e) { it.cause }.take(8).any { it is CertificateChangedException }) {
                throw NetError("Сертификат сервера «${server.host}» изменился. Если его обновляли — удалите сервер в «Местах» и добавьте снова.", e)
            }
            throw networkError(e, server.host)
        }
    }

    @Synchronized
    private fun <T> ctl(block: (FTPClient) -> T): T {
        val existing = control?.takeIf { it.isConnected && runCatching { it.sendNoOp() }.getOrDefault(false) }
        val c = existing ?: connect().also { control = it }
        return try {
            block(c)
        } catch (e: IOException) {
            if (e is NetError) throw e
            runCatching { c.disconnect() }
            control = null
            throw networkError(e, server.host)
        }
    }

    @Synchronized
    fun close() {
        runCatching { control?.logout() }
        runCatching { control?.disconnect() }
        control = null
    }

    private fun remote(path: String): String = path.removePrefix(Paths.authorityPrefix(path)).ifEmpty { "/" }

    private fun check(c: FTPClient, ok: Boolean, what: String) {
        if (!ok) throw NetError("$what: ${c.replyString?.trim()?.ifEmpty { null } ?: "сервер отказал"}")
    }

    private fun item(path: String, f: FTPFile): FileItem = FileItem(
        path = path,
        name = Paths.name(path),
        isDirectory = f.isDirectory,
        sizeBytes = if (f.isDirectory) 0 else f.size.coerceAtLeast(0),
        sizeKnown = f.isDirectory || f.size >= 0,
        modifiedMs = f.timestamp?.timeInMillis ?: 0,
        isSymlink = f.isSymbolicLink,
    )

    private fun listRaw(c: FTPClient, dir: String): Array<FTPFile> {
        if (mlsd != false) {
            val r = runCatching { c.mlistDir(dir) }.getOrNull()
            if (r != null && FTPReply.isPositiveCompletion(c.replyCode)) {
                mlsd = true
                return r
            }
            mlsd = false
        }
        return c.listFiles(dir)
    }

    override fun stat(path: String): FileItem? {
        val r = remote(path)
        if (r == "/") return FileItem(path, Paths.name(path), isDirectory = true, sizeBytes = 0, modifiedMs = 0)
        return ctl { c ->
            val viaMlst = if (mlsd != false) runCatching { c.mlistFile(r) }.getOrNull() else null
            if (viaMlst != null) return@ctl item(path, viaMlst)
            val parent = r.substringBeforeLast('/').ifEmpty { "/" }
            listRaw(c, parent).firstOrNull { it.name == Paths.name(path) }?.let { item(path, it) }
        }
    }

    override fun list(path: String): List<FileItem> = ctl { c ->
        val files = listRaw(c, remote(path))
        if (files.isEmpty() && !FTPReply.isPositiveCompletion(c.replyCode) && !FTPReply.isPositivePreliminary(c.replyCode)) {
            throw NetError("Не удалось открыть папку: ${c.replyString?.trim()}")
        }
        // Имя с «/» или «..» от чужого сервера увело бы копию за пределы папки — такие не показываем.
        files.filter { it.name != null && Names.isSafeEntryName(it.name) }.map { item(Paths.join(path, it.name), it) }
    }

    override fun mkdir(path: String) = ctl { c -> check(c, c.makeDirectory(remote(path)), "Папка не создана") }

    override fun createFile(path: String) = ctl { c ->
        if (stat(path) != null) throw NetError("Уже существует: ${Paths.name(path)}")
        check(c, c.storeFile(remote(path), ByteArrayInputStream(ByteArray(0))), "Файл не создан")
    }

    override fun rename(from: String, to: String) = ctl { c ->
        if (stat(to) != null) throw NetError("Уже существует: ${Paths.name(to)}")
        check(c, c.rename(remote(from), remote(to)), "Не переименовано")
    }

    override fun delete(path: String) = ctl { c ->
        val r = remote(path)
        val dir = stat(path)?.isDirectory == true
        check(c, if (dir) c.removeDirectory(r) else c.deleteFile(r), "Не удалено")
    }

    override fun openRead(path: String): InputStream {
        // Управляющее соединение переиспользуется (ctl держит его открытым между операциями),
        // а не закрывается после каждого файла — иначе на каждый файл новое TCP-соединение.
        val c = ctl { it }
        val stream = c.retrieveFileStream(remote(path))
        if (stream == null) {
            val reply = c.replyString?.trim()
            throw NetError("Файл не открывается: $reply")
        }
        return object : FilterInputStream(stream) {
            override fun close() {
                try {
                    super.close()
                    c.completePendingCommand()
                } catch (_: IOException) {
                    // Соединение могло оборваться посреди чтения — следующая операция через ctl
                    // сама создаст новое (control сбросит в null при следующей ошибке).
                }
            }
        }
    }

    override fun openWrite(path: String, size: Long): OutputStream {
        val c = ctl { it }
        val stream = c.storeFileStream(remote(path))
        if (stream == null) {
            val reply = c.replyString?.trim()
            throw NetError("Файл не записывается: $reply")
        }
        return object : FilterOutputStream(stream) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                try {
                    super.close()
                    if (!c.completePendingCommand()) throw NetError("Сервер не подтвердил запись: ${c.replyString?.trim()}")
                } catch (_: IOException) {
                    // Соединение могло оборваться посреди записи.
                }
            }
        }
    }

    override fun setModified(path: String, ms: Long) {
        runCatching {
            ctl { c ->
                val stamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
                c.setModificationTime(remote(path), stamp)
            }
        }
    }

    override fun canRename(from: String, to: String): Boolean = Paths.authorityPrefix(from) == Paths.authorityPrefix(to)

    override fun home(path: String): String? = runCatching {
        ctl { c -> c.printWorkingDirectory() }?.takeIf { it.startsWith("/") }?.let { Paths.authorityPrefix(path) + it }
    }.getOrNull()
}
