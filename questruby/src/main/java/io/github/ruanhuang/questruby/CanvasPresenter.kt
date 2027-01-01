package io.github.ruanhuang.questruby

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/**
 * Letterbox fit math for presenting the software framebuffer
 * (docs/GRAPHICS-FRAME-PUMP.md). Pure integer math so host tests can
 * pin the exact destination rectangle; the Canvas work itself lives
 * in [CanvasPresenter] and is proven on the emulator.
 */
internal object PresenterMath {

    /**
     * Largest centered rectangle with the source aspect ratio that
     * fits inside the destination; empty when any size is invalid.
     */
    fun fitRect(srcWidth: Int, srcHeight: Int, dstWidth: Int, dstHeight: Int): ClipRect {
        if (srcWidth <= 0 || srcHeight <= 0 || dstWidth <= 0 || dstHeight <= 0) {
            return ClipRect(0, 0, 0, 0)
        }
        // Compare dstWidth/srcWidth vs dstHeight/srcHeight without
        // floating point: width-limited when dstW*srcH <= dstH*srcW.
        val widthLimited =
            dstWidth.toLong() * srcHeight <= dstHeight.toLong() * srcWidth
        val width: Int
        val height: Int
        if (widthLimited) {
            width = dstWidth
            height = (dstWidth.toLong() * srcHeight / srcWidth)
                .toInt().coerceAtLeast(1)
        } else {
            height = dstHeight
            width = (dstHeight.toLong() * srcWidth / srcHeight)
                .toInt().coerceAtLeast(1)
        }
        return ClipRect(
            x = (dstWidth - width) / 2,
            y = (dstHeight - height) / 2,
            width = width,
            height = height,
        )
    }
}

/**
 * Uploads a [SoftwareRenderer] framebuffer to a reusable
 * [Bitmap] and draws it letterboxed onto a [Canvas]. The embedding
 * app owns the surface; this presenter only draws into the canvas it
 * is handed, on the caller's thread.
 */
internal class CanvasPresenter {

    private var bitmap: Bitmap? = null

    private val defaultPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun present(
        canvas: Canvas,
        renderer: SoftwareRenderer,
        paint: Paint = defaultPaint,
    ) {
        val target = ensureBitmap(renderer.width, renderer.height)
        target.setPixels(
            renderer.framebuffer, 0, renderer.width,
            0, 0, renderer.width, renderer.height,
        )
        val dest = PresenterMath.fitRect(
            renderer.width, renderer.height, canvas.width, canvas.height,
        )
        if (dest.width <= 0 || dest.height <= 0) return
        canvas.drawBitmap(
            target, null,
            RectF(
                dest.x.toFloat(), dest.y.toFloat(),
                (dest.x + dest.width).toFloat(),
                (dest.y + dest.height).toFloat(),
            ),
            paint,
        )
    }

    /** Frees the reusable bitmap; the next present recreates it. */
    fun release() {
        bitmap?.recycle()
        bitmap = null
    }

    private fun ensureBitmap(width: Int, height: Int): Bitmap {
        val current = bitmap
        if (current != null && !current.isRecycled &&
            current.width == width && current.height == height
        ) {
            return current
        }
        current?.recycle()
        val created = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap = created
        return created
    }
}
