package harness

import androidx.compose.ui.text.TextRange
import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.feature.editor.CodeTool
import app.glassfm.feature.editor.EditorAction
import app.glassfm.feature.editor.EditorEvent
import app.glassfm.feature.editor.EditorViewModel
import app.glassfm.feature.editor.onAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.file.Files

internal fun codeActionChecks() = runBlocking {
    val root = Files.createTempDirectory("glassfm-code-").toFile()
    try {
        withTimeout(30_000) {
            val file = root.resolve("code.html")
            val body = "<img src='" + "X".repeat(730_000) + "'>"
            val head = "\uFEFF<h1>Свет</h1>\r\n"
            val tail = "\r\n<main></main>"
            val before = head + body + tail
            file.writeText(before)
            val v = LocalVfs()
            val vm = withContext(Dispatchers.Main) { EditorViewModel(VfsResolver { v }, file.path) }
            try {
                withContext(Dispatchers.Main) {
                    check(vm.state.first { !it.loading }.error == null)
                    vm.text.edit { selection = TextRange(8, 4) }
                    vm.onAction(EditorAction.Code(CodeTool.QUOTES))
                    check(vm.text.text.startsWith("<h1>\"Свет\"</h1>") && vm.text.selection == TextRange(9, 5))
                    vm.onAction(EditorAction.Undo)
                    check(!vm.state.value.modified && vm.text.selection == TextRange(8, 4))
                    vm.onAction(EditorAction.Code(CodeTool.COMMENT))
                    check(vm.text.text.startsWith("<h1><!-- Свет --></h1>"))
                    vm.onAction(EditorAction.Code(CodeTool.COMMENT))
                    check(!vm.state.value.modified)
                    vm.jump(2, 450_000)
                    vm.editCode(CodeTool.DUPLICATE)
                    check(vm.state.value.processing)
                    // Переставили курсор до публикации результата фоновой команды.
                    vm.text.edit { selection = TextRange(1) }
                    check(!vm.state.first { !it.processing }.modified)
                    check(vm.events.first() is EditorEvent.Message)
                    check(vm.text.selection == TextRange(1))
                    vm.jump(2, 450_000)
                    vm.editCode(CodeTool.DUPLICATE)
                    val after = vm.state.first { !it.processing }
                    check(after.modified && after.page!!.totalLines == 4)
                    check(vm.text.text.length <= 16_384)
                    vm.undo()
                    check(!vm.state.value.modified)
                    vm.redo()
                    vm.save()
                    check(!vm.state.first { !it.saving }.modified)
                }
                check(file.readBytes().contentEquals((head + body + "\r\n" + body + tail).toByteArray()))
            } finally {
                vm.viewModelScope.cancel()
            }
            println("OK • выделение, отмена команд кода, защита от устаревшей правки и длинная строка с BOM и CRLF")
        }
    } finally { root.deleteRecursively() }
}
