package app.glassfm.feature.viewer.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.model.ViewKind
import app.glassfm.feature.viewer.AudioView
import app.glassfm.feature.viewer.ImageView
import app.glassfm.feature.viewer.Message
import app.glassfm.feature.viewer.PageState
import app.glassfm.feature.viewer.PdfView
import app.glassfm.feature.viewer.PlayerUi
import app.glassfm.feature.viewer.Spinner
import app.glassfm.feature.viewer.VideoView
import app.glassfm.feature.viewer.ViewerAction
import app.glassfm.feature.viewer.ViewerEvent
import app.glassfm.feature.viewer.ViewerScreen
import app.glassfm.feature.viewer.ViewerViewModel
import app.glassfm.feature.viewer.ZoomState
import app.glassfm.feature.viewer.chromePadding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Просмотр на устройстве: экран из [ViewerScreen] плюс всё от Android — декодирование фото,
 * PDF, плеер (играет только открытая страница), полный экран без системных полос, пока
 * панели спрятаны, и пауза, когда приложение уходит в фон.
 */
@Composable
fun ViewerRoute(vm: ViewerViewModel, onEvent: (ViewerEvent) -> Unit) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val snackbar = remember { SnackbarHostState() }
    val player = remember { MediaController(context) }
    DisposableEffect(player) { onDispose { player.dispose() } }
    val handle by rememberUpdatedState(onEvent)
    LaunchedEffect(vm) {
        vm.events.collect { e -> if (e is ViewerEvent.Message) launch { snackbar.showSnackbar(e.text) } else handle(e) }
    }
    BackHandler { vm.onAction(ViewerAction.Back) }

    // Панели спрятаны — спрятаны и системные полосы (вернуть — свайпом от края экрана).
    val window = remember(context) { context.findActivity()?.window }
    LaunchedEffect(ui.chrome, window) {
        val w = window ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(w, view)
        if (ui.chrome) {
            bars.show(WindowInsetsCompat.Type.systemBars())
        } else {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(window) {
        onDispose { window?.let { WindowCompat.getInsetsController(it, view).show(WindowInsetsCompat.Type.systemBars()) } }
    }

    // Играет только открытая страница; ушли с неё — плеер отпущен.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val active = ui.current
    val activeFile = active?.let { (ui.pages[it.path] as? PageState.Ready)?.file }
    LaunchedEffect(active?.path, activeFile) {
        if (active != null && activeFile != null && (active.kind == ViewKind.VIDEO || active.kind == ViewKind.AUDIO)) {
            player.open(activeFile, video = active.kind == ViewKind.VIDEO, autoplay = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        } else {
            player.release()
        }
    }
    val ended by rememberUpdatedState { vm.onAction(ViewerAction.Ended) }
    SideEffect { player.onEnded = { ended() } }
    val playing by player.ui.collectAsStateWithLifecycle()
    val art by player.art.collectAsStateWithLifecycle()
    DisposableEffect(playing.playing) {
        view.keepScreenOn = playing.playing
        onDispose { view.keepScreenOn = false }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }

    val windowSize = LocalWindowInfo.current.containerSize
    // Учитываем реальную ширину окна, но не декодируем фото на каждый пиксель при изменении размера.
    val screenLong = ((max(windowSize.width, windowSize.height).coerceIn(256, 8192) + 127) / 128) * 128
    val toggleChrome = { vm.onAction(ViewerAction.ToggleChrome) }

    ViewerScreen(
        ui,
        vm::onAction,
        page = { item, file, zoom, i ->
            val isActive = i == ui.index
            when (item.kind) {
                ViewKind.IMAGE -> ImagePage(file, screenLong, zoom, isActive, toggleChrome)
                ViewKind.PDF -> PdfPage(file, toggleChrome, ui.chrome)
                ViewKind.VIDEO -> if (isActive) {
                    VideoView(
                        playing, ui.chrome,
                        surface = { m -> VideoSurface(player, m) },
                        onToggle = player::toggle,
                        onSeek = player::seek,
                        onTap = toggleChrome,
                        controlsPadding = if (ui.chrome) PaddingValues(bottom = chromePadding().calculateBottomPadding()) else PaddingValues(),
                    )
                } else {
                    VideoPoster(file)
                }
                ViewKind.AUDIO -> {
                    AudioView(
                        if (isActive) playing else PlayerUi(),
                        item.name,
                        if (isActive) art else null,
                        hasPrev = ui.items.getOrNull(i - 1)?.kind == ViewKind.AUDIO,
                        hasNext = ui.items.getOrNull(i + 1)?.kind == ViewKind.AUDIO,
                        onToggle = player::toggle,
                        onSeek = player::seek,
                        onPrev = { vm.onAction(ViewerAction.Page(i - 1)) },
                        onNext = { vm.onAction(ViewerAction.Page(i + 1)) },
                        contentPadding = chromePadding(),
                    )
                }
            }
        },
        snackbar = snackbar,
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun ImagePage(file: String, screenLong: Int, zoom: ZoomState, active: Boolean, onTap: () -> Unit) {
    var loaded by remember(file, screenLong) { mutableStateOf<Result<LoadedImage>?>(null) }
    LaunchedEffect(file, screenLong) {
        loaded = try {
            Result.success(Images.load(file, screenLong))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    DisposableEffect(file, screenLong) { onDispose { loaded?.getOrNull()?.close() } }
    when (val r = loaded) {
        null -> Centered { Spinner() }
        else -> r.fold(
            { ImageView(it.content, zoom, active, onTap) },
            { e -> Centered { Message(e.message ?: "Не удалось показать изображение") } },
        )
    }
}

@Composable
private fun PdfPage(file: String, onTap: () -> Unit, chrome: Boolean) {
    var doc by remember(file) { mutableStateOf<Result<PdfDocument>?>(null) }
    LaunchedEffect(file) {
        doc = try {
            Result.success(PdfDocument.open(file))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    DisposableEffect(file) { onDispose { doc?.getOrNull()?.close() } }
    when (val d = doc) {
        null -> Centered { Spinner() }
        else -> d.fold(
            { PdfView(it.content, onTap, if (chrome) chromePadding() else PaddingValues()) },
            { e -> Centered { Message(e.message ?: "Не удалось открыть PDF") } },
        )
    }
}

/** Соседняя (ещё не открытая) страница с видео: первый кадр и значок «играть». */
@Composable
private fun VideoPoster(file: String) {
    val frame by produceState<ImageBitmap?>(null, file) { value = videoPoster(file) }
    Centered {
        frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        Icon(GlassIcons.Play, null, Modifier.size(56.dp), tint = GlassColors.OnStage.copy(alpha = 0.85f))
    }
}

/** Поверхность видео: TextureView — её можно анимировать и обрезать, как любой элемент Compose. */
@Composable
private fun VideoSurface(player: MediaController, modifier: Modifier) {
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var surface: Surface? = null

                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        surface = Surface(st).also(player::attach)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        surface?.let { player.detach(it); it.release() }
                        surface = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
        modifier = modifier,
    )
}
