package io.github.ruanhuang.questruby

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.ceil

/**
 * Text rendering for Bitmap#draw_text (docs/DRAW-TEXT.md). Called from
 * native code through JNI reflection on the Ruby thread. Uses the
 * system typeface only: no font files are bundled, and game-supplied
 * fonts are a later slice. Any failure returns null / -1 so the shim
 * degrades to its previous no-op / estimate behaviour.
 */
internal object TextBridge {

    private fun paint(size: Int, bold: Int, italic: Int): Paint {
        val style = when {
            bold != 0 && italic != 0 -> Typeface.BOLD_ITALIC
            bold != 0 -> Typeface.BOLD
            italic != 0 -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size.coerceIn(1, 1000).toFloat()
            typeface = Typeface.create(Typeface.DEFAULT, style)
        }
    }

    /** Measured text width in pixels, or -1 on failure. */
    @JvmStatic
    fun measure(text: String, size: Int, bold: Int, italic: Int): Int {
        return try {
            ceil(paint(size, bold, italic).measureText(text)).toInt()
        } catch (e: Exception) {
            -1
        }
    }

    /**
     * Renders [text] into a transparent [width] x [height] rect and
     * returns RGBA channels comma-joined (provisional encoding, same
     * as scene bitmaps), or null on failure. Align: 0 left, 1 centre,
     * 2 right; text is centred vertically in the rect.
     */
    @JvmStatic
    fun render(
        text: String,
        size: Int,
        bold: Int,
        italic: Int,
        argb: Int,
        width: Int,
        height: Int,
        align: Int,
    ): String? {
        if (width !in 1..4096 || height !in 1..4096) return null
        return try {
            val paint = paint(size, bold, italic).apply { color = argb }
            val bitmap = Bitmap.createBitmap(
                width, height, Bitmap.Config.ARGB_8888,
            )
            val canvas = Canvas(bitmap)
            val textWidth = paint.measureText(text)
            val x = when (align) {
                1 -> (width - textWidth) / 2f
                2 -> width - textWidth
                else -> 0f
            }
            val fm = paint.fontMetrics
            val baseline = (height - fm.ascent - fm.descent) / 2f
            canvas.drawText(text, x, baseline, paint)
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            bitmap.recycle()
            val out = StringBuilder(pixels.size * 4)
            for ((index, px) in pixels.withIndex()) {
                if (index > 0) out.append(',')
                out.append((px shr 16) and 0xFF).append(',')
                    .append((px shr 8) and 0xFF).append(',')
                    .append(px and 0xFF).append(',')
                    .append((px ushr 24) and 0xFF)
            }
            out.toString()
        } catch (e: Exception) {
            null
        }
    }
}
