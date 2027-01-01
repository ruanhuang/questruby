package io.github.ruanhuang.questruby

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestRubyInputTest {

    @Test
    fun keyMapCoversDirectionsConfirmCancelAndFunctionKeys() {
        assertEquals(
            InputButtons.DOWN,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_DPAD_DOWN),
        )
        assertEquals(
            InputButtons.LEFT,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_A),
        )
        assertEquals(
            InputButtons.RIGHT,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_DPAD_RIGHT),
        )
        assertEquals(
            InputButtons.UP,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_W),
        )
        assertEquals(
            InputButtons.C,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_ENTER),
        )
        assertEquals(
            InputButtons.C,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_BUTTON_A),
        )
        assertEquals(
            InputButtons.B,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_ESCAPE),
        )
        assertEquals(
            InputButtons.SHIFT,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_SHIFT_LEFT),
        )
        assertEquals(
            InputButtons.F9,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_F9),
        )
        assertEquals(
            InputButtons.L,
            buttonCodeForKeyCode(KeyEvent.KEYCODE_BUTTON_L1),
        )
        assertNull(buttonCodeForKeyCode(KeyEvent.KEYCODE_Q))
        assertNull(buttonCodeForKeyCode(KeyEvent.KEYCODE_VOLUME_UP))
    }

    @Test
    fun setButtonsDownPublishesMaskAndClearReleases() {
        QuestRubyInput.setButtonsDown(
            setOf(QuestRubyButton.C, QuestRubyButton.LEFT)
        )
        val mask = HostBridge.latestInputMask()
        assertTrue(InputButtons.isDown(mask, InputButtons.C))
        assertTrue(InputButtons.isDown(mask, InputButtons.LEFT))
        QuestRubyInput.clear()
        assertEquals(0, HostBridge.latestInputMask())
    }
}
