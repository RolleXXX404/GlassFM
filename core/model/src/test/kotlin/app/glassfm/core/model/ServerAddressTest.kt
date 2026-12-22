package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAddressTest {
    @Test
    fun `an explicitly invalid port or damaged IPv6 literal cannot select another endpoint`() {
        for (url in listOf(
            "sftp://host:0/folder", "sftp://host:65536", "https://host:x", "ftp://host:/a",
            "http://[::1", "http://[::1]text", "https://host:8080:90/", "smb://host\\folder/",
            "http://[bad:host]:123", "http://host:+80/",
        )) assertNull(url, ServerAddress.parse(url))
        assertFalse(ServerAddress.validHost("nas:2222"))
        assertFalse(ServerAddress.validHost("user@server"))
        assertEquals(1, ServerAddress.parse("sftp://host:1")?.port)
        assertEquals(65535, ServerAddress.parse("https://[::1]:65535/folder")?.port)
    }

    @Test
    fun `diagnostics never contain the password supplied in a server link`() {
        val secret = "секрет-для-теста"
        val address = ServerAddress.parse("sftp://user:$secret@nas.local:2222/files")!!
        val server = RemoteServer("1", address.protocol, address.host, password = address.password)
        assertEquals(secret, server.password)
        assertFalse(address.toString().contains(secret))
        assertFalse(server.toString().contains(secret))
        assertFalse(server.startUrl.contains(secret))
    }

    @Test
    fun `links from server settings fill the dialog`() {
        assertEquals(
            ServerAddress(Protocol.WEBDAVS, "cloud.example.com", null, "", "", "remote.php/dav/files/me@mail.ru"),
            ServerAddress.parse(" https://cloud.example.com/remote.php/dav/files/me%40mail.ru/ "),
        )
        assertEquals(
            ServerAddress(Protocol.WEBDAVS, "webdav.yandex.ru", null, "", "", ""),
            ServerAddress.parse("https://webdav.yandex.ru"),
        )
        assertEquals(
            ServerAddress(Protocol.SFTP, "nas", 2222, "me", "", "home/me/Фото 2024"),
            ServerAddress.parse("sftp://me@nas:2222/home/me/Фото%202024"),
        )
        assertEquals(
            ServerAddress(Protocol.WEBDAV, "192.168.1.5", 5005, "admin", "p@ss", "home"),
            ServerAddress.parse("http://admin:p%40ss@192.168.1.5:5005/home?x=1#top"),
        )
        // Порт по умолчанию не запоминается: поле остаётся пустым.
        assertEquals(null, ServerAddress.parse("ftp://files.local:21/pub")!!.port)
        assertEquals(ServerAddress(Protocol.WEBDAV, "fe80::1", 8080, "", "", "dav"), ServerAddress.parse("http://[fe80::1]:8080/dav"))
    }

    @Test
    fun `windows share path becomes smb`() {
        assertEquals(ServerAddress(Protocol.SMB, "NAS", null, "", "", "Public/Фото"), ServerAddress.parse("""\\NAS\Public\Фото\"""))
    }

    @Test
    fun `plain names are not links`() {
        assertNull(ServerAddress.parse("nas.local"))
        assertNull(ServerAddress.parse("192.168.1.10"))
        assertNull(ServerAddress.parse("gopher://x/"))
        assertNull(ServerAddress.parse("https://"))
    }
}
