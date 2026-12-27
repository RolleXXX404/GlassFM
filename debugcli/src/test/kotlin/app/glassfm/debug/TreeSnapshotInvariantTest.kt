package app.glassfm.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random

class TreeSnapshotInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun eachFileHasItsOwnFullDigestAcrossBufferBoundaries() {
        val root = tmp.newFolder("vol")
        val dir = File(root, "документы").apply { mkdir() }
        val rng = Random(272610)
        val expected = sortedMapOf<String, String>()
        for (size in listOf(0, 1, 63, 64, 65535, 65536, 65537, 132000)) {
            val file = File(dir, "$size 📘.bin")
            val bytes = ByteArray(size).also(rng::nextBytes)
            file.writeBytes(bytes)
            expected[file.relativeTo(root).path] = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        }
        val first = Trees.snapshot(root)
        assertEquals(expected.keys + dir.name, first.keys)
        assertEquals(first.keys.sorted(), first.keys.toList())
        assertTrue(first.getValue(dir.name).dir)
        assertNull(first.getValue(dir.name).hash)
        assertEquals(expected, first.filterValues { !it.dir }.mapValues { it.value.hash })
        val replaced = mutableListOf<String>()
        Trees.forEachHash(root) { replaced += it }
        assertEquals(expected.values.sorted(), replaced.sorted())
        val changed = expected.keys.last()
        File(root, changed).writeText("новый текст")
        val second = Trees.snapshot(root)
        assertEquals(listOf(changed), expected.keys.filter { first.getValue(it).hash != second.getValue(it).hash })
    }

    @Test
    fun linksToDirectoriesFilesAndMissingTargetsHaveNoTraversedContents() {
        val root = tmp.newFolder("vol")
        val outside = tmp.newFolder("outside")
        val target = File(outside, "не заходить").apply { writeText("отдельный том") }
        val links = listOf("папка" to outside, "документ" to target, "битая" to File(tmp.root, "нет"), "цикл" to root)
        for ((name, file) in links) Files.createSymbolicLink(File(root, name).toPath(), file.toPath())
        val snap = Trees.snapshot(root)
        assertEquals(links.map { it.first }.toSet(), snap.keys)
        for (node in snap.values) {
            assertTrue(node.link)
            assertFalse(node.dir)
            assertNull(node.hash)
        }
        val link = File(root, "документ").toPath()
        val replaced = File(root, "новая ссылка").toPath()
        Files.createSymbolicLink(replaced, outside.toPath())
        Files.move(replaced, link, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        assertFalse(snap == Trees.snapshot(root))
        assertEquals(target.path, snap.getValue("документ").linkTarget)
        assertEquals(listOf(root), Trees.dirs(root))
        Trees.forEachHash(root) { error("Не должно быть чтения за границами") }
        assertTrue(Trees.snapshot(File(root, "папка")).isEmpty())
        assertTrue(Trees.dirs(File(root, "папка")).isEmpty())
        assertTrue(Trees.snapshot(File(root, "удалено")).isEmpty())
    }
}
