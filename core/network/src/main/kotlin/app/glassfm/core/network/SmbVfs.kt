package app.glassfm.core.network

import app.glassfm.core.fs.Vfs
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.SmbShare
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ImpersonationLevel
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.PipeShare
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * SMB 2/3 — общие папки Windows, Samba, NAS. Путь: smb://сервер/ресурс/папка/файл.
 * В корне сервера — его общие папки, как «\\NAS» в Проводнике: их список даёт служба
 * SRVSVC ([shares]); не дал (запрещено гостю) — папка из настройки подключения.
 */
class SmbVfs(private val server: RemoteServer) : Vfs {
    private val client = SMBClient(
        SmbConfig.builder()
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .build()
    )
    private var connection: Connection? = null
    private var session: Session? = null
    private val shares = HashMap<String, DiskShare>()

    @Synchronized
    private fun session(): Session {
        val conn = connection?.takeIf { it.isConnected } ?: client.connect(server.host, server.port).also {
            connection = it
            session = null
            shares.clear()
        }
        return session ?: conn.authenticate(
            if (server.user.isEmpty()) AuthenticationContext.guest()
            else AuthenticationContext(server.user, server.password.toCharArray(), server.domain.ifEmpty { null })
        ).also { session = it }
    }

    @Synchronized
    private fun share(name: String): DiskShare {
        shares[name]?.takeIf { it.isConnected }?.let { return it }
        try {
            val s = session().connectShare(name) as? DiskShare ?: throw NetError("«$name» — не общая папка с файлами")
            shares[name] = s
            return s
        } catch (e: SMBApiException) {
            throw smbError(e, name)
        } catch (e: NetError) {
            throw e
        } catch (e: Exception) {
            // IOException подключения и SMBRuntimeException (smbj заворачивает в него обрывы).
            throw networkError(e, server.host)
        }
    }

    @Synchronized
    fun close() {
        shares.values.forEach { runCatching { it.close() } }
        shares.clear()
        runCatching { session?.close() }
        runCatching { connection?.close() }
        session = null
        connection = null
    }

    /** (ресурс, путь внутри ресурса с обратными слешами). */
    private fun split(path: String): Pair<String, String> {
        val r = path.removePrefix(Paths.authorityPrefix(path)).trim('/')
        // На другом носителе обратный слеш мог быть частью имени. В SMB он сменил бы каталог.
        if ('\\' in r || (r.isNotEmpty() && r.split('/').any { !Names.isSafeEntryName(it) })) {
            throw NetError("Недопустимый путь SMB — проверьте имена папок и файла")
        }
        return r.substringBefore('/') to r.substringAfter('/', "").replace('/', '\\')
    }

    /** Чтение — с одним переподключением: соединение могло тихо оборваться, а повтор чтения безвреден. */
    private fun <T> call(path: String, block: (DiskShare, String) -> T): T {
        val (shareName, inner) = split(path)
        if (shareName.isEmpty()) throw NetError("Укажите общую папку: smb://${server.host}/имя")
        return try {
            block(share(shareName), inner)
        } catch (e: SMBApiException) {
            throw smbError(e, Paths.name(path))
        } catch (e: Exception) {
            if (!lostConnection(e)) throw e
            close()
            retry(path) { s -> block(s, inner) }
        }
    }

    /**
     * Изменение после обрыва не повторяется вслепую: сервер мог успеть его выполнить.
     * Новое соединение, проверка [done], повтор — только если не сделано.
     */
    private fun change(path: String, block: (DiskShare, String) -> Unit, done: (DiskShare, String) -> Boolean) {
        val (shareName, inner) = split(path)
        if (shareName.isEmpty()) throw NetError("Укажите общую папку: smb://${server.host}/имя")
        try {
            block(share(shareName), inner)
        } catch (e: SMBApiException) {
            throw smbError(e, Paths.name(path))
        } catch (e: Exception) {
            if (!lostConnection(e)) throw e
            close()
            retry(path) { s -> if (!done(s, inner)) block(s, inner) }
        }
    }

    /** smbj сообщает об обрыве непроверяемым [SMBRuntimeException] (ответы сервера — [SMBApiException], они разобраны выше). */
    private fun lostConnection(e: Exception): Boolean = e !is NetError && (e is IOException || e is SMBRuntimeException)

