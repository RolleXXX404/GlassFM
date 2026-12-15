package app.glassfm.core.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.IOException

class ShizukuInteractor(private val context: Context) {

    enum class Status { Unavailable, PermissionRequired, Ready }

    private val _status = MutableStateFlow(Status.Unavailable)
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile private var service: IFileService? = null
    @Volatile private var pending: CompletableDeferred<IFileService>? = null
    private val mutex = Mutex()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = IFileService.Stub.asInterface(binder)
            service = s
            pending?.complete(s)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    private val onBinderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val onBinderDead = Shizuku.OnBinderDeadListener { service = null; refresh() }
    private val onPermissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ShizukuFileService::class.java.name)
    ).processNameSuffix("fs").version(2).daemon(false)

    fun start() {
        Shizuku.addBinderReceivedListenerSticky(onBinderReceived)
        Shizuku.addBinderDeadListener(onBinderDead)
        Shizuku.addRequestPermissionResultListener(onPermissionResult)
        refresh()
    }

    fun stop() {
        Shizuku.removeBinderReceivedListener(onBinderReceived)
        Shizuku.removeBinderDeadListener(onBinderDead)
        Shizuku.removeRequestPermissionResultListener(onPermissionResult)
    }

    fun refresh() {
        _status.value = try {
            when {
                !Shizuku.pingBinder() -> Status.Unavailable
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> Status.Ready
                else -> Status.PermissionRequired
            }
        } catch (_: Throwable) {
            Status.Unavailable
        }
    }

    fun requestPermission() {
        if (_status.value == Status.PermissionRequired) Shizuku.requestPermission(REQUEST_CODE)
    }

    /**
     * Подключает (или переиспользует) UserService в процессе shell.
     * Если Shizuku не ответил за [BIND_TIMEOUT_MS] (остановлен, отозвано разрешение), бросает
     * [IOException] — иначе операция и все следующие за ней (они ждут [mutex]) зависли бы навсегда.
     */
    suspend fun requireService(): IFileService = mutex.withLock {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return@withLock it }
        if (_status.value != Status.Ready) throw IOException("Shizuku не запущен или не разрешён")
        val waiter = CompletableDeferred<IFileService>()
        pending = waiter
        try {
            // Одно подключение на всё время жизни: новый ServiceConnection на каждую попытку
            // оставался бы зарегистрированным в Shizuku и копился.
            Shizuku.bindUserService(userServiceArgs, connection)
            withTimeoutOrNull(BIND_TIMEOUT_MS) { waiter.await() } ?: throw IOException("Shizuku не ответил")
        } finally {
            pending = null
        }
    }

    val isReady: Boolean get() = _status.value == Status.Ready

    /**
     * Для блокирующих файловых вызовов из потоков ввода-вывода. Подключение приходит в главный
     * поток, поэтому ждать его в главном потоке — значит повесить приложение до таймаута (ANR):
     * там, если сервис ещё не подключён, — сразу ошибка.
     */
    fun serviceBlocking(): IFileService {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        if (Looper.myLooper() == Looper.getMainLooper()) throw IOException("Shizuku ещё подключается — повторите через секунду")
        return runBlocking { requireService() }
    }

    companion object {
        private const val REQUEST_CODE = 4242
        private const val BIND_TIMEOUT_MS = 10_000L
    }
}
