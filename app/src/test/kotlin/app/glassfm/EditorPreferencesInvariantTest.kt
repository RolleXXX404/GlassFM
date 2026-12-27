package app.glassfm

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.glassfm.core.model.EditorPrefs
import app.glassfm.core.model.IndentMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorPreferencesInvariantTest {
    @Test
    fun firstUseAndUnknownValuesHaveSafeDefaults() {
        val storage = mutablePreferencesOf()
        val defaults = EditorPreferences.read(storage)
        assertEquals(EditorPrefs(), defaults)
        assertTrue(defaults.wrap && !defaults.wrapReadOnly && defaults.codeBar && defaults.syntax && defaults.showNumbers)
        assertEquals(15, defaults.textSize)
        assertEquals("  ", defaults.indent.text)
        storage[intPreferencesKey("editor_text_size")] = Int.MIN_VALUE
        storage[stringPreferencesKey("editor_indent")] = "unknown"
        assertEquals(EditorPrefs.MIN_SIZE, EditorPreferences.read(storage).textSize)
        assertEquals(defaults.indent, EditorPreferences.read(storage).indent)
        storage[intPreferencesKey("editor_text_size")] = Int.MAX_VALUE
        assertEquals(EditorPrefs.MAX_SIZE, EditorPreferences.read(storage).textSize)
    }

    @Test
    fun everyCombinationRoundTripsWithoutTouchingOtherPreferences() {
        val other = stringPreferencesKey("theme")
        val storage = mutablePreferencesOf(other to "DARK")
        for (size in EditorPrefs.MIN_SIZE..EditorPrefs.MAX_SIZE) {
            for (mode in IndentMode.entries) {
                for (bits in 0..31) {
                    val prefs = EditorPrefs(
                        textSize = size, indent = mode,
                        wrap = bits and 1 != 0, wrapReadOnly = bits and 2 != 0,
                        showNumbers = bits and 4 != 0, syntax = bits and 8 != 0, codeBar = bits and 16 != 0,
                    )
                    EditorPreferences.write(storage, prefs)
                    assertEquals(prefs, EditorPreferences.read(storage.toPreferences()))
                    assertEquals("DARK", storage[other])
                }
            }
        }
        assertEquals(8, storage.asMap().size)
        assertEquals(setOf("  ", "    ", "\t"), IndentMode.entries.map { it.text }.toSet())
    }
}
