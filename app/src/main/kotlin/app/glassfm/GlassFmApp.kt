package app.glassfm

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import app.glassfm.core.fs.CacheJanitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class GlassFmApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && ::graph.isInitialized) {
            graph.thumbnails.trimMemory(background = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        }
    }

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        graph.shizuku.start()
        // Временные копии (открытое из сети и архивов) — не копить между запусками.
        graph.appScope.launch(Dispatchers.IO) {
            CacheJanitor.sweep(listOf(File(cacheDir, "open"), File(cacheDir, "archives")))
        }
        // Флешка или SD-карта подключена/извлечена — «Места» обновляются сами.
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                intent.data?.path?.let { graph.thumbnails.onChange(it, null) }
                graph.places.refresh()
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}
