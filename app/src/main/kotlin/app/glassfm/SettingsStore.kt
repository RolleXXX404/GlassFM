package app.glassfm

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.Bookmark
import app.glassfm.core.model.SavedTabs
import app.glassfm.core.model.SortKey
import app.glassfm.core.model.SortSpec
import app.glassfm.core.model.ThemeMode
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.ViewPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Настройки, избранное и открытые вкладки — в DataStore. Первый снимок читается сразу
 * (файл крошечный): рабочей области он нужен уже при создании, чтобы открыть прошлые вкладки.
 */
class SettingsStore(context: Context, private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create(scope = scope) { context.preferencesDataStoreFile("settings") }
    private val _settings: MutableStateFlow<AppSettings>
    val settings: StateFlow<AppSettings>
    @Volatile private var tabs: SavedTabs?
    @Volatile var askedNotifications: Boolean
        private set
    @Volatile var limitedTv: Boolean
        private set

    init {
        // debugcli:allow CODE-006 — первое чтение синхронно: окно сразу открывается с сохранёнными
        // вкладками и видом, без мелькания настроек по умолчанию (один маленький файл).
        val first = runBlocking { store.data.first() }
        _settings = MutableStateFlow(read(first))
        settings = _settings.asStateFlow()
        tabs = readTabs(first)
        askedNotifications = first[ASKED_NOTIFICATIONS] ?: false
        limitedTv = first[LIMITED_TV] ?: false
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        if (next == _settings.value) return
        _settings.value = next
        // Быстрые переключения могут поставить несколько записей в очередь. Берём актуальный снимок.
        scope.launch { store.edit { write(it, _settings.value) } }
    }

    fun savedTabs(): SavedTabs? = tabs

    fun saveTabs(value: SavedTabs) {
        if (value == tabs) return
        tabs = value
        scope.launch {
            store.edit {
                it[TABS] = value.paths.joinToString("\n")
                it[ACTIVE_TAB] = value.active
            }
        }
    }

    fun markNotificationsAsked() {
        askedNotifications = true
        scope.launch { store.edit { it[ASKED_NOTIFICATIONS] = true } }
    }

    /** Запоминаем выбор режима. Сами системные разрешения всегда читаются у Android. */
    fun rememberLimitedTv(enabled: Boolean) {
        if (limitedTv == enabled) return
        limitedTv = enabled
        scope.launch { store.edit { it[LIMITED_TV] = limitedTv } }
    }

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            view = ViewPrefs(
                mode = p[VIEW_MODE]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() } ?: d.view.mode,
                sort = SortSpec(
                    key = p[SORT_KEY]?.let { runCatching { SortKey.valueOf(it) }.getOrNull() } ?: d.view.sort.key,
                    descending = p[SORT_DESC] ?: d.view.sort.descending,
                    foldersFirst = p[FOLDERS_FIRST] ?: d.view.sort.foldersFirst,
                ),
                showHidden = p[SHOW_HIDDEN] ?: d.view.showHidden,
                thumbnails = p[THUMBNAILS] ?: d.view.thumbnails,
            ),
            theme = p[THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: d.theme,
            liveBackground = p[LIVE_BACKGROUND] ?: d.liveBackground,
            gyroHighlights = p[GYRO_HIGHLIGHTS] ?: d.gyroHighlights,
            singleTapOpen = p[SINGLE_TAP] ?: d.singleTapOpen,
            useTrash = p[USE_TRASH] ?: d.useTrash,
            confirmPermanentDelete = p[CONFIRM_DELETE] ?: d.confirmPermanentDelete,
            trashRetentionDays = p[TRASH_DAYS] ?: d.trashRetentionDays,
            restoreTabs = p[RESTORE_TABS] ?: d.restoreTabs,
            builtInEditor = p[BUILTIN_EDITOR] ?: d.builtInEditor,
            builtInViewer = p[BUILTIN_VIEWER] ?: d.builtInViewer,
            folderCounts = p[FOLDER_COUNTS] ?: d.folderCounts,
            verifyCopies = p[VERIFY_COPIES] ?: d.verifyCopies,
            sequentialOps = p[SEQUENTIAL_OPS] ?: d.sequentialOps,
            bookmarks = p[BOOKMARKS]?.lineSequence()?.filter { '\t' in it }?.map { line ->
                val (path, label) = line.split('\t', limit = 2)
                Bookmark(path, label)
            }?.toList() ?: emptyList(),
        )
    }

    private fun write(p: androidx.datastore.preferences.core.MutablePreferences, s: AppSettings) {
        p[VIEW_MODE] = s.view.mode.name
        p[SORT_KEY] = s.view.sort.key.name
        p[SORT_DESC] = s.view.sort.descending
        p[FOLDERS_FIRST] = s.view.sort.foldersFirst
        p[SHOW_HIDDEN] = s.view.showHidden
        p[THUMBNAILS] = s.view.thumbnails
        p[THEME] = s.theme.name
        p[LIVE_BACKGROUND] = s.liveBackground
        p[GYRO_HIGHLIGHTS] = s.gyroHighlights
        p[SINGLE_TAP] = s.singleTapOpen
        p[USE_TRASH] = s.useTrash
        p[CONFIRM_DELETE] = s.confirmPermanentDelete
        p[TRASH_DAYS] = s.trashRetentionDays
        p[RESTORE_TABS] = s.restoreTabs
        p[BUILTIN_EDITOR] = s.builtInEditor
        p[BUILTIN_VIEWER] = s.builtInViewer
        p[FOLDER_COUNTS] = s.folderCounts
        p[VERIFY_COPIES] = s.verifyCopies
        p[SEQUENTIAL_OPS] = s.sequentialOps
        p[BOOKMARKS] = s.bookmarks.joinToString("\n") { "${it.path}\t${it.label}" }
    }

    private fun readTabs(p: Preferences): SavedTabs? {
        val paths = p[TABS]?.lines()?.filter { it.isNotBlank() }.orEmpty()
        return if (paths.isEmpty()) null else SavedTabs(paths, p[ACTIVE_TAB] ?: 0)
    }

    private companion object {
        val VIEW_MODE = stringPreferencesKey("view_mode")
        val SORT_KEY = stringPreferencesKey("sort_key")
        val SORT_DESC = booleanPreferencesKey("sort_desc")
        val FOLDERS_FIRST = booleanPreferencesKey("folders_first")
        val SHOW_HIDDEN = booleanPreferencesKey("show_hidden")
        val THUMBNAILS = booleanPreferencesKey("thumbnails")
        val SINGLE_TAP = booleanPreferencesKey("single_tap")
        val THEME = stringPreferencesKey("theme")
        val LIVE_BACKGROUND = booleanPreferencesKey("live_background")
        val GYRO_HIGHLIGHTS = booleanPreferencesKey("gyro_highlights")
        val USE_TRASH = booleanPreferencesKey("use_trash")
        val CONFIRM_DELETE = booleanPreferencesKey("confirm_delete")
        val TRASH_DAYS = intPreferencesKey("trash_days")
        val RESTORE_TABS = booleanPreferencesKey("restore_tabs")
        val BUILTIN_EDITOR = booleanPreferencesKey("builtin_editor")
        val BUILTIN_VIEWER = booleanPreferencesKey("builtin_viewer")
        val FOLDER_COUNTS = booleanPreferencesKey("folder_counts")
        val VERIFY_COPIES = booleanPreferencesKey("verify_copies")
        val SEQUENTIAL_OPS = booleanPreferencesKey("sequential_ops")
        val BOOKMARKS = stringPreferencesKey("bookmarks")
        val TABS = stringPreferencesKey("tabs")
        val ACTIVE_TAB = intPreferencesKey("active_tab")
        val ASKED_NOTIFICATIONS = booleanPreferencesKey("asked_notifications")
        val LIMITED_TV = booleanPreferencesKey("limited_tv")
    }
}
