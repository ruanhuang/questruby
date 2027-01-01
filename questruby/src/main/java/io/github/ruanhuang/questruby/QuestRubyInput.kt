package io.github.ruanhuang.questruby

import android.view.KeyEvent

/**
 * Buttons a host app can feed the running game (docs/INPUT-BRIDGE.md).
 * Codes match the compat shim's `Input` constants exactly.
 */
enum class QuestRubyButton(internal val code: Int) {
    DOWN(InputButtons.DOWN),
    LEFT(InputButtons.LEFT),
    RIGHT(InputButtons.RIGHT),
    UP(InputButtons.UP),
    A(InputButtons.A),
    B(InputButtons.B),
    C(InputButtons.C),
    X(InputButtons.X),
    Y(InputButtons.Y),
    Z(InputButtons.Z),
    L(InputButtons.L),
    R(InputButtons.R),
    SHIFT(InputButtons.SHIFT),
    CTRL(InputButtons.CTRL),
    ALT(InputButtons.ALT),
    F5(InputButtons.F5),
    F6(InputButtons.F6),
    F7(InputButtons.F7),
    F8(InputButtons.F8),
    F9(InputButtons.F9),
}

/**
 * Host entry point for touch controls / gamepad / keyboard input.
 * The embedding app reports the full set of currently held buttons
 * whenever it changes (latest wins, no queue); the Ruby thread reads
 * the snapshot once per frame. Safe to call from any thread.
 * [QuestRubyView] already feeds hardware keys through here, so a
 * host only needs this for its own on-screen controls.
 */
object QuestRubyInput {

    /** Replaces the held-button set with [buttons]. */
    fun setButtonsDown(buttons: Set<QuestRubyButton>) {
        publishMask(
            buttons.fold(0) { mask, button ->
                mask or (1 shl button.code)
            }
        )
    }

    /** Releases every button (e.g. when the host UI is hidden). */
    fun clear() = publishMask(0)

    internal fun publishMask(mask: Int) {
        HostBridge.inputHolder.publish(
            InputSnapshot(mask, System.nanoTime())
        )
    }
}

/**
 * Hardware-key mapping used by [QuestRubyView]: d-pad and WASD move,
 * Enter/Space/Z confirm (C), Esc/Back/X cancel (B), Shift/Ctrl/Alt
 * and F5-F9 pass through. Returns the shim button code, or null for
 * keys the game does not consume.
 */
internal fun buttonCodeForKeyCode(keyCode: Int): Int? = when (keyCode) {
    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> InputButtons.DOWN
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> InputButtons.LEFT
    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> InputButtons.RIGHT
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> InputButtons.UP
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
    KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_BUTTON_A,
    -> InputButtons.C
    KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK,
    KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_BUTTON_B,
    -> InputButtons.B
    KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_BUTTON_X -> InputButtons.X
    KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_BUTTON_Y -> InputButtons.Y
    KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT ->
        InputButtons.SHIFT
    KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT ->
        InputButtons.CTRL
    KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT ->
        InputButtons.ALT
    KeyEvent.KEYCODE_F5 -> InputButtons.F5
    KeyEvent.KEYCODE_F6 -> InputButtons.F6
    KeyEvent.KEYCODE_F7 -> InputButtons.F7
    KeyEvent.KEYCODE_F8 -> InputButtons.F8
    KeyEvent.KEYCODE_F9 -> InputButtons.F9
    KeyEvent.KEYCODE_BUTTON_L1 -> InputButtons.L
    KeyEvent.KEYCODE_BUTTON_R1 -> InputButtons.R
    else -> null
}
