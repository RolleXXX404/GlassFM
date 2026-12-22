package app.glassfm.core.network

import app.glassfm.core.fs.Vfs
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.RemoteServer
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPEngine
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.userauth.UserAuthException
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet

/** SFTP поверх SSH. Один SSH-сеанс на сервер; SFTP раздаёт по нему параллельные запросы. */
class SftpVfs(private val server: RemoteServer, private val hostKeys: HostKeys) : Vfs {
    private var ssh: SSHClient? = null
    private var client: SFTPClient? = null

    @Synchronized
    private fun sftp(): SFTPClient {
        val c = client
        if (c != null && ssh?.isConnected == true && ssh?.isAuthenticated == true) return c
        close()
        val s = SSHClient(DefaultConfig())
        s.addHostKeyVerifier(hostKeys)
        s.connectTimeout = 10_000
        s.timeout = 30_000
        try {
            s.connect(server.host, server.port)
            s.authPassword(server.user, server.password)
        } catch (e: UserAuthException) {
            runCatching { s.disconnect() }
            throw NetError("Неверное имя пользователя или пароль для «${server.title}»", e)
        } catch (e: TransportException) {
            runCatching { s.disconnect() }
            if (e.message?.contains("verify", ignoreCase = true) == true || e.disconnectReason?.name == "HOST_KEY_NOT_VERIFIABLE") {
                throw NetError("Ключ сервера «${server.host}» изменился. Если сервер переустанавливали — удалите его в «Местах» и добавьте снова.", e)
            }
            throw networkError(e, server.host)
        } catch (e: Exception) {
            runCatching { s.disconnect() }
            throw networkError(e, server.host)
        }
        ssh = s
        return try {
            SFTPClient(SFTPEngine(GuardedSessions(s)).init()).also { client = it }
        } catch (e: Exception) {
            close()
            throw networkError(e, server.host)
        }
    }

    @Synchronized
    fun close() {
        runCatching { client?.close() }
        runCatching { ssh?.disconnect() }
        client = null
        ssh = null
    }

    private fun remote(path: String): String = path.removePrefix(Paths.authorityPrefix(path)).ifEmpty { "/" }

    /**
     * Чтение (stat, список, открыть файл) — с одним переподключением: сеанс мог тихо
     * оборваться (сон телефона, смена сети), а повтор чтения ничего не меняет.
     */
    private fun <T> call(block: (SFTPClient) -> T): T = try {
        block(sftp())
    } catch (e: IOException) {
        if (!lostConnection(e)) throw explained(e)
        close()
        retry(block)
    }

    /**
     * Изменение вслепую не повторяется: если связь оборвалась уже после того, как сервер его
     * выполнил, повтор ответил бы «уже существует» или «не найдено», и движок решил бы, что
     * не вышло. Поэтому после обрыва — новый сеанс и проверка [done]; повтор — только если не сделано.
     */
    private fun change(block: (SFTPClient) -> Unit, done: (SFTPClient) -> Boolean) {
        try {
            block(sftp())
        } catch (e: IOException) {
            if (!lostConnection(e)) throw explained(e)
            close()
            retry { s -> if (!done(s)) block(s) }
        }
    }

    /**
     * Обрыв связи или ответ сервера? sshj сообщает об оборванном сеансе тоже через
     * [SFTPException], но без кода ответа (UNKNOWN): «нет файла» и «запрещено» — это ответы.
     */
    private fun lostConnection(e: IOException): Boolean = when {
        generateSequence<Throwable>(e) { it.cause }.take(8).any { it is NotSftpException } -> false
        else -> when (e) {
        is NetError -> false
        is SFTPException -> e.statusCode == null || e.statusCode in TRANSPORT_CODES
        else -> true
        }
    }

    private fun explained(e: IOException): IOException = when {
        generateSequence<Throwable>(e) { it.cause }.take(8).any { it is NotSftpException } -> networkError(e, server.host)
        e is SFTPException -> sftpError(e)
        else -> e
    }

    private fun <T> retry(block: (SFTPClient) -> T): T = try {
        block(sftp())
    } catch (e: SFTPException) {
        throw sftpError(e)
    } catch (e: Exception) {
        throw networkError(e, server.host)
    }

    /** Как в листинге, видим саму ссылку, в том числе висячую. */
    private fun attributes(s: SFTPClient, r: String): FileAttributes? = try {
        s.lstat(r)
    } catch (e: SFTPException) {
        if (e.statusCode == Response.StatusCode.NO_SUCH_FILE || e.statusCode == Response.StatusCode.NO_SUCH_PATH) null else throw e
    }

