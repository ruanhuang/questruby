package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneSnapshotTest {

    private fun row(id: Long = 42L, version: Long = 3L) = SceneRow(
        z = 5, order = 1, x = 9, y = 20, srcX = 0, srcY = 0,
        srcWidth = 2, srcHeight = 1, opacity = 255,
        clip = ClipRect(0, 0, 640, 480),
        bitmapId = id, bitmapVersion = version, bitmapWidth = 2,
    )

    @Test
    fun parsesShimRowAndRejectsMalformed() {
        val parsed = SceneRow.fromLongs(
            longArrayOf(5, 1, 9, 20, 0, 0, 2, 1, 255, 0, 0, 640, 480, 42, 3, 2, 4, 3, 1, 1, 10, -20, 30, 40, 1, 2, 3, 4, 90000, 9, 20),
        )
        assertEquals(
            row().copy(
                destWidth = 4, destHeight = 3, mirror = true,
                blendType = 1, toneRed = 10, toneGreen = -20,
                toneBlue = 30, toneGray = 40, colorRed = 1,
                colorGreen = 2, colorBlue = 3, colorAlpha = 4,
                angleMilli = 90000, pivotX = 9, pivotY = 20,
            ),
            parsed,
        )
        assertNull(SceneRow.fromLongs(longArrayOf(1, 2, 3)))
    }

    @Test
    fun holderIsLatestWinsAndRejectsStale() {
        val holder = SceneSnapshotHolder()
        assertNull(holder.latest())
        assertTrue(holder.publish(SceneFrame(listOf(row()), 100L)))
        assertFalse(holder.publish(SceneFrame(emptyList(), 50L)))
        assertEquals(1, holder.latest()?.rows?.size)
        assertTrue(holder.publish(SceneFrame(emptyList(), 150L)))
        assertEquals(0, holder.latest()?.rows?.size)
    }

    @Test
    fun cacheTracksVersionsAndRetainsLiveOnly() {
        val cache = BitmapCache()
        assertTrue(cache.needsFetch(42L, 3L))
        cache.put(
            42L,
            BitmapPixels(3L, 2, 1, intArrayOf(255, 0, 0, 255, 0, 255, 0, 255)),
        )
        assertFalse(cache.needsFetch(42L, 3L))
        assertTrue(cache.needsFetch(42L, 4L))
        cache.put(99L, BitmapPixels(1L, 1, 1, intArrayOf(0, 0, 0, 255)))
        cache.retainOnly(listOf(row()))
        assertNull(cache.get(99L))
        assertEquals(2, cache.get(42L)?.width)
    }

    @Test
    fun convertsRowsSkippingUnfetchedBitmaps() {
        val cache = BitmapCache()
        cache.put(
            42L,
            BitmapPixels(3L, 2, 1, intArrayOf(255, 0, 0, 255, 0, 255, 0, 255)),
        )
        val frame = SceneFrame(listOf(row(), row(id = 77L)), 1L)
        val sprites = frame.toSpriteSnapshots(cache)
        assertEquals(1, sprites.size)
        assertEquals(9, sprites[0].x)
        assertEquals(2, sprites[0].bitmapWidth)
        assertEquals(ClipRect(0, 0, 640, 480), sprites[0].clip)
        // And the converted sprite renders its exact pixels.
        val renderer = SoftwareRenderer(11, 21)
        renderer.clear(0xFF000000.toInt())
        renderer.renderScene(sprites)
        assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[20 * 11 + 9])
        assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[20 * 11 + 10])
    }
}
