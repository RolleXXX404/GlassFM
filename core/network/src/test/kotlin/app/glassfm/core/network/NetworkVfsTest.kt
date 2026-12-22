package app.glassfm.core.network

import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.model.Paths
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.SearchQuery
import kotlinx.coroutines.test.runTest
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.apache.ftpserver.ssl.SslConfigurationFactory
import org.apache.sshd.server.session.ServerSession
import org.apache.sshd.sftp.server.SftpEventListener
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.ServerSocket
import java.nio.file.CopyOption
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

class NetworkVfsTest {
    @get:Rule val tmp = TemporaryFolder()

    private var sshd: SshServer? = null
    private var ftp: FtpServer? = null

    @After
    fun tearDown() {
        sshd?.stop(true)
        ftp?.stop()
    }

    private fun startSftp(
        root: File,
        keyFile: File = tmp.newFile("host.key").also { it.delete() },
        port: Int = 0,
        configure: (SftpSubsystemFactory) -> Unit = {},
    ): Int {
        val s = SshServer.setUpDefaultServer()
        s.port = port
        s.keyPairProvider = SimpleGeneratorHostKeyProvider(keyFile.toPath())
        s.setPasswordAuthenticator { user, password, _ -> user == "me" && password == "secret" }
        s.subsystemFactories = listOf(SftpSubsystemFactory().also(configure))
        s.fileSystemFactory = VirtualFileSystemFactory(root.toPath())
        s.start()
        sshd = s
        return s.port
    }

    private fun startFtp(root: File, tls: File? = null, port: Int = ServerSocket(0).use { it.localPort }): Int {
        val factory = FtpServerFactory()
        val listener = ListenerFactory().apply {
            this.port = port
            if (tls != null) {
                sslConfiguration = SslConfigurationFactory().apply {
                    keystoreFile = tls
                    keystoreType = "PKCS12"
                    keystorePassword = "secret"
                    keyPassword = "secret"
                }.createSslConfiguration()
                isImplicitSsl = false
            }
        }
        factory.addListener("default", listener.createListener())
        val users = PropertiesUserManagerFactory().createUserManager()
        users.save(BaseUser().apply {
            name = "me"
            password = "secret"
            homeDirectory = root.path
            authorities = listOf(WritePermission())
        })
        factory.userManager = users
        ftp = factory.createServer().also { it.start() }
        return port
    }

