package app.glassfm.core.nativebridge

import app.glassfm.core.model.FileCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Формат ответов ядра (meta.rs): записи через NUL, поля через '/', имя или путь — последним. */
class NativePayloadTest {
    @Test
    fun `listing keeps slashes out of names and reads flags`() {
        val payload = listOf("d/0/1700000000000/12/Фото", "dl/0/1/-1/link", "-/42/5/-1/a b.txt").joinToString("\u0000")
        val items = NativePayload.list("/storage/emulated/0", payload)
        assertEquals(listOf("Фото", "link", "a b.txt"), items.map { it.name })
        assertEquals(12, items[0].childCount)
        assertTrue(items[1].isDirectory && items[1].isSymlink)
        assertEquals("/storage/emulated/0/a b.txt", items[2].path)
        assertEquals(42, items[2].sizeBytes)
    }

    @Test(expected = IOException::class)
    fun `errors start with an exclamation mark`() {
        NativePayload.list("/x", "!Нет доступа к папке")
    }

    @Test
    fun `search results carry full paths`() {
        val items = NativePayload.search("-/10/5//storage/emulated/0/DCIM/a.jpg\u0000d/0/6//storage/emulated/0/Docs")
        assertEquals("/storage/emulated/0/DCIM/a.jpg", items[0].path)
        assertEquals("a.jpg", items[0].name)
        assertTrue(items[1].isDirectory)
    }

    @Test
    fun `scan has totals children and top files`() {
        val payload = listOf(
            "S/3/2/10/20/0/0/0/0/5",
            "C/d/30/2/7/Photos",
            "C/-/5/1/8/README",
            "T/20/9//r/Photos/clip.mp4",
        ).joinToString("\u0000")
        val a = NativePayload.scan("/r", payload)
        assertEquals(3, a.fileCount)
        assertEquals(20L, a.bytesByCategory[FileCategory.VIDEO])
        assertEquals(35, a.scannedBytes)
        assertEquals(listOf("Photos", "README"), a.children.map { it.name })
        assertEquals("/r/Photos/clip.mp4", a.largestFiles.single().path)
    }

    @Test
    fun `empty payload is an empty folder`() {
        assertTrue(NativePayload.list("/x", "").isEmpty())
    }
}
