package app.glassfm.core.network

import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.isDirectChildOf
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.NameMatcher
import app.glassfm.core.model.Paths
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.SearchQuery
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.File
import java.io.IOException
import java.security.Security

/**
 * Сетевые файловые системы по адресу: «sftp://me@nas:2222/...» → подключение к этому серверу.
 * Подключения живут, пока сервер в списке и его настройки не менялись.
 */
class NetworkFileSystems(
    private val servers: () -> List<RemoteServer>,
    knownHosts: File,
) {
    private val hostKeys = HostKeys(knownHosts)
    private val open = HashMap<String, Pair<RemoteServer, Vfs>>()
    /** Закрытие сетевых соединений идёт в сеть — один общий пул, а не новый поток на каждый VFS. */
    private val closer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "glassfm-net-closer").apply { isDaemon = true }
    }

    fun isRemote(path: String) = Paths.isRemote(path)

    /** Сервер, к которому относится путь. */
    fun serverOf(path: String): RemoteServer? {
        val prefix = Paths.authorityPrefix(path).lowercase()
        return servers().firstOrNull { it.authority.lowercase() == prefix }
    }

    @Synchronized
    fun vfsFor(path: String): Vfs {
        val server = serverOf(path) ?: throw IOException("Сервер для «${Paths.authorityPrefix(path)}» не настроен")
        // Подмена провайдера — при первом сетевом подключении, а не на запуске приложения.
        if (server.protocol == Protocol.SFTP) ensureBouncyCastle()
        open[server.id]?.let { (s, v) -> if (s == server) return v else close(v) }
        val vfs = when (server.protocol) {
            Protocol.SFTP -> SftpVfs(server, hostKeys)
            Protocol.SMB -> SmbVfs(server)
            Protocol.FTP, Protocol.FTPS -> FtpVfs(server, hostKeys)
            Protocol.WEBDAV, Protocol.WEBDAVS -> WebDavVfs(server, hostKeys)
        }
        open[server.id] = server to vfs
        return vfs
    }

    /** Разорвать подключение (сервер удалён или изменён). */
    @Synchronized
    fun disconnect(id: String) {
        open.remove(id)?.let { close(it.second) }
    }

    fun forgetHostKey(server: RemoteServer) = hostKeys.forget(server.host, server.port)

    /**
     * Общие папки SMB-сервера — для выбора в диалоге подключения: с введёнными там именем и
     * паролем, отдельным соединением (настройка ещё не сохранена).
     */
    fun smbShares(server: RemoteServer): List<app.glassfm.core.model.SmbShare> {
        val vfs = SmbVfs(server)
        try {
            return vfs.shares()
        } finally {
            vfs.close()
        }
    }

    /**
     * Закрытие — в фоне: оно идёт в сеть (выход из SSH/SMB, QUIT FTP, close_notify TLS), а
     * вызывают его и из главного потока (сервер изменили или удалили). Android бросает там
     * NetworkOnMainThreadException — приложение падало при сохранении и удалении сервера.
     */
    private fun close(v: Vfs) {
        closer.execute {
            runCatching {
                when (v) {
                    is SftpVfs -> v.close()
                    is SmbVfs -> v.close()
                    is FtpVfs -> v.close()
                    is WebDavVfs -> v.close()
                }
            }
        }
    }

    /** Поиск по сетевой папке: обход с теми же правилами имён, что у ядра. Только имена. */
    suspend fun search(root: String, query: SearchQuery, limit: Int): List<FileItem> =
        searchRemoteFiles(root, query, limit) { dir -> vfsFor(dir).list(dir) }

    companion object {
        /**
         * В Android свой урезанный провайдер «BC»: sshj находит его по имени и падает на
         * ed25519/x25519. Подменяем на полный BouncyCastle — один раз на процесс.
         */
        @Synchronized
        fun ensureBouncyCastle() {
            val current = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
            if (current == null || current.javaClass.name != BouncyCastleProvider::class.java.name) {
                Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
                Security.addProvider(BouncyCastleProvider())
            }
        }
    }
}

/** Читаем только оглавления папок. Ошибку начального каталога важно показать в панели. */
internal suspend fun searchRemoteFiles(
    root: String, query: SearchQuery, limit: Int, now: Long = System.currentTimeMillis(),
    list: (String) -> List<FileItem>,
): List<FileItem> {
    if (!query.isRunnable || limit <= 0) return emptyList()
    if (query.contents && query.text.isNotBlank()) throw IOException("Поиск по тексту доступен только в локальных папках")
    val context = currentCoroutineContext()
    val tokens = NameMatcher.tokens(query.text)
    val after = query.modifiedAfterMs(now)
    val out = ArrayList<FileItem>()
    val stack = ArrayDeque<String>()
    stack.add(root)
    while (stack.isNotEmpty()) {
        context.ensureActive()
        val dir = stack.removeLast()
        val children = try {
            list(dir)
        } catch (e: IOException) {
            context.ensureActive()
            if (dir == root) throw e
            continue
        }
        for (c in children) {
            context.ensureActive()
            if (!c.isDirectChildOf(dir) || (!query.includeHidden && c.isHidden)) continue
            if (c.isDirectory && !c.isSymlink) stack.add(c.path)
            if (!query.acceptsMetadata(c.name, c.isDirectory, c.sizeBytes, c.modifiedMs, after, c.sizeKnown)) continue
            if (!NameMatcher.matches(c.name, tokens)) continue
            out += c
            if (out.size == limit) return out
        }
    }
    context.ensureActive()
    return out
}
