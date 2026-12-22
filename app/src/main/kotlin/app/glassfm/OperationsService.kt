package app.glassfm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.glassfm.core.fs.OpPhase
import app.glassfm.core.fs.OpSnapshot
import app.glassfm.core.fs.QueueCommand
import app.glassfm.core.fs.foregroundOperation
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.formatEta
import app.glassfm.core.model.formatSpeed
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Служба переднего плана на время операций. Без неё Android замораживает фоновое
 * приложение через несколько секунд — и копирование гигабайта останавливается.
 *
 * Тип: на Android 14+ — specialUse (файловые операции без ограничения по времени: у dataSync
 * с Android 15 лимит 6 часов в сутки, и долгое копирование на сеть оборвалось бы); раньше — dataSync,
 * лимитов там нет. Приложение не в Play — объяснять specialUse при публикации пришлось бы отдельно.
 */
class OperationsService : Service() {
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val graph = (application as GlassFmApp).graph
        val target = intent?.data?.schemeSpecificPart
        when (intent?.action) {
            ACTION_CANCEL -> graph.queue.control(target, QueueCommand.CANCEL)
            ACTION_PAUSE -> graph.queue.control(target, QueueCommand.PAUSE)
            ACTION_RESUME -> graph.queue.control(target, QueueCommand.RESUME)
        }
        ensureChannel(this)
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        val initial = graph.queue.operations.value.mapNotNull { it.snapshot().takeUnless { op -> op.progress.isFinished } }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, build(initial), type)
        if (job == null) {
            @OptIn(FlowPreview::class)
            job = graph.appScope.launch {
                graph.queue.snapshots.sample(700).collect { ops ->
                    val active = ops.filter { !it.progress.isFinished }
                    if (active.isEmpty()) {
                        stop()
                    } else {
                        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, build(active))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun stop() {
        job?.cancel()
        job = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 15+: у dataSync есть лимит времени — по сигналу корректно выходим. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stop()
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    private fun build(active: List<OpSnapshot>): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_glassfm)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        val first = active.foregroundOperation() ?: return b.setContentTitle("Glass FM").setContentText("Операции с файлами").build()
        // Данные входят в идентичность PendingIntent. Старая кнопка не получает новые цели.
        val target = (application as GlassFmApp).graph.queue.commandTarget(active)
        val uri = Uri.fromParts("glassfm", target, null)
        fun command(action: String) = PendingIntent.getService(
            this, 1, Intent(this, OperationsService::class.java).setAction(action).setData(uri), PendingIntent.FLAG_IMMUTABLE,
        )
        val paused = active.all { it.progress.paused }
        val many = active.size > 1
        val toggle = if (paused) {
            if (many) "Продолжить все" else "Продолжить"
        } else {
            if (many) "Пауза для всех" else "Пауза"
        }
        b.addAction(0, toggle, command(if (paused) ACTION_RESUME else ACTION_PAUSE))
            .addAction(0, if (many) "Отменить все" else "Отменить", command(ACTION_CANCEL))
        val p = first.progress
        val title = first.title + if (active.size > 1) " (+${active.size - 1})" else ""
        val text = when (p.phase) {
            OpPhase.QUEUED -> "В очереди"
            OpPhase.PREPARING -> "Подсчёт объектов…"
            OpPhase.WAITING -> "Нужен ваш ответ — откройте Glass FM"
            OpPhase.PAUSED -> "На паузе · ${formatBytes(p.doneBytes)} из ${formatBytes(p.totalBytes)}"
            else -> buildString {
                if (p.totalBytes > 0) append("${formatBytes(p.doneBytes)} из ${formatBytes(p.totalBytes)}") else append("${p.doneItems} из ${p.totalItems}")
                if (p.bytesPerSecond > 0) {
                    append(" · ${formatSpeed(p.bytesPerSecond)}")
                    if (p.totalBytes > 0) append(" · ${formatEta((p.totalBytes - p.doneBytes).coerceAtLeast(0) / p.bytesPerSecond)}")
                }
            }
        }
        val f = p.fraction
        b.setContentTitle(title).setContentText(text)
        if (f == null || p.phase == OpPhase.PREPARING) b.setProgress(0, 0, true) else b.setProgress(1000, (f * 1000).toInt(), false)
        p.current?.let { b.setSubText(it) }
        return b.build()
    }

    companion object {
        private const val CHANNEL = "operations"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_CANCEL = "app.glassfm.CANCEL_ALL"
        private const val ACTION_PAUSE = "app.glassfm.PAUSE_ALL"
        private const val ACTION_RESUME = "app.glassfm.RESUME_ALL"

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, OperationsService::class.java)) }
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Операции с файлами", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Копирование, перемещение, удаление, архивы"
                    setShowBadge(false)
                })
            }
        }
    }
}
