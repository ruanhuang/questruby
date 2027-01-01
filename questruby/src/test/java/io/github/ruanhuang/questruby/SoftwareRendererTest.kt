package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Test

class SoftwareRendererTest {

    private fun solid(r: Int, g: Int, b: Int, a: Int) =
        intArrayOf(r, g, b, a)

    @Test
    fun opaqueSpriteReplacesAndClips() {
        val renderer = SoftwareRenderer(2, 2)
        renderer.clear(0xFF0000FF.toInt())
        renderer.drawSprite(
            SpriteSnapshot(
                z = 0, order = 0, x = -1, y = 0, width = 2, height = 1,
                rgba = intArrayOf(255, 0, 0, 255, 0, 255, 0, 255),
            ),
        )
        // Left pixel clipped away; green lands at (0,0), rest stays blue.
        assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[0])
        assertEquals(0xFF0000FF.toInt(), renderer.framebuffer[1])
        assertEquals(0xFF0000FF.toInt(), renderer.framebuffer[2])
    }

    @Test
    fun alphaAndOpacityBlendSourceOver() {
        val renderer = SoftwareRenderer(1, 1)
        renderer.clear(0xFF0000FF.toInt())
        renderer.drawSprite(
            SpriteSnapshot(
                z = 0, order = 0, x = 0, y = 0, width = 1, height = 1,
                rgba = solid(255, 0, 0, 128),
            ),
        )
        // Half red over blue -> (128, 0, 127).
        assertEquals(0xFF80007F.toInt(), renderer.framebuffer[0])

        val faded = SoftwareRenderer(1, 1)
        faded.clear(0xFF000000.toInt())
        faded.drawSprite(
            SpriteSnapshot(
                z = 0, order = 0, x = 0, y = 0, width = 1, height = 1,
                rgba = solid(255, 255, 255, 255), opacity = 128,
            ),
        )
        assertEquals(0xFF808080.toInt(), faded.framebuffer[0])
    }

    @Test
    fun srcRectCropAndViewportClip() {
        val renderer = SoftwareRenderer(3, 1)
        renderer.clear(0xFF000000.toInt())
        // 2x1 bitmap (red, green); crop to green, clip to x in [1,2).
        renderer.drawSprite(
            SpriteSnapshot(
                z = 0, order = 0, x = 0, y = 0, width = 1, height = 1,
                rgba = intArrayOf(255, 0, 0, 255, 0, 255, 0, 255),
                srcX = 1, bitmapWidth = 2,
                clip = ClipRect(x = 1, y = 0, width = 1, height = 1),
            ),
        )
        // Drawn at x=0 but clipped out, so frame stays black.
        assertEquals(0xFF000000.toInt(), renderer.framebuffer[0])
        renderer.drawSprite(
            SpriteSnapshot(
                z = 0, order = 1, x = 1, y = 0, width = 1, height = 1,
                rgba = intArrayOf(255, 0, 0, 255, 0, 255, 0, 255),
                srcX = 1, bitmapWidth = 2,
                clip = ClipRect(x = 1, y = 0, width = 1, height = 1),
            ),
        )
        assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[1])
        assertEquals(0xFF000000.toInt(), renderer.framebuffer[2])
    }

    @Test
    fun zoomAndMirrorScaleNearestNeighbour() {
        val renderer = SoftwareRenderer(4, 2)
        renderer.clear(0xFF000000.toInt())
        // 2x1 (red, green) zoomed to 4x2 and mirrored: green first.
        renderer.drawSprite(
            SpriteSnapshot(
                z = 0, order = 0, x = 0, y = 0, width = 2, height = 1,
                rgba = intArrayOf(255, 0, 0, 255, 0, 255, 0, 255),
                destWidth = 4, destHeight = 2, mirror = true,
            ),
        )
        assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[0])
        assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[1])
        assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[2])
        assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[3])
        assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[4])
        assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[7])
    }

    @Test
    fun blendToneAndColorAdjustPixels() {
        fun draw(sprite: SpriteSnapshot): Int {
            val renderer = SoftwareRenderer(1, 1)
            renderer.clear(0xFF646464.toInt())
            renderer.drawSprite(sprite)
            return renderer.framebuffer[0]
        }
        fun base() = SpriteSnapshot(
            z = 0, order = 0, x = 0, y = 0, width = 1, height = 1,
            rgba = solid(100, 0, 0, 255),
        )
        // Addition: 100 + 100 red, other channels unchanged.
        assertEquals(0xFFC86464.toInt(), draw(base().copy(blendType = 1)))
        // Subtraction: 100 - 100 red.
        assertEquals(0xFF006464.toInt(), draw(base().copy(blendType = 2)))
        // Tone adds per channel (clamped by coerce in renderer).
        assertEquals(
            0xFF6E0000.toInt(),
            draw(base().copy(toneRed = 10, toneGreen = -5)),
        )
        // Full grey: luminance of (100,0,0) is 29.
        assertEquals(0xFF1D1D1D.toInt(), draw(base().copy(toneGray = 255)))
        // Full colour overlay replaces the source colour.
        assertEquals(
            0xFF0000FF.toInt(),
            draw(base().copy(colorBlue = 255, colorAlpha = 255)),
        )
    }

    @Test
    fun angleRotatesCounterClockwiseAboutPivot() {
        // 2x1 red/green at (3,4), angle 90 CCW about (3,4):
        // red lands (3,3), green lands (3,2).
        val renderer = SoftwareRenderer(6, 6)
        renderer.clear(0xFF000000.toInt())
        renderer.drawSprite(
            SpriteSnapshot(
                z = 0, order = 0, x = 3, y = 4, width = 2, height = 1,
                rgba = intArrayOf(
                    255, 0, 0, 255, 0, 255, 0, 255,
                ),
                angleMilli = 90000, pivotX = 3, pivotY = 4,
            ),
        )
        assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[3 * 6 + 3])
        assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[2 * 6 + 3])
        assertEquals(0xFF000000.toInt(), renderer.framebuffer[4 * 6 + 3])
        assertEquals(0xFF000000.toInt(), renderer.framebuffer[4 * 6 + 4])
    }

    @Test
    fun sceneDrawsZOrderAndSkipsInvisible() {
        val renderer = SoftwareRenderer(1, 1)
        renderer.clear(0xFF000000.toInt())
        renderer.renderScene(
            listOf(
                SpriteSnapshot(
                    z = 10, order = 0, x = 0, y = 0, width = 1, height = 1,
                    rgba = solid(0, 255, 0, 255),
                ),
                SpriteSnapshot(
                    z = 0, order = 1, x = 0, y = 0, width = 1, height = 1,
                    rgba = solid(255, 0, 0, 255),
                ),
                SpriteSnapshot(
                    z = 99, order = 2, x = 0, y = 0, width = 1, height = 1,
                    rgba = solid(255, 255, 255, 255), visible = false,
                ),
            ),
        )
        // Green (z=10) over red (z=0); invisible white skipped.
        assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[0])
    }
}