    private fun <T> retry(path: String, block: (DiskShare) -> T): T = try {
        block(share(split(path).first))
    } catch (e: SMBApiException) {
        throw smbError(e, Paths.name(path))
    } catch (e: Exception) {
        throw networkError(e, server.host)
    }

    private fun present(s: DiskShare, inner: String) = s.fileExists(inner) || s.folderExists(inner)

    private fun smbError(e: SMBApiException, name: String): IOException = NetError(
        when (e.status) {
            NtStatus.STATUS_LOGON_FAILURE -> "Неверное имя пользователя или пароль для «${server.title}»"
            NtStatus.STATUS_ACCESS_DENIED -> "Сервер запретил доступ к «$name»"
            NtStatus.STATUS_BAD_NETWORK_NAME -> "На сервере нет общей папки «$name»"
            NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND -> "Не найдено: $name"
            NtStatus.STATUS_OBJECT_NAME_COLLISION -> "Уже существует: $name"
            NtStatus.STATUS_DIRECTORY_NOT_EMPTY -> "Папка не пуста: $name"
            NtStatus.STATUS_DISK_FULL -> "На сервере нет места"
            NtStatus.STATUS_SHARING_VIOLATION -> "«$name» занят другой программой"
            else -> "SMB: ${e.status}"
        },
        e,
    )

    private fun isDir(attrs: Long) = attrs and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L

    // В том числе junction: рекурсивный обход не должен выходить в другое дерево.
    private fun isLink(attrs: Long) = attrs and FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value != 0L

    private fun isHidden(attrs: Long, name: String) = name.startsWith('.') || attrs and FileAttributes.FILE_ATTRIBUTE_HIDDEN.value != 0L

    override fun stat(path: String): FileItem? {
        val (shareName, inner) = split(path)
        if (shareName.isEmpty() || inner.isEmpty()) {
            // Корень сервера и корень ресурса — папки (если ресурс открывается).
            if (shareName.isNotEmpty()) share(shareName)
            return FileItem(path, Paths.name(path), isDirectory = true, sizeBytes = 0, modifiedMs = 0)
        }
        return try {
            call(path) { s, i ->
                val info = s.getFileInformation(i)
                val attrs = info.basicInformation.fileAttributes
                FileItem(
                    path = path,
                    name = Paths.name(path),
                    isDirectory = isDir(attrs),
                    sizeBytes = if (isDir(attrs)) 0 else info.standardInformation.endOfFile,
                    modifiedMs = info.basicInformation.lastWriteTime.toEpochMillis(),
                    isHidden = isHidden(attrs, Paths.name(path)),
                    isSymlink = isLink(attrs),
                )
            }
        } catch (e: IOException) {
            if ((e.cause as? SMBApiException)?.status in setOf(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND)) null else throw e
        }
    }

    /**
     * Общие папки сервера через SRVSVC по каналу IPC$ (см. [SrvSvc]). Только папки с файлами:
     * принтеры, IPC$ и скрытые («C$», «Фото$») не показываются — как в Проводнике.
     */
    fun shares(): List<SmbShare> = synchronized(this) {
        try {
            val ipc = session().connectShare("IPC$") as? PipeShare ?: throw NetError("Сервер не дал список общих папок")
            try {
                // Как открывает канал Windows: FILE_OPEN (не «создать»: IPC$ у части серверов только для
                // чтения) и обычный набор прав чтения-записи вместо MAXIMUM_ALLOWED.
                ipc.open("srvsvc", SMB2ImpersonationLevel.Impersonation, PIPE_ACCESS, null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, setOf(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)).use { pipe ->
                    SrvSvc.checkBindAck(pipe.transact(SrvSvc.bind(1)))
                    val first = pipe.transact(SrvSvc.shareEnum(2, server.host))
                    val stub = SrvSvc.readResponse(first) {
                        val buf = ByteArray(SrvSvc.MAX_FRAGMENT)
                        val n = pipe.read(buf)
                        if (n <= 0) null else buf.copyOf(n)
                    }
                    SrvSvc.parseShares(stub)
                }
            } finally {
                runCatching { ipc.close() }
            }
        } catch (e: SMBApiException) {
            throw if (e.status == NtStatus.STATUS_ACCESS_DENIED) NetError("Сервер не показывает список общих папок этому пользователю", e) else smbError(e, server.host)
        } catch (e: NetError) {
            throw e
        } catch (e: Exception) {
            throw networkError(e, server.host)
        }
    }

