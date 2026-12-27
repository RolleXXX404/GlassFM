package app.glassfm.feature.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFocusInvariantTest {
    @Test
    fun onlyTheCurrentRequestCanPauseAndReleaseOnce() {
        val listeners = mutableListOf<() -> Unit>()
        val released = mutableListOf<Int>()
        val focus = PlaybackFocus<Int>({ listener -> listeners.add(listener); listeners.size }, { released += it })
        var pauses = 0
        assertTrue(focus.request { pauses++ })
        assertTrue(focus.request { error("Запрос повторился") })
        assertEquals(1, listeners.size)
        focus.abandon()
        assertTrue(focus.request { pauses++ })
        listeners.first()()
        assertEquals(listOf(1), released)
        assertEquals(0, pauses)
        listeners.last()()
        listeners.last()()
        focus.abandon()
        assertEquals(listOf(1, 2), released)
        assertEquals(1, pauses)
    }

    @Test
    fun aRefusedRequestDoesNotBlockALaterTrackOrKeepAnActiveListener() {
        val callbacks = mutableListOf<() -> Unit>()
        val focus = PlaybackFocus<Int>(
            acquire = { lost ->
                callbacks.add(lost)
                when (callbacks.size) {
                    1 -> throw SecurityException()
                    2 -> null
                    else -> 3
                }
            },
            release = { throw IllegalStateException() },
        )
        var paused = false
        assertFalse(focus.request { error("Отказ") })
        assertFalse(focus.request { error("Отказ") })
        assertTrue(focus.request { paused = true })
        callbacks[0]()
        callbacks[1]()
        assertFalse(paused)
        callbacks.last()()
        assertTrue(paused)
        assertTrue(focus.request {})
        focus.abandon()
    }

    @Test
    fun lossDuringAcquisitionCancelsPlaybackAndReleasesTheNewHandle() {
        var releases = 0
        var paused = false
        val focus = PlaybackFocus<Unit>({ lost -> lost() }, { releases++ })
        assertFalse(focus.request { paused = true })
        assertTrue(paused)
        focus.abandon()
        assertEquals(1, releases)
    }
}
