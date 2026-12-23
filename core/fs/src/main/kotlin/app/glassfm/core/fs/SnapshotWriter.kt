package app.glassfm.core.fs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Для полных снимков, где последний уже содержит все нужные изменения. Запись последовательна.
 * Пока хранилище занято, в памяти остаётся только один ожидающий снимок. Файловые операции
 * с независимыми результатами проходят через OperationQueue.
 */
class SnapshotWriter<T>(
    scope: CoroutineScope,
    onFailure: suspend (Exception) -> Unit,
    write: suspend (T) -> Unit,
) {
    private val pending = Channel<T>(Channel.CONFLATED)

    init {
        scope.launch {
            for (snapshot in pending) {
                try {
                    write(snapshot)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onFailure(e)
                }
            }
        }.invokeOnCompletion { pending.cancel() }
    }

    /** false — владелец уже завершился. Принятый снимок ещё может ожидать записи. */
    fun submit(snapshot: T): Boolean = pending.trySend(snapshot).isSuccess
}