    override fun list(path: String): List<FileItem> {
        val (shareName, _) = split(path)
        if (shareName.isEmpty()) {
            val configured = server.path.trim('/').substringBefore('/')
            // Список не дали (гостю запрещено) — хотя бы папка из настройки; нет и её — объяснить почему.
            val listed = try {
                shares().map { it.name }
            } catch (e: IOException) {
                if (configured.isEmpty()) throw e
                emptyList()
            }
            return (listed + listOfNotNull(configured.ifEmpty { null })).distinctBy { it.lowercase() }
                .map { FileItem(Paths.join(path, it), it, isDirectory = true, sizeBytes = 0, modifiedMs = 0) }
        }
        return call(path) { s, inner ->
            // Имя с «/», «\» или «..» от чужого сервера увело бы копию за пределы папки.
            s.list(inner).filter { Names.isSafeEntryName(it.fileName) && '\\' !in it.fileName }.map { f ->
                val attrs = f.fileAttributes
                FileItem(
                    path = Paths.join(path, f.fileName),
                    name = f.fileName,
                    isDirectory = isDir(attrs),
                    sizeBytes = if (isDir(attrs)) 0 else f.endOfFile,
                    modifiedMs = f.lastWriteTime.toEpochMillis(),
                    isHidden = isHidden(attrs, f.fileName),
                    isSymlink = isLink(attrs),
                )
            }
        }
    }

    override fun mkdir(path: String) = change(path, { s, i -> s.mkdir(i) }, { s, i -> s.folderExists(i) })

    override fun createFile(path: String) = change(path, { s, i ->
        s.openFile(i, setOf(AccessMask.GENERIC_WRITE), setOf(FileAttributes.FILE_ATTRIBUTE_NORMAL), SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, null).close()
    }, { s, i -> s.fileExists(i) })

    override fun rename(from: String, to: String) {
        val (fromShare, _) = split(from)
        val (toShare, toInner) = split(to)
        if (fromShare != toShare) throw NetError("Между общими папками — только копированием")
        change(from, { s, i ->
            s.open(i, setOf(AccessMask.DELETE, AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { entry ->
                entry.rename(toInner, false)
            }
        }, { s, i -> !present(s, i) && present(s, toInner) })
    }

    override fun delete(path: String) = change(path, { s, i ->
        if (s.folderExists(i)) s.rmdir(i, false) else s.rm(i)
    }, { s, i -> !present(s, i) })

    override fun openRead(path: String): InputStream = call(path) { s, i ->
        val file = s.openFile(i, setOf(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
        object : FilterInputStream(file.inputStream) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    runCatching { file.close() }
                }
            }
        }
    }

    override fun openWrite(path: String, size: Long): OutputStream = call(path) { s, i ->
        val file = s.openFile(i, setOf(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, null)
        object : FilterOutputStream(file.outputStream) {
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
        runCatching {
            call(path) { s, i ->
                val b = s.getFileInformation(i).basicInformation
                val t = FileTime.ofEpochMillis(ms)
                s.setFileInformation(i, FileBasicInformation(b.creationTime, b.lastAccessTime, t, t, b.fileAttributes))
            }
        }
    }

    private companion object {
        /** 0x0012019F — права, с которыми Windows открывает \PIPE\srvsvc. */
        val PIPE_ACCESS = setOf(
            AccessMask.FILE_READ_DATA, AccessMask.FILE_WRITE_DATA, AccessMask.FILE_APPEND_DATA,
            AccessMask.FILE_READ_EA, AccessMask.FILE_WRITE_EA, AccessMask.FILE_READ_ATTRIBUTES,
            AccessMask.FILE_WRITE_ATTRIBUTES, AccessMask.READ_CONTROL, AccessMask.SYNCHRONIZE,
        )
    }

    override fun canRename(from: String, to: String): Boolean =
        Paths.authorityPrefix(from) == Paths.authorityPrefix(to) && split(from).first == split(to).first
}
