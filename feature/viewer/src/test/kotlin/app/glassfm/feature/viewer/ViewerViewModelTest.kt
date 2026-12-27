package app.glassfm.feature.viewer

import app.glassfm.core.fs.MediaDetails
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.ViewKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class ViewerViewModelTest {
    private val main = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Подделка приложения: копия «из сети» ждёт, пока тест её отпустит. */
    private class FakeEnv : ViewerEnv {
        val pending = HashMap<String, CompletableDeferred<String>>()
        val asked = ArrayList<String>()
        val cancelled = ArrayList<String>()
        var failures = HashMap<String, String>()
        var trashable = true

        override suspend fun localFile(path: String, progress: (Float) -> Unit): String {
            asked += path
            failures.remove(path)?.let { throw IOException(it) }
            if (!path.startsWith("sftp://")) return path
            progress(0.25f)
            val wait = pending.getOrPut(path) { CompletableDeferred() }
            try {
                return wait.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled += path
                throw e
            }
        }

        override suspend fun stat(path: String) = FileItem(path, path.substringAfterLast('/'), false, 2_500_000, 1_700_000_000_000)

        override val details = MediaDetails { item -> listOf("Размеры" to "4000 × 3000", "Файл" to item.path) }

        override fun canTrash(path: String) = trashable && !path.startsWith("sftp://")
    }

    private fun item(path: String, kind: ViewKind) = ViewerItem(path, path.substringAfterLast('/'), kind)

    @Test
    fun `current and neighbours are prepared, far network copies are cancelled`() = runTest(main) {
        val env = FakeEnv()
        val items = (1..5).map { item("sftp://nas/photo$it.jpg", ViewKind.IMAGE) }
        val vm = ViewerViewModel(env, items, 1)
        val s = vm.state.value
        assertEquals(setOf("sftp://nas/photo1.jpg", "sftp://nas/photo2.jpg", "sftp://nas/photo3.jpg"), s.pages.keys)
        assertEquals("доля копии видна", PageState.Preparing(0.25f), s.pages["sftp://nas/photo2.jpg"])

        env.pending.getValue("sftp://nas/photo2.jpg").complete("/cache/photo2.jpg")
        assertEquals(PageState.Ready("/cache/photo2.jpg"), vm.state.value.pages["sftp://nas/photo2.jpg"])

        vm.onAction(ViewerAction.Page(3))
        assertTrue("дальняя недокачанная — отменена", "sftp://nas/photo1.jpg" in env.cancelled)
        assertFalse(vm.state.value.pages.containsKey("sftp://nas/photo1.jpg"))
        assertEquals("готовая остаётся", PageState.Ready("/cache/photo2.jpg"), vm.state.value.pages["sftp://nas/photo2.jpg"])
        assertTrue("sftp://nas/photo5.jpg" in vm.state.value.pages)
        assertFalse("сетевое — не в корзину", vm.state.value.canTrash)
    }

    @Test
    fun `ready pages stay within a fixed window even after visiting a long album`() = runTest(main) {
        val items = List(1_000) { item("/sdcard/$it.jpg", ViewKind.IMAGE) }
        val env = FakeEnv()
        val vm = ViewerViewModel(env, items, 0)
        for (index in items.indices) {
            vm.onAction(ViewerAction.Page(index))
            val pages = vm.state.value.pages
            assertTrue(pages.size <= 9)
            for (near in (index - 1).coerceAtLeast(0)..(index + 1).coerceAtMost(items.lastIndex)) {
                assertEquals(PageState.Ready(items[near].path), pages[items[near].path])
            }
        }
        assertEquals(1_000, env.asked.size)
        vm.onAction(ViewerAction.Page(0))
        assertEquals(setOf(items[0].path, items[1].path), vm.state.value.pages.keys)
    }

    @Test
    fun `late callbacks from an old download cannot replace a newer page or its progress`() = runTest(main) {
        val first = "/photo0"
        val items = List(5) { item("/photo$it", ViewKind.IMAGE) }
        val callbacks = mutableListOf<(Float) -> Unit>()
        val requests = mutableListOf<Continuation<String>>()
        val env = object : ViewerEnv by FakeEnv() {
            override suspend fun localFile(path: String, progress: (Float) -> Unit): String {
                if (path != first) return path
                callbacks.add(progress)
                return suspendCoroutine { requests += it }
            }
        }
        val vm = ViewerViewModel(env, items, 0)
        callbacks[0](0.1f)
        vm.onAction(ViewerAction.Retry)
        assertEquals(PageState.Preparing(0.1f), vm.state.value.pages[first])
        vm.onAction(ViewerAction.Page(4))
        callbacks[0](0.4f)
        assertFalse(vm.state.value.pages.containsKey(first))
        vm.onAction(ViewerAction.Page(0))
        callbacks[1](Float.NaN)
        assertEquals(PageState.Preparing(null), vm.state.value.pages[first])
        callbacks[1](0.7f)
        callbacks[0](0.2f)
        requests[0].resume("old")
        assertEquals(PageState.Preparing(0.7f), vm.state.value.pages[first])
        requests[1].resume("new")
        callbacks[0](1f)
        callbacks[1](1f)
        assertEquals(PageState.Ready("new"), vm.state.value.pages[first])
    }

    @Test
    fun `closing details cancels late responses and unknown sizes are not shown as zero`() = runTest(main) {
        val pending = ArrayList<Continuation<FileItem?>>()
        val env = object : ViewerEnv by FakeEnv() {
            override suspend fun stat(path: String): FileItem? = suspendCoroutine { pending.add(it) }
        }
        val vm = ViewerViewModel(env, listOf(item("/a.jpg", ViewKind.IMAGE)), 0)
        val row = FileItem("/a.jpg", "a.jpg", false, 0, 0, sizeKnown = false)
        vm.onAction(ViewerAction.Info)
        vm.onAction(ViewerAction.CloseInfo)
        pending.single().resume(row)
        assertNull(vm.state.value.info)
        vm.onAction(ViewerAction.Info)
        pending.last().resume(row)
        assertEquals("Неизвестен", vm.state.value.info!!.rows.toMap()["Размер"])
    }

    @Test
    fun `failure is explained and retry prepares again`() = runTest(main) {
        val env = FakeEnv().apply { failures["/sdcard/a.mp4"] = "Нет доступа к файлу" }
        val vm = ViewerViewModel(env, listOf(item("/sdcard/a.mp4", ViewKind.VIDEO)), 0)
        val failed = vm.state.value.pages["/sdcard/a.mp4"] as PageState.Failed
        assertTrue(failed.message, failed.message.contains("Нет доступа"))
        vm.onAction(ViewerAction.Retry)
        assertEquals(PageState.Ready("/sdcard/a.mp4"), vm.state.value.pages["/sdcard/a.mp4"])
    }

    @Test
    fun `trash rejection keeps the item and a later success preserves a new current page`() = runTest(main) {
        val items = List(3) { item("/sdcard/$it.jpg", ViewKind.IMAGE) }
        val vm = ViewerViewModel(FakeEnv(), items, 0)
        vm.onAction(ViewerAction.Trash)
        assertEquals(ViewerEvent.Trash(items.first().path), vm.events.first())
        vm.onTrashResult(items.first().path, false)
        assertTrue((vm.events.first() as ViewerEvent.Message).text.contains("Не удалось"))
        assertEquals(items, vm.state.value.items)
        assertNull(vm.state.value.pendingTrash)
        vm.onAction(ViewerAction.Trash)
        assertEquals(ViewerEvent.Trash(items.first().path), vm.events.first())
        vm.onAction(ViewerAction.Page(2))
        vm.onTrashResult(items[1].path, true)
        assertEquals(items, vm.state.value.items)
        vm.onTrashResult(items.first().path, true)
        assertEquals(items.drop(1), vm.state.value.items)
        assertEquals(items.last(), vm.state.value.current)
    }

    @Test
    fun `trash moves on and closes when nothing is left`() = runTest(main) {
        val env = FakeEnv()
        val vm = ViewerViewModel(env, listOf(item("/sdcard/a.jpg", ViewKind.IMAGE), item("/sdcard/b.jpg", ViewKind.IMAGE)), 1)
        assertTrue(vm.state.value.canTrash)
        vm.onAction(ViewerAction.Trash)
        assertEquals(ViewerEvent.Trash("/sdcard/b.jpg"), vm.events.first())
        assertEquals(2, vm.state.value.items.size)
        assertEquals("/sdcard/b.jpg", vm.state.value.pendingTrash)
        vm.onAction(ViewerAction.Trash) // повтор до ответа не добавляет вторую операцию
        vm.onTrashResult("/sdcard/b.jpg", true)
        assertNull(vm.state.value.pendingTrash)
        assertEquals(listOf("/sdcard/a.jpg"), vm.state.value.items.map { it.path })
        assertEquals(0, vm.state.value.index)
        assertTrue(vm.events.first() is ViewerEvent.Message)
        vm.onAction(ViewerAction.Trash)
        assertEquals(ViewerEvent.Trash("/sdcard/a.jpg"), vm.events.first())
        vm.onTrashResult("/sdcard/a.jpg", true)
        assertEquals(ViewerEvent.Close, vm.events.first())
        assertNull(vm.state.value.current)
        assertTrue(vm.state.value.pages.isEmpty())
        assertFalse(vm.state.value.canTrash)
        assertFalse(vm.state.value.canLocate)

        // Корзина выключена — кнопки нет, и действие ничего не делает.
        env.trashable = false
        val other = ViewerViewModel(env, listOf(item("/sdcard/c.jpg", ViewKind.IMAGE)), 0)
        assertFalse(other.state.value.canTrash)
        other.onAction(ViewerAction.Trash)
        assertEquals(1, other.state.value.items.size)
    }

    @Test
    fun `music plays on to the next track, photos do not`() = runTest(main) {
        val env = FakeEnv()
        val tracks = listOf(item("/m/1.mp3", ViewKind.AUDIO), item("/m/2.flac", ViewKind.AUDIO))
        val vm = ViewerViewModel(env, tracks, 0)
        vm.onAction(ViewerAction.Ended)
        assertEquals(1, vm.state.value.index)
        vm.onAction(ViewerAction.Ended)
        assertEquals("последний трек — остаёмся", 1, vm.state.value.index)

        val photos = ViewerViewModel(env, listOf(item("/p/1.jpg", ViewKind.IMAGE), item("/p/2.jpg", ViewKind.IMAGE)), 0)
        photos.onAction(ViewerAction.Ended)
        assertEquals(0, photos.state.value.index)
    }

    @Test
    fun `leaving fullscreen for audio or a failed page restores file actions`() = runTest(main) {
        val env = FakeEnv().apply { failures["/bad.jpg"] = "Ошибка" }
        val items = listOf(item("/track.mp3", ViewKind.AUDIO), item("/photo.jpg", ViewKind.IMAGE), item("/bad.jpg", ViewKind.IMAGE))
        val vm = ViewerViewModel(env, items, 1)
        vm.onAction(ViewerAction.ToggleChrome)
        assertFalse(vm.state.value.chrome)
        vm.onAction(ViewerAction.Page(0))
        assertTrue(vm.state.value.chrome)
        vm.onAction(ViewerAction.Page(1))
        vm.onAction(ViewerAction.ToggleChrome)
        vm.onAction(ViewerAction.Page(2))
        assertTrue(vm.state.value.chrome)
    }

    @Test
    fun `info shows media details from the local copy, size and folder`() = runTest(main) {
        val env = FakeEnv()
        val vm = ViewerViewModel(env, listOf(item("/sdcard/DCIM/a.jpg", ViewKind.IMAGE)), 0)
        vm.onAction(ViewerAction.Info)
        val info = vm.state.value.info!!
        assertEquals("a.jpg", info.name)
        val rows = info.rows.toMap()
        assertEquals("4000 × 3000", rows["Размеры"])
        assertEquals("/sdcard/DCIM/a.jpg", rows["Файл"])
        assertEquals("/sdcard/DCIM", rows["Папка"])
        assertTrue(rows.containsKey("Размер"))
        vm.onAction(ViewerAction.Back)
        assertNull("«назад» сначала закрывает сведения", vm.state.value.info)
    }

    @Test
    fun `only files the viewer can show become items`() {
        assertEquals(ViewKind.IMAGE, ViewerItem.of("/a/IMG_1.HEIC")!!.kind)
        assertEquals(ViewKind.VIDEO, ViewerItem.of("/a/clip.mkv")!!.kind)
        assertEquals(ViewKind.AUDIO, ViewerItem.of("sftp://nas/music/track.opus")!!.kind)
        assertEquals(ViewKind.PDF, ViewerItem.of("/a/book.pdf")!!.kind)
        assertNull(ViewerItem.of("/a/drawing.svg"))
        assertNull(ViewerItem.of("/a/notes.txt"))
    }
}
