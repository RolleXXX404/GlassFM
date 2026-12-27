package app.glassfm.feature.viewer.android

import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.view.Surface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.glassfm.feature.viewer.PlaybackFocus
import app.glassfm.feature.viewer.PlayerUi
import app.glassfm.feature.viewer.RasterBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Один MediaPlayer на весь просмотр: играет только открытая страница (видео или трек).
 * Звук берёт фокус: звонок или другой плеер — пауза. Ушли со страницы — плеер отпущен.
 */
internal class MediaController(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui

    private var player: MediaPlayer? = null
    private var startWhenReady = false
    private var surface: Surface? = null
    private var ticker: Job? = null
    private var meta: Job? = null
    private val focus = PlaybackFocus<AudioFocusRequest>(
        acquire = { lost ->
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        scope.launch { lost() }
                    }
                }
                .build()
            request.takeIf { audio?.requestAudioFocus(it) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
        },
        release = { audio?.abandonAudioFocusRequest(it) },
    )

    /** Доиграл до конца. */
    var onEnded: () -> Unit = {}

    private val _art = MutableStateFlow<ImageBitmap?>(null)
    val art: StateFlow<ImageBitmap?> = _art

    fun open(path: String, video: Boolean, autoplay: Boolean) {
        release()
        try {
            val mp = MediaPlayer()
            player = mp
            startWhenReady = autoplay
            prepare(mp, path, video)
        } catch (_: Exception) {
            fail("Не удалось открыть файл. Проверьте доступ или выберите другое приложение.")
        }
    }

    private fun fail(message: String = "Не удалось воспроизвести файл. Попробуйте открыть его в другом приложении.") {
        release()
        _ui.value = PlayerUi(error = message)
    }

    private fun prepare(mp: MediaPlayer, path: String, video: Boolean) {
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(if (video) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        mp.setOnPreparedListener {
            if (player !== mp) return@setOnPreparedListener
            try {
                _ui.update { it.copy(ready = true, durationMs = mp.duration.toLong().coerceAtLeast(0), videoWidth = mp.videoWidth, videoHeight = mp.videoHeight) }
                if (startWhenReady) play()
                startWhenReady = false
            } catch (_: IllegalStateException) {
                fail()
            }
        }
        mp.setOnVideoSizeChangedListener { _, w, h -> if (player === mp) _ui.update { it.copy(videoWidth = w, videoHeight = h) } }
        mp.setOnCompletionListener {
            if (player !== mp) return@setOnCompletionListener
            stopTicker()
            _ui.update { it.copy(playing = false, positionMs = it.durationMs) }
            focus.abandon()
            onEnded()
        }
        mp.setOnErrorListener { _, _, _ ->
            if (player === mp) fail()
            true
        }
        surface?.let(mp::setSurface)
        mp.setDataSource(path)
        mp.prepareAsync()
        if (!video) meta = scope.launch { readTags(mp, path) }
    }

    /** Сбой необязательной обложки не прерывает воспроизведение и не скрывает теги. */
    private suspend fun readTags(owner: MediaPlayer, path: String) {
        val (tags, picture) = try {
            withContext(Dispatchers.IO) {
                MediaMetadataRetriever().use { r ->
                    r.setDataSource(path)
                    fun tag(key: Int) = r.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
                    val tags = Triple(
                        tag(MediaMetadataRetriever.METADATA_KEY_TITLE),
                        tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                        tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                    )
                    val picture = try {
                        r.embeddedPicture?.let(::artwork)
                    } catch (_: OutOfMemoryError) {
                        null
                    } catch (_: RuntimeException) {
                        null
                    }
                    tags to picture
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        if (player !== owner) return
        _ui.update { it.copy(title = tags.first, artist = tags.second, album = tags.third) }
        _art.value = picture
    }

    private fun artwork(bytes: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null
        val budget = RasterBudget(Runtime.getRuntime().maxMemory())
        val options = BitmapFactory.Options().apply { inSampleSize = budget.sample(width, height, maxOf(width, height), 800) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }

    /** Поверхность видео появилась (или новая страница со своей поверхностью). */
    fun attach(s: Surface) {
        surface = s
        runCatching { player?.setSurface(s) }
    }

    /** Поверхность уходит. Чужую (уже сменённую) не трогаем: старая страница гаснет позже, чем загорается новая. */
    fun detach(s: Surface) {
        if (surface !== s) return
        surface = null
        runCatching { player?.setSurface(null) }
    }

    fun toggle() = if (_ui.value.playing) pause() else play()

    fun play() {
        val mp = player ?: return
        val state = _ui.value
        if (!state.ready || state.playing || !focus.request(::pause)) return
        try {
            if (state.durationMs > 0 && state.positionMs >= state.durationMs) mp.seekTo(0)
            mp.start()
            _ui.update { it.copy(playing = true) }
            startTicker()
        } catch (_: RuntimeException) {
            fail()
        }
    }

    fun pause() {
        val mp = player ?: return
        // До onPrepared запрос позиции сам по себе способен перевести MediaPlayer в состояние ошибки.
        startWhenReady = false
        if (!_ui.value.ready) return
        if (_ui.value.playing) {
            try {
                mp.pause()
            } catch (_: IllegalStateException) {
                fail()
                return
            }
        }
        stopTicker()
        focus.abandon()
        _ui.update { it.copy(playing = false, positionMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(it.positionMs)) }
    }

    fun seek(ms: Long) {
        val mp = player ?: return
        val current = _ui.value
        if (!current.ready || current.durationMs <= 0) return
        val target = ms.coerceIn(0L, current.durationMs)
        runCatching { mp.seekTo(target, MediaPlayer.SEEK_CLOSEST) }
            .onSuccess { _ui.update { it.copy(positionMs = target) } }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                player?.let { mp -> runCatching { mp.currentPosition.toLong() }.getOrNull()?.let { p -> _ui.update { it.copy(positionMs = p) } } }
                delay(250)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    fun release() {
        startWhenReady = false
        _art.value = null
        stopTicker()
        meta?.cancel()
        focus.abandon()
        player?.let { mp ->
            player = null
            runCatching { mp.setSurface(null) }
            runCatching { mp.release() }
        }
        _ui.value = PlayerUi()
    }

    fun dispose() {
        release()
        scope.cancel()
    }
}

/** Кадр из видео для соседней (неоткрытой) страницы — чтобы листание не показывало пустоту. */
internal suspend fun videoPoster(path: String): ImageBitmap? = withContext(Dispatchers.IO) {
    try {
        MediaMetadataRetriever().use { r ->
            r.setDataSource(path)
            r.getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1280, 1280)?.asImageBitmap()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    }
}
