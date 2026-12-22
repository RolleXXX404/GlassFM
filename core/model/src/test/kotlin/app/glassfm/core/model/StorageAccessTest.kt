package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageAccessTest {
    @Test
    fun `Android TV 11 reaches permissions without a special access activity`() {
        val tv = StorageAccess(television = true, sdk = 30, allFiles = false, media = false)
        val available = setOf(StoragePage.APP_DETAILS, StoragePage.APPLICATIONS, StoragePage.SETTINGS)
        assertEquals(StoragePage.APP_DETAILS, tv.open(tv.preferred) { it in available })
        assertEquals(StoragePage.APPLICATIONS, tv.open(StoragePage.APPLICATIONS) { it in available })
        assertTrue(tv.requestMedia)
        val mediaOnly = tv.copy(media = true)
        assertTrue(mediaOnly.canReadMedia)
        assertFalse(mediaOnly.allFiles)
        assertFalse(mediaOnly.requestMedia)
        assertEquals(StoragePage.APP_DETAILS, mediaOnly.open(mediaOnly.preferred) { it in available })
    }

    @Test
    fun `every subset of available pages stops after the first launch`() {
        for (tv in listOf(false, true)) for (sdk in 30..37) {
            val access = StorageAccess(tv, sdk, allFiles = false, media = false)
            val pages = StoragePage.entries
            val order = if (tv && sdk <= 32) listOf(
                StoragePage.APP_DETAILS, StoragePage.APP_FILES, StoragePage.ALL_FILES,
                StoragePage.APPLICATIONS, StoragePage.SETTINGS,
            ) else pages
            for (mask in 0 until (1 shl pages.size)) {
                val attempted = mutableListOf<StoragePage>()
                val available = pages.filter { mask and (1 shl it.ordinal) != 0 }
                val expected = order.firstOrNull { it in available }
                val opened = access.open(access.preferred) {
                    attempted += it
                    it in available
                }
                assertEquals(expected, opened)
                assertEquals(if (expected == null) order else order.take(order.indexOf(expected) + 1), attempted)
                assertEquals(attempted.distinct(), attempted)
            }
        }
    }

    @Test
    fun `permission denial and revocation never turn media access into all files`() {
        for (tv in listOf(false, true)) for (sdk in 30..37) for (media in listOf(false, true)) {
            val access = StorageAccess(tv, sdk, allFiles = true, media)
            assertNull(access.open(access.preferred) { error("разрешение уже выдано") })
            assertFalse(access.requestMedia)
            val revoked = access.copy(allFiles = false)
            assertFalse(revoked.allFiles)
            assertEquals(tv && sdk <= 32 && !media, revoked.requestMedia)
            assertEquals(tv && sdk <= 32 && media, revoked.canReadMedia)
            assertNull(revoked.open(revoked.preferred) { false })
        }
    }
}
