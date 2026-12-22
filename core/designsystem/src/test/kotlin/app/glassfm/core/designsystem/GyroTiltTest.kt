package app.glassfm.core.designsystem

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroTiltTest {
    private fun turn(rotation: Int, frameMs: Int = 32): Offset {
        val filter = GyroTilt()
        var result = Offset.Zero
        for (time in 0..320 step frameMs) {
            result = filter.update(time * 1_000_000L, rateX = 0f, rateY = -1.1f, rotation = rotation)
        }
        return result
    }

    @Test fun rotationUsesScreenCoordinatesInEveryOrientation() {
        val x = turn(0).x
        assertTrue(x in 0.4f..0.8f)
        assertEquals(x, turn(1).y, 0.0001f)
        assertEquals(-x, turn(2).x, 0.0001f)
        assertEquals(-x, turn(3).y, 0.0001f)
        assertEquals(0f, turn(0).y, 0.0001f)
        assertEquals(0f, turn(1).x, 0.0001f)
    }

    @Test fun timeBasedMotionHasSimilarAmplitudeAtDifferentSampleRates() {
        assertEquals(turn(0, 10).x, turn(0, 40).x, 0.045f)
    }

    @Test fun jitterDoesNotAnimateAnIdlePhone() {
        val filter = GyroTilt()
        repeat(500) { sample ->
            assertEquals(Offset.Zero, filter.update(sample * 30_000_000L, 0.01f, -0.005f, 0))
        }
    }

    @Test fun strongRotationIsBoundedAndDriftSettlesToZero() {
        val filter = GyroTilt()
        var offset = Offset.Zero
        repeat(50) {
            offset = filter.update(it * 32_000_000L, -60f, 60f, 0)
            assertTrue(offset.x in -1f..0f && offset.y in 0f..1f)
        }
        assertTrue(offset.x < -0.9f && offset.y > 0.9f)
        for (i in 50..400) offset = filter.update(i * 32_000_000L, 0f, 0f, 0)
        assertEquals(Offset.Zero, offset)
    }

    @Test fun rotationChangeGapAndInvalidSamplesDoNotCauseAJolt() {
        val filter = GyroTilt()
        assertEquals(Offset.Zero, filter.update(1L, 1f, 1f, 0))
        assertTrue(filter.update(30_000_001L, 2f, 1f, 0).x < 0f)
        assertEquals(Offset.Zero, filter.update(60_000_001L, 2f, 1f, 1))
        assertEquals(Offset.Zero, filter.update(970_000_000L, 50f, 40f, 1))
        assertEquals(Offset.Zero, filter.update(990_000_000L, Float.NaN, 1f, 1))
        assertEquals(Offset.Zero, filter.update(980_000_000L, 10f, 10f, 1))
    }
}
