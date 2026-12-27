package app.glassfm.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ImageDescriptionInvariantTest {
    @Test
    fun orientationChangesTheAxesButNotThePixelCount() {
        for (orientation in listOf(-1, 0, 1, 2, 3, 4, 9)) {
            assertEquals("4000 × 3000 (12.0 Мп)", imageDescription(4000, 3000, orientation, Locale.ROOT))
        }
        for (orientation in 5..8) {
            assertEquals("3000 × 4000 (12.0 Мп)", imageDescription(4000, 3000, orientation, Locale.ROOT))
        }
        assertEquals("4000 × 3000 (12,0 Мп)", imageDescription(4000, 3000, 1, Locale.forLanguageTag("ru-RU")))
    }

    @Test
    fun giantOrUnknownDimensionsNeverProduceNegativeMegapixels() {
        assertEquals("100000 × 50000 (5000.0 Мп)", imageDescription(100000, 50000, 1, Locale.ROOT))
        assertTrue('-' !in imageDescription(Int.MAX_VALUE, Int.MAX_VALUE, 8, Locale.ROOT)!!)
        for (invalid in listOf(0, -1, Int.MIN_VALUE)) {
            assertNull(imageDescription(invalid, 100, 1, Locale.ROOT))
            assertNull(imageDescription(100, invalid, 6, Locale.ROOT))
        }
    }
}