    private fun present(s: SFTPClient, r: String) = attributes(s, r) != null

    private fun sftpError(e: SFTPException): IOException = NetError(
        when (e.statusCode) {
            Response.StatusCode.NO_SUCH_FILE, Response.StatusCode.NO_SUCH_PATH -> "Не найдено на сервере"
            Response.StatusCode.PERMISSION_DENIED -> "Сервер запретил доступ"
            Response.StatusCode.FILE_ALREADY_EXISTS -> "Уже существует"
            Response.StatusCode.NO_SPACE_ON_FILESYSTEM, Response.StatusCode.QUOTA_EXCEEDED -> "На сервере нет места"
            Response.StatusCode.DIR_NOT_EMPTY -> "Папка не пуста"
            in TRANSPORT_CODES, null -> "Связь с «${server.host}» оборвалась — проверьте сеть и повторите"
            else -> "Сервер отказал: " + (e.message?.takeIf { it.isNotBlank() } ?: e.statusCode.name)
        },
        e,
    )

    private fun item(path: String, a: FileAttributes, s: SFTPClient): FileItem {
        var attrs = a
        val link = a.type == FileMode.Type.SYMLINK
        if (link) runCatching { s.stat(remote(path)) }.getOrNull()?.let { attrs = it }
        return FileItem(
            path = path,
            name = Paths.name(path),
            isDirectory = attrs.type == FileMode.Type.DIRECTORY,
            sizeBytes = if (attrs.type == FileMode.Type.REGULAR) attrs.size else 0,
            modifiedMs = attrs.mtime * 1000,
            isSymlink = link,
        )
    }

    override fun stat(path: String): FileItem? = call { s -> attributes(s, remote(path))?.let { item(path, it, s) } }

    override fun list(path: String): List<FileItem> = call { s ->
        // Имя с «/» или «..» от чужого сервера увело бы копию за пределы папки — такие не показываем.
        s.ls(remote(path)).filter { Names.isSafeEntryName(it.name) }.map { info -> item(Paths.join(path, info.name), info.attributes, s) }
    }

    override fun mkdir(path: String) = change({ it.mkdir(remote(path)) }, { s -> s.statExistence(remote(path))?.type == FileMode.Type.DIRECTORY })

    override fun createFile(path: String) = change({ s ->
        if (present(s, remote(path))) throw NetError("Уже существует: ${Paths.name(path)}")
        s.open(remote(path), EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.EXCL)).close()
    }, { s -> present(s, remote(path)) })

    override fun rename(from: String, to: String) = change({ s ->
        if (present(s, remote(to))) throw NetError("Уже существует: ${Paths.name(to)}")
        s.rename(remote(from), remote(to))
    }, { s -> !present(s, remote(from)) && present(s, remote(to)) })

    override fun delete(path: String) = change({ s ->
        val r = remote(path)
        if (s.lstat(r).type == FileMode.Type.DIRECTORY) s.rmdir(r) else s.rm(r)
    }, { s -> !present(s, remote(path)) })

    override fun openRead(path: String): InputStream = call { s ->
        val file = s.open(remote(path), EnumSet.of(OpenMode.READ))
        object : FilterInputStream(file.ReadAheadRemoteFileInputStream(16)) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    runCatching { file.close() }
                }
            }
        }
    }

    override fun openWrite(path: String, size: Long): OutputStream = call { s ->
        val file = s.open(remote(path), EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC))
        object : FilterOutputStream(file.RemoteFileOutputStream(0, 16)) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                try {
                    super.close()
                } finally {
                    runCatching { file.close() }
                }
            }
        }
    }

    override fun setModified(path: String, ms: Long) {
        runCatching { call { it.setattr(remote(path), FileAttributes.Builder().withAtimeMtime(ms / 1000, ms / 1000).build()) } }
    }

    override fun canRename(from: String, to: String): Boolean = Paths.authorityPrefix(from) == Paths.authorityPrefix(to)

    override fun home(path: String): String? = runCatching { Paths.authorityPrefix(path) + call { it.canonicalize(".") } }.getOrNull()

    private companion object {
        val TRANSPORT_CODES = setOf(Response.StatusCode.UNKNOWN, Response.StatusCode.NO_CONNECTION, Response.StatusCode.CONNECITON_LOST)
    }
}
