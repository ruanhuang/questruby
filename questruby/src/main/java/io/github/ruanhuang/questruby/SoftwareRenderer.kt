package io.github.ruanhuang.questruby

/**
 * Software renderer first slice (docs/GRAPHICS-FRAME-PUMP.md):
 * z-ordered sprite snapshots blitted into an ARGB framebuffer with
 * source-over alpha blending and clipping. Pure Kotlin, no Canvas
 * yet: the framebuffer is what a later Canvas/Surface presenter
 * uploads, and host tests can assert exact pixels for a synthetic
 * scene. Sprite pixels use the BitmapBridge RGBA layout
 * (`[r, g, b, a, ...]`, row-major) with nearest-neighbour zoom and
 * horizontal mirror, blend type (0 normal, 1 addition,
 * 2 subtraction), tone and colour overlay. Tone/colour formulas
 * are provisional (grey mixes toward luminance, tone channels
 * add, colour mixes by its alpha); angle is a later slice.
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
    val blendType: Int = 0,
    val toneRed: Int = 0,
    val toneGreen: Int = 0,
    val toneBlue: Int = 0,
    val toneGray: Int = 0,
    val colorRed: Int = 0,
    val colorGreen: Int = 0,
    val colorBlue: Int = 0,
    val colorAlpha: Int = 0,
    /** Sprite angle, milli-degrees counter-clockwise. */
    val angleMilli: Int = 0,
    val pivotX: Int = x,
    val pivotY: Int = y,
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
        val angle = ((sprite.angleMilli % 360000) + 360000) % 360000
        if (angle == 0) {
            for (destY in 0 until destHeight) {
                for (destX in 0 until destWidth) {
                    plot(sprite, opacity, destWidth, destHeight,
                        destX, destY, sprite.x + destX, sprite.y + destY)
                }
            }
            return
        }
        // RGSS angle: degrees counter-clockwise about the sprite
        // origin (x, y). Inverse-sample each output pixel centre.
        val rad = angle * Math.PI / 180000.0
        val cos = kotlin.math.cos(rad)
        val sin = kotlin.math.sin(rad)
        val relX = sprite.x - sprite.pivotX
        val relY = sprite.y - sprite.pivotY
        var minX = Int.MAX_VALUE; var maxX = Int.MIN_VALUE
        var minY = Int.MAX_VALUE; var maxY = Int.MIN_VALUE
        for ((cx, cy) in listOf(
            relX to relY, relX + destWidth to relY,
            relX to relY + destHeight,
            relX + destWidth to relY + destHeight,
        )) {
            val rx = cx * cos + cy * sin
            val ry = -cx * sin + cy * cos
            minX = minOf(minX, kotlin.math.floor(rx).toInt())
            maxX = maxOf(maxX, kotlin.math.ceil(rx).toInt())
            minY = minOf(minY, kotlin.math.floor(ry).toInt())
            maxY = maxOf(maxY, kotlin.math.ceil(ry).toInt())
        }
        for (ry in minY until maxY) {
            for (rx in minX until maxX) {
                val px = rx + 0.5; val py = ry + 0.5
                val u = px * cos - py * sin - relX
                val v = px * sin + py * cos - relY
                val destX = kotlin.math.floor(u).toInt()
                val destY = kotlin.math.floor(v).toInt()
                if (destX !in 0 until destWidth ||
                    destY !in 0 until destHeight) continue
                plot(sprite, opacity, destWidth, destHeight,
                    destX, destY,
                    sprite.pivotX + rx, sprite.pivotY + ry)
            }
        }
    }

    private fun plot(
        sprite: SpriteSnapshot, opacity: Int,
        destWidth: Int, destHeight: Int,
        destX: Int, destY: Int, dx: Int, dy: Int,
    ) {
        if (dx < 0 || dx >= width || dy < 0 || dy >= height) return
        val clip = sprite.clip
        if (clip != null && (dx < clip.x || dx >= clip.x + clip.width ||
                dy < clip.y || dy >= clip.y + clip.height)) return
        val sy = destY * sprite.height / destHeight
        val rawSx = destX * sprite.width / destWidth
        val sx = if (sprite.mirror) sprite.width - 1 - rawSx else rawSx
        val src = ((sprite.srcY + sy) * sprite.bitmapWidth +
            sprite.srcX + sx) * 4
        if (src + 3 >= sprite.rgba.size) return
        val srcAlpha = sprite.rgba[src + 3].coerceIn(0, 255) *
            opacity / 255
        if (srcAlpha == 0) return
        var r = sprite.rgba[src].coerceIn(0, 255)
        var g = sprite.rgba[src + 1].coerceIn(0, 255)
        var b = sprite.rgba[src + 2].coerceIn(0, 255)
        val gray = sprite.toneGray.coerceIn(0, 255)
        if (gray > 0) {
            val lum = (r * 299 + g * 587 + b * 114) / 1000
            r += (lum - r) * gray / 255
            g += (lum - g) * gray / 255
            b += (lum - b) * gray / 255
        }
        r = (r + sprite.toneRed).coerceIn(0, 255)
        g = (g + sprite.toneGreen).coerceIn(0, 255)
        b = (b + sprite.toneBlue).coerceIn(0, 255)
        val colorAlpha = sprite.colorAlpha.coerceIn(0, 255)
        if (colorAlpha > 0) {
            r += (sprite.colorRed.coerceIn(0, 255) - r) *
                colorAlpha / 255
            g += (sprite.colorGreen.coerceIn(0, 255) - g) *
                colorAlpha / 255
            b += (sprite.colorBlue.coerceIn(0, 255) - b) *
                colorAlpha / 255
        }
        val index = dy * width + dx
        framebuffer[index] = when (sprite.blendType) {
            1 -> blendAddSub(framebuffer[index], r, g, b, srcAlpha, 1)
            2 -> blendAddSub(framebuffer[index], r, g, b, srcAlpha, -1)
            else -> blendOver(framebuffer[index], r, g, b, srcAlpha)
        }
    }

    private fun blendAddSub(
        dst: Int, r: Int, g: Int, b: Int, srcAlpha: Int, sign: Int,
    ): Int {
        fun channel(dstChannel: Int, srcChannel: Int): Int =
            (dstChannel + sign * srcChannel * srcAlpha / 255)
                .coerceIn(0, 255)
        val outA = maxOf((dst ushr 24) and 0xFF, srcAlpha)
        return (outA shl 24) or
            (channel((dst shr 16) and 0xFF, r) shl 16) or
            (channel((dst shr 8) and 0xFF, g) shl 8) or
            channel(dst and 0xFF, b)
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
