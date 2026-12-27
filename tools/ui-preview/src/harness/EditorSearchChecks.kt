package harness

import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.feature.editor.EditorEvent
import app.glassfm.feature.editor.EditorQuestion
import app.glassfm.feature.editor.EditorReply
import app.glassfm.feature.editor.EditorViewModel
import app.glassfm.feature.editor.MatchOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.file.Files

internal fun editorSearchChecks() = runBlocking {
    val root = Files.createTempDirectory("glassfm-search-").toFile()
    try {
        withTimeout(30_000) {
            val file = root.resolve("report.html")
            val original = "a".repeat(2 * 1024 * 1024 + 2045) + "граница\nпоследняя строка"
            file.writeText(original)
            val v = LocalVfs()
            val vm = withContext(Dispatchers.Main) { EditorViewModel(VfsResolver { v }, file.path) }
            try {
                withContext(Dispatchers.Main) {
                    check(vm.state.first { !it.loading }.readOnly)
                    vm.jump(2, 2)
                    val target = vm.state.first { it.readTarget != null }.readTarget!!
                    check(!target.match && target.offset == original.indexOf("последняя") + 1)
                    vm.toggleFind()
                    check(vm.state.value.findOpen) { "В большом документе нет поиска" }
                    vm.setFind("Граница")
                    check(vm.state.first { it.matches != null }.matches?.count == 1)
                    vm.findNext()
                    check(vm.state.value.readTarget?.offset == original.indexOf("граница"))
                    vm.toggleReplace()
                    vm.replaceAll()
                    vm.save()
                    check(!vm.state.value.replaceOpen && vm.state.value.prompt == null)
                    check(vm.text.text.isEmpty() && !vm.state.value.modified)
                }
                check(file.readText() == original)
            } finally {
                vm.viewModelScope.cancel()
            }

            val page = root.resolve("notes.html")
            val html = "x".repeat(8190) + "Text" + "\n".repeat(400) + "text TEXT textile"
            page.writeText(html)
            val edit = withContext(Dispatchers.Main) { EditorViewModel(VfsResolver { v }, page.path) }
            try {
                withContext(Dispatchers.Main) {
                    check(!edit.state.first { !it.loading }.readOnly)
                    edit.toggleReplace()
                    edit.setFind("text")
                    check(edit.state.first { it.matches != null }.matches!!.count == 4)
                    edit.setOptions(MatchOptions(matchCase = true, wholeWords = true))
                    check(edit.state.first { it.matches != null }.matches!!.count == 1)
                    edit.setOptions(MatchOptions())
                    check(edit.state.first { it.matches != null }.matches!!.count == 4)
                    edit.findNext()
                    check(edit.text.selection.length == 4)
                    check(edit.state.value.page!!.last > edit.state.value.page!!.index)
                    edit.setReplacement("ключ")
                    edit.replaceNext()
                    check(edit.state.first { it.matches != null }.matches!!.count == 3)
                    edit.undo()
                    check(!edit.state.value.modified)
                    check(edit.state.first { it.matches != null }.matches!!.count == 4)
                    edit.replaceAll()
                    val old = edit.state.value.prompt!!
                    check(old.question == EditorQuestion.REPLACE_ALL)
                    edit.answer(old, EditorReply.CANCEL)
                    edit.replaceAll()
                    val current = edit.state.value.prompt!!
                    edit.answer(old, EditorReply.CONFIRM)
                    check(edit.state.value.prompt === current)
                    edit.answer(current, EditorReply.CONFIRM)
                    check(edit.state.first { !it.processing && it.matches != null }.matches!!.count == 0)
                    check(edit.state.value.modified)
                    check(page.readText() == html)
                    edit.undo()
                    check(!edit.state.value.modified && edit.state.value.canRedo)
                    edit.redo()
                    edit.save()
                    check(!edit.state.first { !it.saving }.modified)
                    check(edit.events.first { it == EditorEvent.Message("Сохранено") } == EditorEvent.Message("Сохранено"))
                    check(page.readText() == html.replace("text", "ключ", ignoreCase = true))
                    edit.setFind("ключ")
                    edit.state.first { it.matches != null }
                    edit.replaceAll()
                    val stale = edit.state.value.prompt!!
                    edit.text.edit { append("!") }
                    Snapshot.sendApplyNotifications()
                    edit.answer(stale, EditorReply.CONFIRM)
                    check(!edit.state.value.processing && edit.text.text.endsWith("!"))
                }
            } finally {
                edit.viewModelScope.cancel()
            }
        }
        println("OK • поиск в режиме чтения, регистр, целые слова, замена на стыке и отмена всех замен")
    } finally { root.deleteRecursively() }
}
