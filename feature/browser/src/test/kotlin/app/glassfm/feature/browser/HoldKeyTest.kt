package app.glassfm.feature.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldKeyTest {
    @Test
    fun `quick press is a short press`() {
        val ok = HoldKey()
        assertFalse(ok.down())
        assertTrue(ok.up())
    }

    @Test
    fun `first repeat means hold and fires once`() {
        val ok = HoldKey()
        assertFalse(ok.down())
        assertTrue(ok.down())
        assertFalse(ok.down())
        assertFalse(ok.down())
    }

    @Test
    fun `release after hold is swallowed`() {
        val ok = HoldKey()
        ok.down()
        ok.down()
        assertFalse(ok.up())
    }

    @Test
    fun `release without press does nothing`() {
        assertFalse(HoldKey().up())
    }

    @Test
    fun `focus loss forgets the pressed key`() {
        val ok = HoldKey()
        ok.down()
        ok.reset()
        assertFalse(ok.up())
        // Следующее нажатие — уже новое, а не продолжение старого удержания.
        assertFalse(ok.down())
        assertTrue(ok.up())
    }

    @Test
    fun `system repeat count marks the hold`() {
        val ok = HoldKey()
        assertFalse(ok.down(0))
        assertTrue(ok.down(1))
        assertFalse(ok.down(2))
        assertFalse(ok.up())
    }

    @Test
    fun `repeats of a press started elsewhere are ignored`() {
        // Фокус пришёл на элемент, пока «OK» ещё зажата после действия на другом элементе.
        val ok = HoldKey()
        assertFalse(ok.down(3))
        assertFalse(ok.down(4))
        assertFalse(ok.up())
        // Следующее настоящее нажатие работает как обычно.
        assertFalse(ok.down(0))
        assertTrue(ok.up())
    }
}
