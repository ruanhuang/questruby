package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Test

class FramePacingTest {

    @Test
    fun frameRateClampedToShimRange() {
        assertEquals(10, FramePacing.clampFrameRate(1))
        assertEquals(40, FramePacing.clampFrameRate(40))
        assertEquals(60, FramePacing.clampFrameRate(60))
        assertEquals(120, FramePacing.clampFrameRate(1000))
    }

    @Test
    fun intervalFromFrameRate() {
        assertEquals(25_000_000L, FramePacing.frameIntervalNanos(40))
        assertEquals(16_666_666L, FramePacing.frameIntervalNanos(60))
    }

    @Test
    fun onTimeDeadlineDoesNotDrift() {
        val interval = FramePacing.frameIntervalNanos(40)
        // Frame presented exactly at its deadline.
        assertEquals(
            2 * interval,
            FramePacing.nextDeadlineNanos(interval, interval, 40),
        )
        // Slightly late (< one interval): schedule kept, wait shrinks.
        assertEquals(
            2 * interval,
            FramePacing.nextDeadlineNanos(interval, interval + 1_000_000L, 40),
        )
    }

    @Test
    fun longStallRebasesInsteadOfBursting() {
        val interval = FramePacing.frameIntervalNanos(40)
        val now = 100 * interval
        assertEquals(
            now + interval,
            FramePacing.nextDeadlineNanos(interval, now, 40),
        )
    }

    @Test
    fun waitNeverNegative() {
        assertEquals(5L, FramePacing.waitNanos(10L, 5L))
        assertEquals(0L, FramePacing.waitNanos(5L, 10L))
    }
}
