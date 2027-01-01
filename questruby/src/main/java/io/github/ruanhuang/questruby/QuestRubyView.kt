package io.github.ruanhuang.questruby

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.SurfaceHolder
import android.view.SurfaceView

/**
 * Embeddable game surface: draws the latest scene published by the
 * Ruby thread (docs/SCENE-SNAPSHOT.md) letterboxed onto its surface.
 *
 * The embedding app only places this view; presentation starts when
 * the surface is created and stops (joining the presenter thread)
 * when it is destroyed, so rotation or backgrounding cannot leak a
 * drawing thread. This view never calls into Ruby: it reads the
 * latest published frame and renders it on the presenter thread.
 * Before the first frame it presents a black screen once.
 */
class QuestRubyView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    private val sceneRenderer = SceneFrameRenderer()
    private val canvasPresenter = CanvasPresenter()

    @Volatile
    private var presentedOnce: Boolean = false

    private val presenterLoop = ScenePresenterLoop(
        renderOnce = { presentOnce() },
    )

    /** True while the presenter thread is running (tests/diagnostics). */
    internal val isPresenting: Boolean
        get() = presenterLoop.isRunning

    init {
        sceneRenderer.renderer.clear(Color.BLACK)
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        presentedOnce = false
        sceneRenderer.invalidate()
        presenterLoop.start()
    }

    override fun surfaceChanged(
        holder: SurfaceHolder,
        format: Int,
        width: Int,
        height: Int,
    ) {
        // New size: redraw the current frame even if it is unchanged.
        presentedOnce = false
        sceneRenderer.invalidate()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        presenterLoop.stop()
        canvasPresenter.release()
        presentedOnce = false
    }

    /**
     * One presenter pass. Returns true when pixels were presented.
     * Skips the surface lock entirely when the scene is unchanged
     * and this surface already shows it.
     */
    private fun presentOnce(): Boolean {
        val changed = sceneRenderer.render(
            HostBridge.sceneHolder.latest(),
            HostBridge.bitmapCache,
        )
        if (!changed && presentedOnce) return false
        val surfaceHolder = holder
        if (!surfaceHolder.surface.isValid) return false
        val canvas = try {
            surfaceHolder.lockCanvas()
        } catch (e: IllegalArgumentException) {
            null
        } ?: return false
        try {
            canvas.drawColor(Color.BLACK)
            canvasPresenter.present(canvas, sceneRenderer.renderer)
        } finally {
            surfaceHolder.unlockCanvasAndPost(canvas)
        }
        presentedOnce = true
        return true
    }
}
