package app.glassfm.feature.editor

import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.isLeftover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class EditorFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val files by lazy { EditorFiles(VfsResolver { LocalVfs(trashRootFor = { null }) }) }

    private fun leftovers() = tmp.root.walkTopDown().filter { isLeftover(it.name) }.toList()

    @Test
    fun saveReplacesWholeFileAndLeavesNothingBehind() {
        val f = File(tmp.root, "notes.txt").apply { writeText("старое") }
        val loaded = files.load(f.path, 1_000)
        assertNotNull(files.save(f.path, "новое".toByteArray(), loaded.stamp, overwrite = false))
        assertEquals("новое", f.readText())
        assertEquals(emptyList<File>(), leftovers())
    }

    @Test
    fun foreignEditIsNotOverwrittenSilently() {
        val f = File(tmp.root, "config.ini").apply { writeText("a=1") }
        val loaded = files.load(f.path, 1_000)
        f.writeText("a=1\nb=2")
        f.setLastModified(f.lastModified() + 5_000)
        assertNull(files.save(f.path, "a=3".toByteArray(), loaded.stamp, overwrite = false))
        assertEquals("чужие правки на месте", "a=1\nb=2", f.readText())
        assertNotNull(files.save(f.path, "a=3".toByteArray(), loaded.stamp, overwrite = true))
        assertEquals("a=3", f.readText())
    }

    @Test
    fun editingThroughSymlinkKeepsTheLink() {
        val target = File(tmp.root, "real.conf").apply { writeText("x") }
        val link = File(tmp.root, "link.conf")
        Files.createSymbolicLink(link.toPath(), target.toPath())
        val loaded = files.load(link.path, 1_000)
        files.save(link.path, "y".toByteArray(), loaded.stamp, overwrite = false)
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals("y", target.readText())
    }

    @Test
    fun executableScriptStaysExecutable() {
        val f = File(tmp.root, "run.sh").apply { writeText("echo 1") }
        Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rwxr-x---"))
        val loaded = files.load(f.path, 1_000)
        files.save(f.path, "echo 2".toByteArray(), loaded.stamp, overwrite = false)
        assertEquals("rwxr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
    }

    @Test(expected = java.io.IOException::class)
    fun growingFileStopsAtTheLimit() {
        val f = File(tmp.root, "big.log").apply { writeBytes(ByteArray(2_000)) }
        files.load(f.path, 1_000)
    }
}
