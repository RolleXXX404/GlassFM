package app.glassfm.core.fs

import app.glassfm.core.model.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StorageRoutingInvariantTest {
    private val home = "/storage/emulated/0"
    private val data = "/data/user/0/app.glassfm"
    private val folder = "$home/Android/data/app.glassfm/files"
    private val routing = StorageRouting(data, folder, home)

    @Test
    fun storageAliasesUseTheSameRouteAsThePrimaryVolume() {
        for (root in listOf(home, "/sdcard", "/storage/self/primary", "/mnt/sdcard", "/mnt/user/0/primary")) {
            for (relative in listOf("", "/", "/Download", "/Android/media", "/Android/data-backup", "/My/Android/obb",
                "/Android/data/app.glassfm/files", "/Android/data/app.glassfm/files/partial")) {
                assertFalse(root + relative, routing.needsPrivileges(root + relative))
            }
            for (relative in listOf("/Android/data", "/ANDROID/ObB", "/Android/data/other", "/Android/data/app.glassfm/files-old")) {
                assertTrue(root + relative, routing.needsPrivileges(root + relative))
            }
        }
    }

    @Test
    fun onlyWholeFoldersAtTheVolumeRootAreSpecial() {
        for (root in listOf(home, "/storage/emulated/12", "/storage/1234-ABCD")) {
            for (tail in listOf("Android/data", "android/OBB", "ANDROID/Data/org.example", "Android/obb/")) {
                assertTrue("$root/$tail", routing.needsPrivileges("$root/$tail"))
                assertFalse("$root/Books/$tail", routing.needsPrivileges("$root/Books/$tail"))
            }
            for (tail in listOf("Androids/data", "Android/data2", "Android/obb-copy", "Android/Data ", "Android/media")) {
                assertFalse("$root/$tail", routing.needsPrivileges("$root/$tail"))
            }
        }
    }

    @Test
    fun appPathsDoNotIncludeSiblingsWithTheSamePrefix() {
        for (path in listOf(data, "$data/", "$data/cache", "$data/cache/Android/data", folder, "$folder/a")) {
            assertFalse(path, routing.needsPrivileges(path))
        }
        for (path in listOf("/", "/system", "/sdcard-old", "$data.debug", "${data}2/cache", "$folder-old")) {
            assertTrue(path, routing.needsPrivileges(path))
        }
        val fallback = StorageRouting(data, "$data/workspace", home)
        assertFalse(fallback.needsPrivileges("$data/workspace/note.txt"))
        assertTrue(fallback.needsPrivileges(folder))
        for (protocol in listOf("smb", "ftp", "sftp", "https")) {
            assertFalse(routing.needsPrivileges("$protocol://host/Android/data"))
        }
    }

    @Test
    fun rootAndBoundaryLookupMatchesTheSegmentBasedDefinition() {
        fun reference(path: String): String? {
            if (!path.startsWith("/storage/")) return null
            val parts = path.split('/')
            if (parts[2].isEmpty() || parts[2] == "self") return null
            if (parts[2] == "emulated") {
                val user = parts.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: return null
                return "/storage/emulated/$user"
            }
            return "/storage/${parts[2]}"
        }
        val random = Random(272411)
        val names = listOf("", "emulated", "self", "selfie", "emulated2", "0000-AAAA", "0", "7", "диск", "two words", "🌿")
        val roots = listOf("/storage", "/storage/", "/storage/self/", "/storage/emulated/", "/storage2/", "/mnt/", "/")
        repeat(5_000) {
            val prefix = roots.random(random)
            val path = prefix + List(random.nextInt(0, 9)) { names.random(random) }.joinToString("/")
            assertEquals(path, reference(path), Volumes.rootOf(path))
            val normalized = prefix.trimEnd('/')
            val expected = path.length > normalized.length + 1 && path.startsWith("$normalized/")
            assertEquals(path, expected, Paths.isInside(path, prefix))
        }
    }
}
