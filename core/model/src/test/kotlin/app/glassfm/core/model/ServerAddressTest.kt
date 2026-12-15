package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAddressTest {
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
