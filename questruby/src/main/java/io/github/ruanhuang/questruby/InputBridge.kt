package io.github.ruanhuang.questruby

import java.util.concurrent.atomic.AtomicReference

/**
 * Host-side input snapshot holder (docs/INPUT-BRIDGE.md).
 *
 * The embedding app owns Android input events on its UI thread; the
 * Ruby thread must never be called from there. Instead the host
 * publishes an immutable [InputSnapshot] here and the Ruby side reads
 * the latest mask once per frame through the `QuestRuby.input_source`
 * hook. Latest wins: there is no queue, and a snapshot older than the
 * current one is rejected so out-of-order delivery cannot resurrect
 * released buttons.
 *
 * Button codes match the compat shim's `Input` constants exactly, so
 * bit `1 shl code` in the mask is what the shim tests.
 */
internal object InputButtons {
    const val DOWN = 2
    const val LEFT = 4
    const val RIGHT = 6
    const val UP = 8
    const val A = 11
    const val B = 12
    const val C = 13
    const val X = 14
    const val Y = 15
    const val Z = 16
    const val L = 17
    const val R = 18
    const val SHIFT = 21
    const val CTRL = 22
    const val ALT = 23
    const val F5 = 25
    const val F6 = 26
    const val F7 = 27
    const val F8 = 28
    const val F9 = 29

    /** Bitmask with one bit per held button code. */
    fun maskOf(vararg buttons: Int): Int =
        buttons.fold(0) { mask, button -> mask or (1 shl button) }

    fun isDown(mask: Int, button: Int): Boolean =
        (mask ushr button) and 1 == 1
}

/** Immutable held-button state at a monotonic timestamp. */
internal data class InputSnapshot(
    val mask: Int,
    val timestampNanos: Long,
)

/** Thread-safe latest-wins holder for [InputSnapshot]. */
internal class InputSnapshotHolder {
    private val current = AtomicReference<InputSnapshot?>(null)

    /**
     * Publishes [snapshot] unless a newer one is already held.
     * Returns true when the snapshot became current.
     */
    fun publish(snapshot: InputSnapshot): Boolean {
        while (true) {
            val held = current.get()
            if (held != null && snapshot.timestampNanos < held.timestampNanos) {
                return false
            }
            if (current.compareAndSet(held, snapshot)) return true
        }
    }

    fun latest(): InputSnapshot? = current.get()

    /** Mask for the shim hook; 0 (all idle) before any publish. */
    fun latestMask(): Int = current.get()?.mask ?: 0

    fun clear() {
        current.set(null)
    }
}
