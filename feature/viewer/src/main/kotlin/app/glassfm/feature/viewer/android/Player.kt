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
import app.glassfm.feature.viewer.PlayerUi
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
    private var focus: AudioFocusRequest? = null

    /** Доиграл до конца. */
    var onEnded: () -> Unit = {}

    private val _art = MutableStateFlow<ImageBitmap?>(null)
    val art: StateFlow<ImageBitmap?> = _art

    fun open(path: String, video: Boolean, autoplay: Boolean) {
        release()
        val mp = MediaPlayer()
        player = mp
        startWhenReady = autoplay
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(if (video) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        mp.setOnPreparedListener {
            if (player !== mp) return@setOnPreparedListener
            _ui.update { it.copy(ready = true, durationMs = mp.duration.toLong().coerceAtLeast(0), videoWidth = mp.videoWidth, videoHeight = mp.videoHeight) }
            if (startWhenReady) play()
            startWhenReady = false
        }
        mp.setOnVideoSizeChangedListener { _, w, h -> if (player === mp) _ui.update { it.copy(videoWidth = w, videoHeight = h) } }
        mp.setOnCompletionListener {
            if (player !== mp) return@setOnCompletionListener
            stopTicker()
            _ui.update { it.copy(playing = false, positionMs = it.durationMs) }
            abandonFocus()
            onEnded()
        }
        mp.setOnErrorListener { _, _, _ ->
            if (player === mp) {
                stopTicker()
                abandonFocus()
                _ui.update { it.copy(ready = false, playing = false, error = "Не удалось воспроизвести файл. Попробуйте открыть его в другом приложении.") }
            }
            true
        }
        surface?.let(mp::setSurface)
        try {
            mp.setDataSource(path)
            mp.prepareAsync()
        } catch (e: Exception) {
            _ui.update { it.copy(error = "Не удалось открыть: ${e.message ?: "ошибка чтения"}") }
        }
        if (!video) meta = scope.launch { readTags(path) }
    }

    /** Теги и обложка трека — в фоне, чтобы звук начинался сразу. */
    private suspend fun readTags(path: String) {
        val (tags, picture) = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(path)
                fun tag(key: Int) = r.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
                val tags = Triple(
                    tag(MediaMetadataRetriever.METADATA_KEY_TITLE),
                    tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                    tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                )
                val picture = r.embeddedPicture?.let { bytes ->
                    // Обложка бывает 3000×3000 — для карточки хватит ~800 пикселей.
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 800) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                }
                tags to picture
            } catch (_: Exception) {
                Triple<String?, String?, String?>(null, null, null) to null
            } finally {
                runCatching { r.release() }
            }
        }
        _ui.update { it.copy(title = tags.first, artist = tags.second, album = tags.third) }
        _art.value = picture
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
        if (!_ui.value.ready) return
        if (!requestFocus()) return
        // Доиграло до конца — сначала.
        if (_ui.value.durationMs > 0 && _ui.value.positionMs >= _ui.value.durationMs - 300) mp.seekTo(0)
        mp.start()
        _ui.update { it.copy(playing = true) }
        startTicker()
    }

    fun pause() {
        val mp = player ?: return
        // До onPrepared запрос позиции сам по себе способен перевести MediaPlayer в состояние ошибки.
        startWhenReady = false
        if (!_ui.value.ready) return
        if (_ui.value.playing) runCatching { mp.pause() }
        stopTicker()
        abandonFocus()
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

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> scope.launch { pause() }
        }
    }

    private fun requestFocus(): Boolean {
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener(focusListener)
            .build()
            .also { focus = it }
        return audio?.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_FAILED
    }

    private fun abandonFocus() {
        focus?.let { audio?.abandonAudioFocusRequest(it) }
    }

    fun release() {
        startWhenReady = false
        _art.value = null
        stopTicker()
        meta?.cancel()
        abandonFocus()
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
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(path)
        r.getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1280, 1280)?.asImageBitmap()
    } catch (_: Exception) {
        null
    } finally {
        runCatching { r.release() }
    }
}
