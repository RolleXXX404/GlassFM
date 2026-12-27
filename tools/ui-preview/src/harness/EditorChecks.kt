package harness

import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.feature.editor.EditorEvent
import app.glassfm.feature.editor.EditorPrompt
import app.glassfm.feature.editor.EditorQuestion
import app.glassfm.feature.editor.EditorReply
import app.glassfm.feature.editor.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files

/** Сохранение из модели через настоящий локальный Vfs, без доступа к файлам пользователя. */
internal fun editorSaveChecks() = runBlocking {
    val tmp = Files.createTempDirectory("glassfm-editor-").toFile()
    try {
        withTimeout(30_000) {
            val file = File(tmp, "old.txt")
            val cp1251 = Charset.forName("windows-1251")
            val original = "Заметки\r\n".toByteArray(cp1251)
            file.writeBytes(original)
            val vfs = LocalVfs()
            val vm = withContext(Dispatchers.Main) { EditorViewModel(VfsResolver { vfs }, file.absolutePath) }
            try {
                check(vm.state.first { !it.loading }.error == null)
                withContext(Dispatchers.Main) {
                    vm.text.edit { append("Дописано 🌅") }
                    vm.save(thenClose = true)
                }
                suspend fun awaitPrompt(question: EditorQuestion): EditorPrompt {
                    val prompt = checkNotNull(vm.state.first { !it.saving }.prompt)
                    check(prompt.question == question)
                    return prompt
                }
                val first = awaitPrompt(EditorQuestion.USE_UTF8)
                check(file.readBytes().contentEquals(original))
                withContext(Dispatchers.Main) {
                    vm.answer(first, EditorReply.DISCARD)
                    check(vm.state.value.prompt === first)
                    vm.answer(first, EditorReply.CANCEL)
                    vm.answer(first, EditorReply.CONFIRM)
                    check(!vm.state.value.saving)
                    vm.requestClose()
                }
                val close = awaitPrompt(EditorQuestion.SAVE_CHANGES)
                withContext(Dispatchers.Main) { vm.answer(close, EditorReply.CONFIRM) }
                val encoding = awaitPrompt(EditorQuestion.USE_UTF8)
                file.writeText("Другая редакция")
                withContext(Dispatchers.Main) {
                    vm.answer(first, EditorReply.CONFIRM)
                    check(vm.state.value.prompt === encoding)
                    vm.answer(encoding, EditorReply.CONFIRM)
                }
                val conflict = awaitPrompt(EditorQuestion.OVERWRITE)
                check(file.readText() == "Другая редакция")
                file.writeText("Ещё одна редакция")
                withContext(Dispatchers.Main) { vm.answer(conflict, EditorReply.CONFIRM) }
                val latest = awaitPrompt(EditorQuestion.OVERWRITE)
                check(file.readText() == "Ещё одна редакция")
                withContext(Dispatchers.Main) {
                    vm.answer(conflict, EditorReply.CONFIRM)
                    check(vm.state.value.prompt === latest)
                    vm.answer(latest, EditorReply.CONFIRM)
                }
                val state = vm.state.first { !it.saving }
                check(state.prompt == null && state.format?.charset == "UTF-8")
                check(file.readText() == "Заметки\r\nДописано 🌅") { file.readText() }
                check(vm.events.first() == EditorEvent.Message("Сохранено"))
                check(vm.events.first() == EditorEvent.Close)
                check(tmp.list()!!.size == 1)
                println("OK • отмена смены кодировки, две внешние правки и сохранение в UTF-8 с переносами CRLF")
            } finally {
                vm.viewModelScope.cancel()
            }
        }
    } finally {
        tmp.deleteRecursively()
    }
}
