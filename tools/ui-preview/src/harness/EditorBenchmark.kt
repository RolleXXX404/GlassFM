package harness

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewModelScope
import app.glassfm.core.designsystem.GlassTheme
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.feature.editor.EditorDocument
import app.glassfm.feature.editor.EditorScreen
import app.glassfm.feature.editor.EditorViewModel
import app.glassfm.feature.editor.onAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.time.TimeSource
import kotlin.time.measureTime

/** Один и тот же редактор и файловый слой. Создание образца и запись PNG не входят в замер. */
private data class Measurement(val load: Long, val frame: Long, val field: Int)

private suspend fun measureEditor(file: File, source: String): Measurement {
    val fs = LocalVfs()
    val start = TimeSource.Monotonic.markNow()
    val vm = withContext(Dispatchers.Main) { EditorViewModel(VfsResolver { fs }, file.path) }
    try {
        val state = withTimeout(30_000) { vm.state.first { !it.loading } }
        val load = start.elapsedNow().inWholeMilliseconds
        check(!state.readOnly && state.error == null) { state.error ?: "Неожиданный режим чтения" }
        val page = checkNotNull(state.page)
        check(page.offset == 0 && page.totalLength == source.length)
        check(page.length in 1..EditorDocument.PART_LENGTH && vm.text.text.length == page.length)
        check(source.startsWith(vm.text.text.toString()))
        val clock = FrameDispatcher()
        val scene = ImageComposeScene(width = 720, height = 1280, density = Density(2f), coroutineContext = clock.dispatcher) {
            GlassTheme { EditorScreen(state, vm.text, vm::onAction, snack()) }
        }
        try {
            val first = measureTime {
                clock.flush(0)
                scene.render(0L).close()
            }
            check(!vm.state.value.modified)
            return Measurement(load, first.inWholeMilliseconds, page.length)
        } finally {
            scene.close()
        }
    } finally {
        vm.viewModelScope.cancel()
    }
}

/** Проверяем объём работы на каждом запуске. Время зависит от устройства и нагрузки. */
internal fun benchmarkEditor() = runBlocking {
    val root = Files.createTempDirectory("glassfm-bench-").toFile()
    try {
        val file = root.resolve("page.html")
        val prefix = "<!doctype html><body>"
        val suffix = "</body>"
        val data = "R0lGODlh"
        val warm = prefix + "<span class=\"tag\">text</span>\n".repeat(15) + suffix
        file.writeText(warm)
        measureEditor(file, warm)
        println("Compose Desktop 720 × 1280, медианы трёх открытий после прогрева")
        fun repeatBlock(block: String) = block.repeat(1_400_000 / block.length)
        val cases = listOf(
            "Непрерывная строка" to { repeatBlock(data) },
            "Плотная разметка" to { repeatBlock("<span class=\"code\">text</span>") },
            "Короткие строки" to { repeatBlock("<span class=\"tag\">text</span>\n") },
            "Длинный атрибут" to { "<img src='data:image/gif;base64,${repeatBlock(data)}'>" },
        )
        for ((name, sample) in cases) {
            val body = sample()
            val html = prefix + body + suffix
            file.writeText(html)
            val runs = List(3) { measureEditor(file, html) }
            val field = runs.map { it.field }.distinct().single()
            val load = runs.map { it.load }.sorted()[1]
            val frame = runs.map { it.frame }.sorted()[1]
            check(file.readText() == html)
            println("$name — ${file.length()} байт, поле $field, открытие $load мс, первый кадр $frame мс")
        }
    } finally {
        root.deleteRecursively()
    }
}
