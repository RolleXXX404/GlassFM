package app.glassfm.core.nativebridge

/**
 * JNI-мост к libfmnative.so (Rust). Имена функций связаны с именем пакета/класса в lib.rs!
 * Ответы — строки: записи через NUL, поля через '/', последнее поле — имя или путь;
 * ошибка — строка с '!' в начале. Разбирает их [NativePayload].
 */
object NativeBridge {
    val isLoaded: Boolean = try {
        System.loadLibrary("fmnative")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    const val FLAG_CONTENTS = 1
    const val FLAG_HIDDEN = 2

    @JvmStatic external fun nativeList(path: String, countChildren: Boolean, token: Long): String?

    @JvmStatic external fun nativeSearch(
        root: String,
        text: String,
        flags: Int,
        category: Int,
        minSize: Long,
        maxSize: Long,
        modifiedAfterMs: Long,
        limit: Int,
        token: Long,
    ): String?

    @JvmStatic external fun nativeScan(root: String, topN: Int, token: Long): String?

    /** Остановить обход с этим токеном (листинг, поиск или анализ). */
    @JvmStatic external fun nativeCancel(token: Long)

    /** Забыть отмену, если корутина не успела войти в JNI или уже вышла из него. */
    @JvmStatic external fun nativeForget(token: Long)

    // RarSession открывает, читает и закрывает архив в одном потоке. Дескриптор — номер в таблице Rust.

    /** 0 — ошибка, её код — [nativeRarLastError]. */
    @JvmStatic external fun nativeRarOpen(path: String, password: String?): Long

    /** PASSWORD_MISSING, PASSWORD_WRONG, VOLUME, DICT, ABORTED или ERROR:<текст>. */
    @JvmStatic external fun nativeRarLastError(): String

    /** "флаги/размер/время/имя"; null — конец; "!КОД" — ошибка. */
    @JvmStatic external fun nativeRarNext(handle: Long): String?

    /** null — успех, "!КОД" — ошибка. */
    @JvmStatic external fun nativeRarSkip(handle: Long): String?

    /** Данные текущей записи — в [sink]; null — успех, "!КОД" — ошибка. */
    @JvmStatic external fun nativeRarStream(handle: Long, sink: RarSink): String?

    @JvmStatic external fun nativeRarClose(handle: Long)
}

/**
 * Приёмник данных RAR: ядро зовёт [write] из callback UnRAR. Исключения наружу не выпускать —
 * вернуть false (распаковка прервётся), а исключение сохранить и бросить после.
 */
interface RarSink {
    fun write(buffer: ByteArray, length: Int): Boolean
}
