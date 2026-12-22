package app.glassfm.core.model

/** Системные страницы в порядке от точного разрешения до общих настроек. */
enum class StoragePage { APP_FILES, ALL_FILES, APP_DETAILS, APPLICATIONS, SETTINGS }

/**
 * Разрешение «Файлы и медиа» на Android TV 11–12 может дать только чтение медиатеки.
 * Полный доступ подтверждает только системная проверка менеджера файлов.
 */
data class StorageAccess(
    val television: Boolean,
    val sdk: Int,
    val allFiles: Boolean,
    val media: Boolean,
) {
    val legacyTv: Boolean get() = television && sdk in 30..32
    val canReadMedia: Boolean get() = allFiles || (legacyTv && media)
    val requestMedia: Boolean get() = legacyTv && !canReadMedia

    // На Android TV 11 штатный путь к полному доступу проходит через карточку приложения.
    val preferred: StoragePage get() = if (legacyTv) StoragePage.APP_DETAILS else StoragePage.APP_FILES

    /** Прямой запуск важнее resolveActivity: видимость пакета и возможность открыть окно различаются. */
    fun open(first: StoragePage, launch: (StoragePage) -> Boolean): StoragePage? {
        if (allFiles) return null
        val order = when (first) {
            StoragePage.APP_DETAILS -> listOf(
                StoragePage.APP_DETAILS, StoragePage.APP_FILES, StoragePage.ALL_FILES,
                StoragePage.APPLICATIONS, StoragePage.SETTINGS,
            )
            else -> StoragePage.entries.drop(first.ordinal)
        }
        return order.firstOrNull(launch)
    }
}
