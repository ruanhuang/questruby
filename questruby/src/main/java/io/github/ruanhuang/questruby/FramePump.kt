package io.github.ruanhuang.questruby

/**
 * Pacing frame pump (docs/GRAPHICS-FRAME-PUMP.md), pure Kotlin so the
 * hand-off contract is host-testable without a surface.
 *
 * The Ruby thread calls [awaitFrame] once per `Graphics.update` frame
 * (through the `QuestRuby.frame_pump` hook once wired); it blocks via
 * the injected [sleeper] until the next frame deadline computed by
 * [FramePacing], then returns the monotonic frame timestamp. Clock
 * and sleeper are injected: production passes
 * `System.nanoTime` and a park/sleep, tests pass fakes. A vsync /
 * Choreographer implementation can replace the sleeper later without
 * changing this contract.
 *
 * Surface loss: while [surfaceAvailable] is false, [awaitFrame]
 * returns immediately without sleeping (frame skipped, game logic
 * keeps running) and the schedule rebases on the next available
 * frame, so regaining a surface never bursts unpaced frames.
 */
internal class FramePump(
    private val clockNanos: () -> Long,
    private val sleeper: (Long) -> Unit,
) {
    @Volatile
    var surfaceAvailable: Boolean = true

    private var previousDeadlineNanos: Long? = null

    /**
     * Waits for the next frame at [frameRate] and returns its
     * monotonic timestamp. The first frame never waits.
     */
    @Synchronized
    fun awaitFrame(frameRate: Int): Long {
        val now = clockNanos()
        if (!surfaceAvailable) {
            previousDeadlineNanos = null
            return now
        }
        val previous = previousDeadlineNanos
        if (previous == null) {
            previousDeadlineNanos = now
            return now
        }
        val deadline = FramePacing.nextDeadlineNanos(previous, now, frameRate)
        previousDeadlineNanos = deadline
        val wait = FramePacing.waitNanos(deadline, now)
        if (wait > 0L) sleeper(wait)
        return clockNanos()
    }

    /** Forgets the schedule; the next frame is immediate. */
    @Synchronized
    fun reset() {
        previousDeadlineNanos = null
    }
}
