package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Test

class FramePumpTest {

    @Test
    fun firstFrameImmediateThenPaces() {
        var now = 1_000_000_000L
        val sleeps = mutableListOf<Long>()
        val pump = FramePump(
            clockNanos = { now },
            sleeper = { wait -> sleeps += wait; now += wait },
        )
        assertEquals(now, pump.awaitFrame(40))
        assertEquals(emptyList<Long>(), sleeps)
        // 10 ms of game logic, then wait the remaining 15 ms at 40 FPS.
        now += 10_000_000L
        pump.awaitFrame(40)
        assertEquals(listOf(15_000_000L), sleeps)
        // On-schedule next frame waits a full interval, no drift.
        pump.awaitFrame(40)
        assertEquals(listOf(15_000_000L, 25_000_000L), sleeps)
    }

    @Test
    fun surfaceLossSkipsWaitAndRebases() {
        var now = 0L
        val sleeps = mutableListOf<Long>()
        val pump = FramePump(
            clockNanos = { now },
            sleeper = { wait -> sleeps += wait; now += wait },
        )
        pump.awaitFrame(60)
        pump.surfaceAvailable = false
        now += 5_000_000_000L
        assertEquals(now, pump.awaitFrame(60))
        assertEquals(emptyList<Long>(), sleeps)
        // Surface back: first frame immediate, no catch-up burst.
        pump.surfaceAvailable = true
        assertEquals(now, pump.awaitFrame(60))
        assertEquals(emptyList<Long>(), sleeps)
    }

    @Test
    fun resetMakesNextFrameImmediate() {
        var now = 0L
        val sleeps = mutableListOf<Long>()
        val pump = FramePump(
            clockNanos = { now },
            sleeper = { wait -> sleeps += wait; now += wait },
        )
        pump.awaitFrame(40)
        pump.reset()
        assertEquals(0L, pump.awaitFrame(40))
        assertEquals(emptyList<Long>(), sleeps)
    }
}
