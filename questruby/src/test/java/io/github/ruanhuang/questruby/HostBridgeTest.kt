package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostBridgeTest {

    @Test
    fun inputMaskFlowsThroughHolder() {
        HostBridge.inputHolder.clear()
        assertEquals(0, HostBridge.latestInputMask())
        val mask = InputButtons.maskOf(InputButtons.C, InputButtons.DOWN)
        assertTrue(
            HostBridge.inputHolder.publish(
                InputSnapshot(mask, System.nanoTime()),
            ),
        )
        assertEquals(mask, HostBridge.latestInputMask())
        HostBridge.inputHolder.clear()
    }

    @Test
    fun awaitFrameWithoutSurfaceReturnsImmediately() {
        HostBridge.framePump.surfaceAvailable = false
        try {
            val before = System.nanoTime()
            val stamp = HostBridge.awaitFrame(60)
            assertTrue(stamp >= before)
        } finally {
            HostBridge.framePump.surfaceAvailable = true
            HostBridge.framePump.reset()
        }
    }
}
