package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun publishSceneRequestsOnlyUnfetchedBitmaps() {
        HostBridge.publishScene("")
        val row = "5,1,9,20,0,0,2,1,255,0,0,640,480,42,3,2,2,1,0,0,0,0,0,0,0,0,0,0,0,9,20"
        // Same bitmap twice in one frame: requested once.
        assertEquals("42", HostBridge.publishScene("$row,$row"))
        assertTrue(HostBridge.latestSceneSprites().isEmpty())
        assertTrue(
            HostBridge.publishBitmap(42L, 3L, 2, 1, "255,0,0,255,0,255,0,255"),
        )
        assertEquals("", HostBridge.publishScene(row))
        val sprites = HostBridge.latestSceneSprites()
        assertEquals(1, sprites.size)
        assertEquals(9, sprites[0].x)
        // A version bump requests a refetch.
        assertEquals(
            "42",
            HostBridge.publishScene(row.replace(",42,3,2", ",42,4,2")),
        )
        HostBridge.publishScene("")
    }

    @Test
    fun publishSceneAndBitmapRejectMalformed() {
        HostBridge.publishScene("")
        assertEquals("", HostBridge.publishScene("1,2,3"))
        assertEquals("", HostBridge.publishScene("a,b,c"))
        assertFalse(HostBridge.publishBitmap(1L, 1L, 0, 1, ""))
        assertFalse(HostBridge.publishBitmap(1L, 1L, 2, 1, "255,0,0"))
        assertFalse(HostBridge.publishBitmap(1L, 1L, 1, 1, "256,0,0,255"))
        assertFalse(HostBridge.publishBitmap(1L, 1L, 1, 1, "x,0,0,255"))
        HostBridge.publishScene("")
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
