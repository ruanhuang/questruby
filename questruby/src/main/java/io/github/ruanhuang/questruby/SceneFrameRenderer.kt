package io.github.ruanhuang.questruby

/**
 * Presenter-side glue (docs/SCENE-SNAPSHOT.md): renders the latest
 * published [SceneFrame] into a [SoftwareRenderer] framebuffer, but
 * only when the frame timestamp changed since the last render, so a
 * presenter thread can poll cheaply while Ruby is paced or idle.
 * Runs entirely on the caller's thread and never calls into Ruby;
 * surface/Canvas presentation stays with [CanvasPresenter].
 */
internal class SceneFrameRenderer(
    width: Int = 640,
    height: Int = 480,
    private val backgroundArgb: Int = 0xFF000000.toInt(),
) {
    val renderer: SoftwareRenderer = SoftwareRenderer(width, height)

    private var lastRenderedTimestamp: Long? = null

    /**
     * Renders [frame] when it is newer than the last rendered one.
     * Returns true when the framebuffer changed.
     */
    fun render(frame: SceneFrame?, cache: BitmapCache): Boolean {
        if (frame == null) return false
        if (frame.timestampNanos == lastRenderedTimestamp) return false
        renderer.clear(backgroundArgb)
        renderer.renderScene(frame.toSpriteSnapshots(cache))
        lastRenderedTimestamp = frame.timestampNanos
        return true
    }

    /** Forces the next [render] to redraw even an unchanged frame. */
    fun invalidate() {
        lastRenderedTimestamp = null
    }
}
