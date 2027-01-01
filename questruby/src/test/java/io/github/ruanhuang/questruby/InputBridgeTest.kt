package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputBridgeTest {

    @Test
    fun buttonCodesMatchShimConstants() {
        assertEquals(2, InputButtons.DOWN)
        assertEquals(4, InputButtons.LEFT)
        assertEquals(6, InputButtons.RIGHT)
        assertEquals(8, InputButtons.UP)
        assertEquals(13, InputButtons.C)
        assertEquals(29, InputButtons.F9)
    }

    @Test
    fun maskRoundTrips() {
        val mask = InputButtons.maskOf(InputButtons.LEFT, InputButtons.C)
        assertTrue(InputButtons.isDown(mask, InputButtons.LEFT))
        assertTrue(InputButtons.isDown(mask, InputButtons.C))
        assertFalse(InputButtons.isDown(mask, InputButtons.DOWN))
        assertEquals(0, InputButtons.maskOf())
    }

    @Test
    fun holderLatestWinsAndRejectsStale() {
        val holder = InputSnapshotHolder()
        assertNull(holder.latest())
        assertEquals(0, holder.latestMask())
        assertTrue(holder.publish(InputSnapshot(mask = 8, timestampNanos = 100L)))
        assertEquals(8, holder.latestMask())
        // Older snapshot must not resurrect released buttons.
        assertFalse(holder.publish(InputSnapshot(mask = 0, timestampNanos = 99L)))
        assertEquals(8, holder.latestMask())
        assertTrue(holder.publish(InputSnapshot(mask = 0, timestampNanos = 100L)))
        assertEquals(0, holder.latestMask())
        holder.clear()
        assertNull(holder.latest())
    }
}
