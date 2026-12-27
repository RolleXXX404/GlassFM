package harness

import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.feature.editor.EditorAction
import app.glassfm.feature.editor.EditorEvent
import app.glassfm.feature.editor.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.file.Files

/** Одна длинная строка HTML не должна целиком попадать в BasicTextField даже при поиске. */
internal fun largeEditorChecks() = runBlocking {
    val tmp = Files.createTempDirectory("glassfm-large-editor-").toFile()
    try {
        val file = tmp.resolve("large.html")
        val html = buildString {
            append("\uFEFF<!DOCTYPE html><html><head><title>Старт</title></head><body>")
            repeat(100_000) { append("<i>").append(1_000_000 + it).append("</i>") }
            append("<footer>Финиш</footer></body></html>\r\n")
        }
        file.writeText(html)
        val vfs = LocalVfs()
        val vm = withContext(Dispatchers.Main) { EditorViewModel(VfsResolver { vfs }, file.absolutePath) }
        try {
            withTimeout(30_000) {
                withContext(Dispatchers.Main) {
                    fun checkField() {
                        val length = vm.text.text.length
                        check(length in 1..65_536) { "В поле ввода попало $length символов HTML" }
                    }

                    val loaded = vm.state.first { !it.loading }
                    check(loaded.error == null && !loaded.readOnly && !loaded.modified)
                    checkField()
                    val tail = html.indexOf("Финиш") - 1 // BOM не входит в редактируемое содержимое.
                    vm.jump(1, tail + 1)
                    check(vm.state.value.page!!.offset + vm.text.selection.start == tail)
                    check(vm.text.text.drop(vm.text.selection.start).startsWith("Финиш"))
                    check(!vm.state.value.modified)
                    vm.jump(1, 1)
                    val title = vm.text.text.indexOf("Старт")
                    check(title >= 0)
                    vm.text.edit { replace(title, title + "Старт".length, "Начало 🌅") }
                    Snapshot.sendApplyNotifications()
                    vm.state.first { it.modified }

                    vm.toggleFind()
                    vm.setFind("Финиш")
                    check(vm.state.first { it.matches != null }.matches?.count == 1)
                    vm.findNext()
                    checkField()
                    val range = vm.text.selection
                    check(vm.text.text.subSequence(range.min, range.max).toString() == "Финиш")
                    vm.text.edit { replace(range.min, range.max, "Конец") }
                    vm.save()
                }
                val saved = vm.state.first { !it.saving }
                check(saved.prompt == null && !saved.modified)
                check(vm.events.first() == EditorEvent.Message("Сохранено"))
                val expected = html.replaceFirst("Старт", "Начало 🌅").replaceFirst("Финиш", "Конец")
                check(file.readBytes().contentEquals(expected.toByteArray())) { "HTML изменился вне двух правок" }
                withContext(Dispatchers.Main) {
                    vm.toggleFind()
                    vm.goToPage(0)
                    check("Начало 🌅" in vm.text.text && !vm.state.value.modified)
                    vm.undo()
                    check("Финиш" in vm.text.text && vm.state.value.modified)
                    vm.redo()
                    check("Конец" in vm.text.text && !vm.state.value.modified)
                    val page = vm.state.value.page!!
                    val before = vm.text.text.toString()
                    val insert = "<a>Строка</a>\n".repeat(900)
                    vm.insertLarge(EditorAction.LargeInput(page.index, before, insert + before, insert.length))
                    val expanded = vm.state.first { !it.processing }
                    check(expanded.modified && expanded.page!!.totalLength == page.totalLength + insert.length)
                    check(vm.text.text.length <= 16_384)
                    vm.undo()
                    check(!vm.state.value.modified && vm.text.text.toString() == before)
                    vm.goToPage(0)
                    vm.insertLarge(EditorAction.LargeInput(page.index, before, insert, 0))
                    check(!vm.state.value.modified && "Начало 🌅" in vm.text.text)
                }
                check(file.readBytes().contentEquals(expected.toByteArray()))
                println("OK • HTML 1,4 МБ в одной строке, поиск и правки обоих концов без потери данных")
            }
        } finally {
            vm.viewModelScope.cancel()
        }
    } finally {
        tmp.deleteRecursively()
    }
}
