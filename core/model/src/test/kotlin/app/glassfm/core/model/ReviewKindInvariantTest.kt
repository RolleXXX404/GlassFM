package app.glassfm.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewKindInvariantTest {
    private val now = 1_798_000_000_000L
    private val day = 86_400_000L
    private fun row(folder: String, name: String = "день.jpg") =
        FileItem("/storage/emulated/0/$folder/$name", name, false, ReviewKind.LARGE_BYTES, now - 40 * day)

    @Test
    fun `old means strictly past the cutoff and a known modification date`() {
        for ((group, folder, days) in listOf(
            Triple(ReviewKind.DOWNLOADS, "Download", 30),
            Triple(ReviewKind.SCREENSHOTS, "DCIM/Screenshots", 28),
        )) {
            val item = row(folder)
            val limit = now - days * day
            for (ms in listOf(0L, -1L, limit, limit + 1, now, now + 1)) {
                assertFalse(group.matches(item.copy(modifiedMs = ms), folder, now))
            }
            assertTrue(group.matches(item.copy(modifiedMs = limit - 1), folder, now))
        }
    }

    @Test
    fun `folders streams links hidden and stale index rows are excluded`() {
        for (group in ReviewKind.entries) {
            val folder = if (group == ReviewKind.SCREENSHOTS) "Pictures/Screenshots" else "Download"
            val item = row(folder)
            assertTrue(group.matches(item, folder, now))
            for (wrong in listOf(
                item.copy(isDirectory = true), item.copy(isSymlink = true), item.copy(isHidden = true),
                item.copy(path = "smb://nas/$folder/день.jpg"), item.copy(name = "другое"),
                item.copy(trash = TrashInfo(item.path, now)), row("$folder/.скрыто"), row("Android/data/$folder"), row("android/OBB/$folder"),
            )) assertFalse(group.matches(wrong, folder, now))
        }
    }

    @Test
    fun `collection boundaries respect folders type and actual size`() {
        val group = ReviewKind.SCREENSHOTS
        for (dir in listOf("Screenshots", "Pictures/Screenshots/2024", "DCIM/screenshots", "Pictures/Снимки экрана")) {
            assertTrue(group.matches(row(dir), "$dir/", now))
            assertFalse(group.matches(row(dir, "text.pdf"), dir, now))
        }
        for (dir in listOf("Pictures/Screenshots2", "Pictures", "Camera", "DCIM")) {
            assertFalse(group.matches(row(dir), dir, now))
        }
        val download = row("Downloads/архивы", "doc.zip")
        assertTrue(ReviewKind.DOWNLOADS.matches(download, "Downloads/архивы/", now))
        assertFalse(ReviewKind.DOWNLOADS.matches(download, "Download/", now))
        assertFalse(ReviewKind.DOWNLOADS.matches(row("Downloads-old"), "Downloads-old", now))
        assertTrue(ReviewKind.LARGE.matches(download, "", now))
        assertFalse(ReviewKind.LARGE.matches(download.copy(sizeKnown = false), "", now))
        assertFalse(ReviewKind.LARGE.matches(download.copy(sizeBytes = ReviewKind.LARGE_BYTES - 1), "", now))
    }
}
