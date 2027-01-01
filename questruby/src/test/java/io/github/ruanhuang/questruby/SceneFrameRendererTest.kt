package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneFrameRendererTest {

    private fun frame(timestamp: Long, x: Int) = SceneFrame(
        rows = listOf(
            SceneRow(
                z = 0, order = 0, x = x, y = 1, srcX = 0, srcY = 0,
                srcWidth = 1, srcHeight = 1, opacity = 255,
                clip = ClipRect(0, 0, 4, 3),
                bitmapId = 7L, bitmapVersion = 1L, bitmapWidth = 1,
            ),
        ),
        timestampNanos = timestamp,
    )

    @Test
    fun rendersOnlyWhenTimestampChanges() {
        val cache = BitmapCache()
        cache.put(7L, BitmapPixels(1L, 1, 1, intArrayOf(255, 0, 0, 255)))
        val presenter = SceneFrameRenderer(4, 3)
        assertFalse(presenter.render(null, cache))
        assertTrue(presenter.render(frame(100L, 1), cache))
        assertEquals(
            0xFFFF0000.toInt(),
            presenter.renderer.framebuffer[1 * 4 + 1],
        )
        // Same timestamp: no redraw, even if rows differ.
        assertFalse(presenter.render(frame(100L, 2), cache))
        assertEquals(
            0xFF000000.toInt(),
            presenter.renderer.framebuffer[1 * 4 + 2],
        )
        // New timestamp redraws and clears the old position.
        assertTrue(presenter.render(frame(200L, 2), cache))
        assertEquals(
            0xFF000000.toInt(),
            presenter.renderer.framebuffer[1 * 4 + 1],
        )
        assertEquals(
            0xFFFF0000.toInt(),
            presenter.renderer.framebuffer[1 * 4 + 2],
        )
        presenter.invalidate()
        assertTrue(presenter.render(frame(200L, 2), cache))
    }
}
