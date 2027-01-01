package io.github.ruanhuang.questruby

/**
 * Software renderer first slice (docs/GRAPHICS-FRAME-PUMP.md):
 * z-ordered sprite snapshots blitted into an ARGB framebuffer with
 * source-over alpha blending and clipping. Pure Kotlin, no Canvas
 * yet: the framebuffer is what a later Canvas/Surface presenter
 * uploads, and host tests can assert exact pixels for a synthetic
 * scene. Sprite pixels use the BitmapBridge RGBA layout
 * (`[r, g, b, a, ...]`, row-major) with nearest-neighbour zoom and
 * horizontal mirror; angle/tone/blend modes are later slices and
 * are not claimed here.
 */
internal data class ClipRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

internal data class SpriteSnapshot(
    val z: Int,
    val order: Int,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val rgba: IntArray,
    val opacity: Int = 255,
    val visible: Boolean = true,
    /** Source rectangle origin inside the bitmap (src_rect). */
    val srcX: Int = 0,
    val srcY: Int = 0,
    /** Full bitmap row width when [width] is a src_rect crop. */
    val bitmapWidth: Int = width,
    /** Viewport clip in framebuffer coordinates; null = full frame. */
    val clip: ClipRect? = null,
    /** Destination size after zoom; defaults to source size. */
    val destWidth: Int = width,
    val destHeight: Int = height,
    /** Horizontal flip of the source rectangle. */
    val mirror: Boolean = false,
)

internal class SoftwareRenderer(
    val width: Int,
    val height: Int,
) {
    /** Packed ARGB pixels, row-major. */
    val framebuffer: IntArray = IntArray(width * height)

    fun clear(argb: Int) {
        framebuffer.fill(argb)
    }

    /** Draws [sprites] back-to-front: z ascending, then order. */
    fun renderScene(sprites: List<SpriteSnapshot>) {
        sprites
            .filter { it.visible && it.opacity > 0 }
            .sortedWith(compareBy({ it.z }, { it.order }))
            .forEach { drawSprite(it) }
    }

    fun drawSprite(sprite: SpriteSnapshot) {
        val opacity = sprite.opacity.coerceIn(0, 255)
        if (opacity == 0 || sprite.width <= 0 || sprite.height <= 0) return
        val destWidth = if (sprite.destWidth > 0) sprite.destWidth else sprite.width
        val destHeight = if (sprite.destHeight > 0) sprite.destHeight else sprite.height
        for (destY in 0 until destHeight) {
            val sy = destY * sprite.height / destHeight
            val dy = sprite.y + destY
            if (dy < 0 || dy >= height) continue
            val clip = sprite.clip
            if (clip != null &&
                (dy < clip.y || dy >= clip.y + clip.height)
            ) {
                continue
            }
            for (destX in 0 until destWidth) {
                val rawSx = destX * sprite.width / destWidth
                val sx = if (sprite.mirror) sprite.width - 1 - rawSx else rawSx
                val dx = sprite.x + destX
                if (dx < 0 || dx >= width) continue
                if (clip != null &&
                    (dx < clip.x || dx >= clip.x + clip.width)
                ) {
                    continue
                }
                val src = ((sprite.srcY + sy) * sprite.bitmapWidth +
                    sprite.srcX + sx) * 4
                if (src + 3 >= sprite.rgba.size) continue
                val srcAlpha = sprite.rgba[src + 3].coerceIn(0, 255) *
                    opacity / 255
                if (srcAlpha == 0) continue
                val index = dy * width + dx
                framebuffer[index] = blendOver(
                    framebuffer[index],
                    sprite.rgba[src].coerceIn(0, 255),
                    sprite.rgba[src + 1].coerceIn(0, 255),
                    sprite.rgba[src + 2].coerceIn(0, 255),
                    srcAlpha,
                )
            }
        }
    }

    private fun blendOver(dst: Int, r: Int, g: Int, b: Int, srcAlpha: Int): Int {
        val inv = 255 - srcAlpha
        val outR = (r * srcAlpha + ((dst shr 16) and 0xFF) * inv) / 255
        val outG = (g * srcAlpha + ((dst shr 8) and 0xFF) * inv) / 255
        val outB = (b * srcAlpha + (dst and 0xFF) * inv) / 255
        val outA = srcAlpha + ((dst ushr 24) and 0xFF) * inv / 255
        return (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
    }
}
