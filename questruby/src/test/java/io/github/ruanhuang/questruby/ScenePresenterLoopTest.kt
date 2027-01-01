package io.github.ruanhuang.questruby

import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScenePresenterLoopTest {

    @Test
    fun loopRendersRepeatedlyAndStopsCleanly() {
        val renders = AtomicInteger(0)
        val loop = ScenePresenterLoop(
            renderOnce = {
                renders.incrementAndGet()
                true
            },
            intervalNanos = 1_000_000L,
        )
        assertFalse(loop.isRunning)
        loop.start()
        loop.start() // idempotent: still one thread
        assertTrue(loop.isRunning)
        val deadline = System.currentTimeMillis() + 5_000L
        while (renders.get() < 3 && System.currentTimeMillis() < deadline) {
            Thread.sleep(5L)
        }
        assertTrue(renders.get() >= 3)
        loop.stop()
        assertFalse(loop.isRunning)
        val stoppedAt = renders.get()
        Thread.sleep(50L)
        assertTrue(renders.get() <= stoppedAt + 1)
        loop.stop() // idempotent
    }

    @Test
    fun renderFailureDoesNotKillLoop() {
        val attempts = AtomicInteger(0)
        val loop = ScenePresenterLoop(
            renderOnce = {
                if (attempts.incrementAndGet() < 3) {
                    throw IllegalStateException("synthetic present failure")
                }
                true
            },
            intervalNanos = 1_000_000L,
        )
        loop.start()
        try {
            val deadline = System.currentTimeMillis() + 5_000L
            while (attempts.get() < 3 && System.currentTimeMillis() < deadline) {
                Thread.sleep(5L)
            }
            assertTrue(attempts.get() >= 3)
            assertTrue(loop.isRunning)
        } finally {
            loop.stop()
        }
    }
}
