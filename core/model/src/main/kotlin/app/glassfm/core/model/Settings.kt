package app.glassfm.core.model

data class Bookmark(val path: String, val label: String)

/** Тема оформления. */
enum class ThemeMode(val label: String) {
    SYSTEM("Как в системе"),
    DARK("Тёмная"),
    LIGHT("Светлая"),
}

data class AppSettings(
    val view: ViewPrefs = ViewPrefs(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Открывать одним нажатием (как в Dolphin), выделять — долгим. Иначе: 1 тап — выделить, 2 — открыть. */
    val singleTapOpen: Boolean = false,
    /** Удалять в корзину; безвозвратно — только по явной команде. */
    val useTrash: Boolean = true,
    /** Спрашивать перед безвозвратным удалением. */
    val confirmPermanentDelete: Boolean = true,
    /** Через сколько дней корзина забывает объекты; 0 — никогда. */
    val trashRetentionDays: Int = 30,
    /** Открывать вкладки, с которыми закрыли приложение. */
    val restoreTabs: Boolean = true,
    /** Текстовые файлы — во встроенном редакторе. */
    val builtInEditor: Boolean = true,
    /** Фото, видео, музыка и PDF — во встроенном просмотре. */
    val builtInViewer: Boolean = true,
    /** Показывать число объектов у папок (лишнее чтение каждой папки). */
    val folderCounts: Boolean = true,
    /** Перечитывать каждую копию и сверять с оригиналом (CRC32C) — надёжнее, но дольше. */
    val verifyCopies: Boolean = false,
    /** Копирование, перенос, архивы — друг за другом, а не одновременно (диску не приходится разрываться). */
    val sequentialOps: Boolean = false,
    val bookmarks: List<Bookmark> = emptyList(),
    /** Медленное движение света за стеклом. */
    val liveBackground: Boolean = true,
    /** Блики на поверхности стекла следуют за движением устройства. */
    val gyroHighlights: Boolean = true,
    /** Локальные файлы по полному пути. Закладки папок хранятся отдельно. */
    val favoriteFiles: Set<String> = emptySet(),
    val editor: EditorPrefs = EditorPrefs(),
)

/** Состояние вкладок между запусками: только папки, без поиска и подборок. */
data class SavedTabs(val paths: List<String>, val active: Int)