    /** Самоподписанный сертификат, как у домашнего NAS. */
    private fun keystore(cn: String): File {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name("CN=$cn")
        val cert = JcaX509CertificateConverter().getCertificate(
            JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), Date(now - 60_000), Date(now + 86_400_000), name, kp.public)
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(kp.private)),
        )
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("ftp", kp.private, "secret".toCharArray(), arrayOf(cert))
        }
        return File(tmp.root, "$cn.p12").also { f -> f.outputStream().use { ks.store(it, "secret".toCharArray()) } }
    }

    /** Локальное — LocalVfs, сетевое — реестр подключений: как в приложении. */
    private fun engine(net: NetworkFileSystems): FileOperations {
        val local = LocalVfs(trashRootFor = { null })
        val resolver = VfsResolver { p -> if (Paths.isRemote(p)) net.vfsFor(p) else local }
        return FileOperations(resolver, TrashStore(resolver, { emptyList() }))
    }

    private fun roundTrip(server: RemoteServer, remoteRoot: File) = runTest {
        val net = NetworkFileSystems({ listOf(server) }, File(tmp.root, "known_hosts"))
        val ops = engine(net)
        val local = tmp.newFolder("local-${server.protocol}")
        File(local, "Отчёт за май.txt").writeText("отчёт")
        File(local, "box/inner").mkdirs()
        File(local, "box/inner/data.bin").writeBytes(ByteArray(300_000) { (it % 251).toByte() })

        val root = server.rootUrl
        val vfs = net.vfsFor(root)
        assertTrue(vfs.stat(root)!!.isDirectory)
        // Домашняя папка — путь того же сервера (с неё открывается сервер без указанной папки).
        if (server.protocol != Protocol.WEBDAV) assertTrue(vfs.home(root).toString(), vfs.home(root)!!.startsWith(Paths.authorityPrefix(root) + "/"))

        // Локальное → сервер: файл и дерево, через тот же движок, что и для обычных папок.
        val up = ops.copy(listOf(File(local, "Отчёт за май.txt").path, File(local, "box").path), root, SilentControl())
        assertEquals(up.errors.toString(), 2, up.transfers.size)
        assertEquals("отчёт", File(remoteRoot, "Отчёт за май.txt").readText())
        assertEquals(300_000, File(remoteRoot, "box/inner/data.bin").length())
        assertEquals(setOf("Отчёт за май.txt", "box"), vfs.list(root).map { it.name }.toSet())
        assertEquals(300_000, vfs.stat(Paths.join(root, "box/inner/data.bin"))!!.sizeBytes)

        // Внутри сервера — переименование, а не копирование.
        ops.rename(Paths.join(root, "Отчёт за май.txt"), "отчёт.txt")
        assertTrue(File(remoteRoot, "отчёт.txt").exists())

        // Сервер → локальное.
        val back = tmp.newFolder("back-${server.protocol}")
        ops.copy(listOf(Paths.join(root, "box")), back.path, SilentControl())
        assertTrue(File(back, "box/inner/data.bin").readBytes().contentEquals(File(local, "box/inner/data.bin").readBytes()))

        // Поиск по сетевой папке.
        assertEquals(listOf("data.bin"), net.search(root, SearchQuery("*.bin"), 10).map { it.name })

        // Удаление дерева на сервере.
        ops.delete(listOf(Paths.join(root, "box")), SilentControl())
        assertFalse(File(remoteRoot, "box").exists())
        assertNull(vfs.stat(Paths.join(root, "box")))
    }

    @Test
    fun `sftp copy rename search and delete`() {
        val remoteRoot = tmp.newFolder("sftp-root")
        val port = startSftp(remoteRoot)
        roundTrip(RemoteServer("s", Protocol.SFTP, "127.0.0.1", port, "me", "secret"), remoteRoot)
    }

    @Test
    fun `sftp stat and listing agree on links including dangling links`() = runTest {
        val root = tmp.newFolder("sftp-links")
        File(root, "dir").mkdir()
        val original = File(root, "dir/file").apply { writeText("оригинал") }
        Files.createSymbolicLink(File(root, "alias").toPath(), Path.of("dir"))
        Files.createSymbolicLink(File(root, "dangling").toPath(), Path.of("absent"))
        val server = RemoteServer("s", Protocol.SFTP, "127.0.0.1", startSftp(root), "me", "secret")
        val net = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh-links"))
        val vfs = net.vfsFor(server.rootUrl)
        val listed = vfs.list(server.rootUrl).associateBy { it.name }
        for (name in listOf("alias", "dangling")) {
            assertTrue(name, listed.getValue(name).isSymlink)
            assertTrue(name, vfs.stat(Paths.join(server.rootUrl, name))?.isSymlink == true)
        }
        assertNull(vfs.stat(Paths.join(server.rootUrl, "absent")))
        val paths = listOf("alias", "dangling").map { Paths.join(server.rootUrl, it) }
        val deleted = engine(net).delete(paths, SilentControl())
        assertTrue(deleted.errors.toString(), deleted.errors.isEmpty())
        assertEquals("оригинал", original.readText())
        assertEquals(listOf("dir"), root.list()!!.toList())
    }

    @Test
    fun `smb path conversion never reinterprets a foreign name as a path`() {
        val server = RemoteServer("s", Protocol.SMB, "localhost")
        val vfs = SmbVfs(server)
        val dir = Paths.join(server.rootUrl, "Public/books")
        assertTrue(vfs.canRename(dir, Paths.join(dir, "имя.txt")))
        for (name in listOf("..\\чужой", "a\\b", "../z", "./имя", "a//b")) {
            val result = runCatching { vfs.canRename(dir, Paths.join(dir, name)) }
            assertTrue(name, result.exceptionOrNull() is NetError)
        }
    }

    @Test
    fun `ftp copy rename search and delete`() {
        val remoteRoot = tmp.newFolder("ftp-root")
        val port = startFtp(remoteRoot)
        roundTrip(RemoteServer("f", Protocol.FTP, "127.0.0.1", port, "me", "secret"), remoteRoot)
    }

    @Test
    fun `ftps copy rename search and delete`() {
        val remoteRoot = tmp.newFolder("ftps-root")
        val port = startFtp(remoteRoot, tls = keystore("nas"))
        roundTrip(RemoteServer("t", Protocol.FTPS, "127.0.0.1", port, "me", "secret"), remoteRoot)
    }

    @Test
    fun `changed ftps certificate refuses to connect`() {
        val root = tmp.newFolder("r")
        val port = startFtp(root, tls = keystore("first"))
        val server = RemoteServer("t", Protocol.FTPS, "127.0.0.1", port, "me", "secret")
        val known = File(tmp.root, "known")
        NetworkFileSystems({ listOf(server) }, known).vfsFor(server.rootUrl).list(server.rootUrl)
        ftp!!.stop()
        // Тот же адрес, другой сертификат — как подмена посередине.
        startFtp(root, tls = keystore("second"), port = port)
        try {
            NetworkFileSystems({ listOf(server) }, known).vfsFor(server.rootUrl).list(server.rootUrl)
            fail("должна быть ошибка")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("Сертификат сервера"))
        }
        // «Удалить и добавить снова» — забывает отпечаток, и подключение снова идёт.
        HostKeys(known).forget(server.host, server.port)
        NetworkFileSystems({ listOf(server) }, known).vfsFor(server.rootUrl).list(server.rootUrl)
    }

    @Test
    fun `change done before the connection dropped is not repeated or reported as failed`() {
        val root = tmp.newFolder("drop")
        File(root, "a.txt").writeText("a")
        val dropOnce = AtomicBoolean(true)
        val port = startSftp(root) { factory ->
            factory.addSftpEventListener(object : SftpEventListener {
                override fun moved(session: ServerSession, srcPath: Path, dstPath: Path, opts: Collection<CopyOption>, thrown: Throwable?) {
                    // Сервер переименовал — и связь оборвалась до ответа.
                    if (dropOnce.compareAndSet(true, false)) session.close(true)
                }
            })
        }
        val server = RemoteServer("s", Protocol.SFTP, "127.0.0.1", port, "me", "secret")
        val vfs = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh")).vfsFor(server.rootUrl)
        vfs.rename(Paths.join(server.rootUrl, "a.txt"), Paths.join(server.rootUrl, "b.txt"))
        assertFalse(dropOnce.get())
        assertEquals(listOf("b.txt"), root.list()!!.toList())
    }

    @Test
    fun `server printing a banner into sftp is explained instead of running out of memory`() {
        val s = SshServer.setUpDefaultServer()
        s.port = 0
        s.keyPairProvider = SimpleGeneratorHostKeyProvider(tmp.newFile("banner.key").also { it.delete() }.toPath())
        s.setPasswordAuthenticator { user, password, _ -> user == "me" && password == "secret" }
        // Как Termux с fastfetch в termux-login.sh: до протокола SFTP в поток идёт текст.
        s.subsystemFactories = listOf(object : org.apache.sshd.server.subsystem.SubsystemFactory {
            override fun getName() = "sftp"
            override fun createSubsystem(channel: org.apache.sshd.server.channel.ChannelSession) = object : org.apache.sshd.server.command.Command {
                private var out: java.io.OutputStream? = null
                private var exit: org.apache.sshd.server.ExitCallback? = null
                override fun setInputStream(input: java.io.InputStream) = Unit
                override fun setOutputStream(output: java.io.OutputStream) { out = output }
                override fun setErrorStream(err: java.io.OutputStream) = Unit
                override fun setExitCallback(callback: org.apache.sshd.server.ExitCallback) { exit = callback }
                override fun start(channel: org.apache.sshd.server.channel.ChannelSession, env: org.apache.sshd.server.Environment) {
                    out!!.write("\u001b[1m  u0_a377@localhost\n-----\n".toByteArray())
                    out!!.flush()
                }
                override fun destroy(channel: org.apache.sshd.server.channel.ChannelSession) = Unit
            }
        })
        s.start()
        sshd = s
        val server = RemoteServer("s", Protocol.SFTP, "127.0.0.1", s.port, "me", "secret")
        val net = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh-banner"))
        try {
            net.vfsFor(server.rootUrl).list(server.rootUrl)
            fail("должна быть ошибка")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("печатает текст при входе"))
        }
    }

    @Test
    fun `webdav copy rename search and delete`() {
        val remoteRoot = tmp.newFolder("dav-root")
        TestDavServer(remoteRoot, "me", "secret").use { dav ->
            roundTrip(RemoteServer("w", Protocol.WEBDAV, "127.0.0.1", dav.port, "me", "secret"), remoteRoot)
            assertEquals("копии шли с Content-Length, без chunked", 0, dav.chunkedPuts)
        }
    }

    @Test
    fun `webdav server that demands content length works for copies and unknown-size writes`() {
        val remoteRoot = tmp.newFolder("dav-strict")
        TestDavServer(remoteRoot, "me", "secret", requireLength = true).use { dav ->
            val server = RemoteServer("y", Protocol.WEBDAV, "127.0.0.1", dav.port, "me", "secret")
            roundTrip(server, remoteRoot)
            // Размер заранее неизвестен (так пишет редактор и архиватор): сначала во временный файл.
            val vfs = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh-y")).vfsFor(server.rootUrl)
            val path = Paths.join(server.rootUrl, "заметка.txt")
            vfs.openWrite(path).use { it.write("привет".toByteArray()) }
            assertEquals("привет", File(remoteRoot, "заметка.txt").readText())
            assertEquals("привет".toByteArray().size.toLong(), vfs.stat(path)!!.sizeBytes)
        }
    }

    @Test
    fun `webdav missing length is not an empty file during transfers`() = runTest {
        val remote = tmp.newFolder("dav-unknown")
        val dir = tmp.newFolder("local")
        val input = File(dir, "поток.txt").apply { writeText("данные") }
        TestDavServer(remote, "me", "secret", requireLength = true, omitLength = true).use { dav ->
            val server = RemoteServer("w", Protocol.WEBDAV, "127.0.0.1", dav.port, "me", "secret")
            val net = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh"))
            val ops = engine(net)
            val root = server.rootUrl
            val path = Paths.join(root, input.name)
            val up = ops.move(listOf(input.path), root, SilentControl())
            assertTrue(up.errors.toString(), up.errors.isEmpty())
            assertFalse(input.exists())
            assertFalse(net.vfsFor(root).stat(path)!!.sizeKnown)
            val down = ops.move(listOf(path), dir.path, SilentControl())
            assertTrue(down.errors.toString(), down.errors.isEmpty())
            assertEquals("данные", input.readText())
            assertTrue(remote.list()!!.isEmpty())
        }
    }

    @Test
    fun `webdav change whose reply was lost is checked, not repeated blindly`() {
        val remoteRoot = tmp.newFolder("dav-drop")
        TestDavServer(remoteRoot, "me", "secret").use { dav ->
            val server = RemoteServer("d", Protocol.WEBDAV, "127.0.0.1", dav.port, "me", "secret")
            val vfs = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh-d")).vfsFor(server.rootUrl)
            val root = server.rootUrl
            // Сервер выполнил, но ответ потерялся: слепой повтор сказал бы «уже существует»/«не найдено».
            dav.dropAfter += "MKCOL"
            vfs.mkdir(Paths.join(root, "Фото"))
            assertTrue(File(remoteRoot, "Фото").isDirectory)
            File(remoteRoot, "a.txt").writeText("a")
            dav.dropAfter += "MOVE"
            vfs.rename(Paths.join(root, "a.txt"), Paths.join(root, "Фото/b.txt"))
            assertEquals("a", File(remoteRoot, "Фото/b.txt").readText())
            dav.dropAfter += "DELETE"
            vfs.delete(Paths.join(root, "Фото"))
            assertFalse(File(remoteRoot, "Фото").exists())
            assertTrue("все обрывы случились", dav.dropAfter.isEmpty())
        }
    }

    @Test
    fun `webdav listing tolerates proxy prefixes and large folders`() {
        val remoteRoot = tmp.newFolder("dav-proxy")
        val dir = File(remoteRoot, "Архив 2024").apply { mkdirs() }
        repeat(1500) { File(dir, "снимок %04d.jpg".format(it)).writeText("x") }
        File(dir, "вложенная").mkdir()
        TestDavServer(remoteRoot, "me", "secret", hrefPrefix = "/proxy/dav").use { dav ->
            val server = RemoteServer("p", Protocol.WEBDAV, "127.0.0.1", dav.port, "me", "secret")
            val vfs = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh-p")).vfsFor(server.rootUrl)
            val items = vfs.list(Paths.join(server.rootUrl, "Архив 2024"))
            assertEquals(1501, items.size)
            val sub = items.single { it.name == "вложенная" }
            assertTrue(sub.isDirectory)
            assertEquals("размер папки из propstat 404 не взят", 0L, sub.sizeBytes)
            assertEquals(1L, items.first { it.name == "снимок 0007.jpg" }.sizeBytes)
            assertEquals(Paths.join(server.rootUrl, "Архив 2024/снимок 0007.jpg"), items.first { it.name == "снимок 0007.jpg" }.path)
        }
    }

    @Test
    fun `webdav upload cut short does not leave a file on the server`() {
        val remoteRoot = tmp.newFolder("dav-cut")
        TestDavServer(remoteRoot, "me", "secret").use { dav ->
            val server = RemoteServer("c", Protocol.WEBDAV, "127.0.0.1", dav.port, "me", "secret")
            val vfs = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh-c")).vfsFor(server.rootUrl)
            try {
                vfs.openWrite(Paths.join(server.rootUrl, "half.bin"), 1_000_000).use { it.write(ByteArray(300_000)) }
                fail("неполная загрузка должна быть ошибкой")
            } catch (e: IOException) {
                assertTrue(e.message, e.message!!.contains("прервана"))
            }
            Thread.sleep(300)
            assertFalse("кусок не лёг на сервер", File(remoteRoot, "half.bin").exists())
        }
    }

    @Test
    fun `webdav over https accepts a self-signed certificate only when allowed and pins it`() {
        val remoteRoot = tmp.newFolder("dav-tls").apply { File(this, "a.txt").writeText("a") }
        TestDavServer(remoteRoot, "me", "secret", tls = keystore("nas.local")).use { dav ->
            val strict = RemoteServer("s", Protocol.WEBDAVS, "127.0.0.1", dav.port, "me", "secret")
            try {
                NetworkFileSystems({ listOf(strict) }, File(tmp.root, "kh-tls")).vfsFor(strict.rootUrl).list(strict.rootUrl)
                fail("самоподписанный без разрешения — отказ")
            } catch (e: IOException) {
                assertTrue(e.message, e.message!!.contains("Доверять самоподписанному сертификату"))
            }
            // Разрешено: принят (хоть имя в сертификате и другое) и запомнен.
            val trusting = strict.copy(allowSelfSigned = true)
            val vfs = NetworkFileSystems({ listOf(trusting) }, File(tmp.root, "kh-tls")).vfsFor(trusting.rootUrl)
            assertEquals(listOf("a.txt"), vfs.list(trusting.rootUrl).map { it.name })
            assertTrue(File(tmp.root, "kh-tls").readText().contains(HostKeys.tlsId("127.0.0.1", dav.port)))

            // Запомнен другой сертификат (сервер подменили) — отказ с объяснением.
            val other = File(tmp.root, "kh-other")
            HostKeys(other).trust(HostKeys.tlsId("127.0.0.1", dav.port), "SHA256:другой")
            try {
                NetworkFileSystems({ listOf(trusting) }, other).vfsFor(trusting.rootUrl).list(trusting.rootUrl)
                fail("сменившийся сертификат — отказ")
            } catch (e: IOException) {
                assertTrue(e.message, e.message!!.contains("изменился"))
            }
        }
    }

    @Test
    fun `webdav wrong password and missing folder are explained`() {
        val remoteRoot = tmp.newFolder("dav-auth")
        TestDavServer(remoteRoot, "me", "secret").use { dav ->
            val bad = RemoteServer("b", Protocol.WEBDAV, "127.0.0.1", dav.port, "me", "oops")
            try {
                NetworkFileSystems({ listOf(bad) }, File(tmp.root, "kh-b")).vfsFor(bad.rootUrl).list(bad.rootUrl)
                fail("должна быть ошибка")
            } catch (e: IOException) {
                assertTrue(e.message, e.message!!.contains("Неверное имя пользователя или пароль"))
            }
            val good = RemoteServer("g", Protocol.WEBDAV, "127.0.0.1", dav.port, "me", "secret")
            val vfs = NetworkFileSystems({ listOf(good) }, File(tmp.root, "kh-g")).vfsFor(good.rootUrl)
            assertNull(vfs.stat(Paths.join(good.rootUrl, "нет такой")))
            try {
                vfs.mkdir(Paths.join(good.rootUrl, "нет/вложенной"))
                fail("должна быть ошибка")
            } catch (e: IOException) {
                assertTrue(e.message, e.message!!.contains("Нет папки"))
            }
        }
    }

    @Test
    fun `wrong password is explained`() {
        val port = startSftp(tmp.newFolder("r"))
        val server = RemoteServer("s", Protocol.SFTP, "127.0.0.1", port, "me", "oops")
        val net = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh"))
        try {
            net.vfsFor(server.rootUrl).list(server.rootUrl)
            fail("должна быть ошибка")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("Неверное имя пользователя или пароль"))
        }
    }

    @Test
    fun `changed host key refuses to connect`() {
        val root = tmp.newFolder("r")
        val port = startSftp(root)
        val server = RemoteServer("s", Protocol.SFTP, "127.0.0.1", port, "me", "secret")
        val known = File(tmp.root, "known")
        NetworkFileSystems({ listOf(server) }, known).vfsFor(server.rootUrl).list(server.rootUrl)
        sshd!!.stop(true)
        // Тот же адрес, новый ключ — как подменённый сервер.
        startSftp(root, keyFile = File(tmp.root, "other.key"), port = port)
        try {
            NetworkFileSystems({ listOf(server) }, known).vfsFor(server.rootUrl).list(server.rootUrl)
            fail("должна быть ошибка")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("Ключ сервера"))
        }
    }

    @Test
    fun `unreachable server has a human message`() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RemoteServer("f", Protocol.FTP, "127.0.0.1", port, "me", "secret")
        val net = NetworkFileSystems({ listOf(server) }, File(tmp.root, "kh"))
        try {
            net.vfsFor(server.rootUrl).list(server.rootUrl)
            fail("должна быть ошибка")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("не отвечает"))
        }
    }

    @Test
    fun `server addresses`() {
        val s = RemoteServer("1", Protocol.SMB, "NAS", user = "Иван Петров", path = "Public/Фото")
        assertEquals("smb://%D0%98%D0%B2%D0%B0%D0%BD%20%D0%9F%D0%B5%D1%82%D1%80%D0%BE%D0%B2@nas", s.authority)
        assertEquals("${s.authority}/Public/Фото", s.startUrl)
        assertEquals("sftp://host:2222/", RemoteServer("2", Protocol.SFTP, "host", 2222).rootUrl)
    }
}
