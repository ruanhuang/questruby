package io.github.ruanhuang.questruby

/**
 * Pure pacing math for the Graphics frame pump
 * (docs/GRAPHICS-FRAME-PUMP.md), host-testable without a surface.
 * The pump itself (Choreographer/vsync hand-off) is a later slice;
 * these functions decide how long the Ruby thread should wait and
 * how late frames catch up.
 */
internal object FramePacing {

    /** RGSS frame_rate clamp, matching the compat shim (10..120). */
    fun clampFrameRate(frameRate: Int): Int = frameRate.coerceIn(10, 120)

    /** Nanoseconds per frame at [frameRate] (clamped). */
    fun frameIntervalNanos(frameRate: Int): Long =
        1_000_000_000L / clampFrameRate(frameRate)

    /**
     * Deadline for the next frame given the [previousDeadlineNanos]
     * and the current monotonic time [nowNanos]. On time or early:
     * previous + interval, so pacing does not drift. Late by less
     * than one interval: still previous + interval (the wait is
     * simply shorter). Late by one interval or more: catch-up is
     * capped by rebasing to now + interval, so a long stall (surface
     * loss, backgrounding) never causes a burst of unpaced frames.
     */
    fun nextDeadlineNanos(
        previousDeadlineNanos: Long,
        nowNanos: Long,
        frameRate: Int,
    ): Long {
        val interval = frameIntervalNanos(frameRate)
        val scheduled = previousDeadlineNanos + interval
        return if (nowNanos - scheduled >= interval) {
            nowNanos + interval
        } else {
            scheduled
        }
    }

    /** Nanoseconds to wait until [deadlineNanos]; never negative. */
    fun waitNanos(deadlineNanos: Long, nowNanos: Long): Long =
        maxOf(0L, deadlineNanos - nowNanos)
}
