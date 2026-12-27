package app.glassfm.core.media

import android.os.FileObserver
import app.glassfm.core.fs.DirectoryWatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import java.io.File

/** Изменения в папке через inotify: панель обновляется сама, как в Dolphin. */
class FileObserverWatcher(private val onChange: (String, String?) -> Unit = { _, _ -> }) : DirectoryWatcher {
    override fun changes(path: String): Flow<Unit> = callbackFlow {
        val mask = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.MOVED_TO or
            FileObserver.CLOSE_WRITE or FileObserver.DELETE_SELF or FileObserver.MOVE_SELF or FileObserver.ATTRIB
        val observer = object : FileObserver(File(path), mask) {
            override fun onEvent(event: Int, name: String?) {
                onChange(path, name)
                trySend(Unit)
            }
        }
        observer.startWatching()
        awaitClose { observer.stopWatching() }
    }.conflate()
}
