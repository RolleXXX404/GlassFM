package app.glassfm

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.glassfm.core.model.EditorPrefs
import app.glassfm.core.model.IndentMode

/** Параметры редактора входят в тот же снимок DataStore, что и остальные настройки. */
internal object EditorPreferences {
    private val size = intPreferencesKey("editor_text_size")
    private val indent = stringPreferencesKey("editor_indent")
    private val wrap = booleanPreferencesKey("editor_wrap")
    private val wrapReadOnly = booleanPreferencesKey("editor_read_wrap")
    private val numbers = booleanPreferencesKey("editor_numbers")
    private val syntax = booleanPreferencesKey("editor_syntax")
    private val bar = booleanPreferencesKey("editor_bar")

    fun read(p: Preferences): EditorPrefs {
        val defaults = EditorPrefs()
        val mode = p[indent]
        return EditorPrefs(
            textSize = p[size] ?: defaults.textSize,
            indent = IndentMode.entries.firstOrNull { it.name == mode } ?: defaults.indent,
            wrap = p[wrap] ?: defaults.wrap,
            wrapReadOnly = p[wrapReadOnly] ?: defaults.wrapReadOnly,
            showNumbers = p[numbers] ?: defaults.showNumbers,
            syntax = p[syntax] ?: defaults.syntax,
            codeBar = p[bar] ?: defaults.codeBar,
        ).checked()
    }

    fun write(p: MutablePreferences, prefs: EditorPrefs) {
        p[size] = prefs.checked().textSize
        p[indent] = prefs.indent.name
        p[wrap] = prefs.wrap
        p[wrapReadOnly] = prefs.wrapReadOnly
        p[numbers] = prefs.showNumbers
        p[syntax] = prefs.syntax
        p[bar] = prefs.codeBar
    }
}
