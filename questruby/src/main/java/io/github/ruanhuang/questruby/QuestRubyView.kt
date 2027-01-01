package io.github.ruanhuang.questruby

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.io.File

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

    /**
     * Game folder whose Audio/ tree the player resolves against.
     * Setting it enables BGM/BGS/ME/SE playback while the surface
     * is alive; the player is released when the surface is
     * destroyed and recreated on the next surface, so rotation
     * cannot leak players. Null (default) keeps audio queued only.
     */
    var gameRoot: File? = null
        set(value) {
            field = value
            releaseAudioPlayer()
            if (value != null && isPresenting) ensureAudioPlayer()
        }

    /**
     * User-supplied RTP folders searched (in order) after [gameRoot]
     * for audio files the game folder does not contain. Set the same
     * list on [QuestRubyEngine.start] for bitmap/script lookup.
     */
    var rtpRoots: List<File> = emptyList()
        set(value) {
            field = value
            releaseAudioPlayer()
            if (gameRoot != null && isPresenting) ensureAudioPlayer()
        }

    private var audioController: AudioPlayerController? = null

    // Written from the UI thread (gameRoot/surface callbacks),
    // read on the presenter thread each frame.
    @Volatile
    private var audioPump: AudioPump? = null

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

    // Shim button codes currently held via hardware keys.
    private val heldKeyCodes = mutableSetOf<Int>()

    init {
        sceneRenderer.renderer.clear(Color.BLACK)
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val code = buttonCodeForKeyCode(keyCode)
            ?: return super.onKeyDown(keyCode, event)
        if (heldKeyCodes.add(code)) publishHeldKeys()
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        val code = buttonCodeForKeyCode(keyCode)
            ?: return super.onKeyUp(keyCode, event)
        if (heldKeyCodes.remove(code)) publishHeldKeys()
        return true
    }

    override fun onFocusChanged(
        gainFocus: Boolean,
        direction: Int,
        previouslyFocusedRect: android.graphics.Rect?,
    ) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) releaseHeldKeys()
    }

    private fun publishHeldKeys() {
        QuestRubyInput.publishMask(
            heldKeyCodes.fold(0) { mask, code -> mask or (1 shl code) }
        )
    }

    private fun releaseHeldKeys() {
        if (heldKeyCodes.isNotEmpty()) {
            heldKeyCodes.clear()
            publishHeldKeys()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        ensureAudioPlayer()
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
        releaseHeldKeys()
        presenterLoop.stop()
        releaseAudioPlayer()
        canvasPresenter.release()
        presentedOnce = false
    }

    private fun ensureAudioPlayer() {
        val root = gameRoot ?: return
        if (audioController != null) return
        val controller = AudioPlayerController(
            MediaPlayerAudioBackend(),
        ) { command -> resolveAudioFile(listOf(root) + rtpRoots, command) }
        audioController = controller
        audioPump = AudioPump(controller) {
            HostBridge.drainAudioCommands()
        }
        HostBridge.audioPlayer = controller
    }

    private fun releaseAudioPlayer() {
        audioPump = null
        audioController?.let { controller ->
            if (HostBridge.audioPlayer === controller) {
                HostBridge.audioPlayer = null
            }
            controller.release()
        }
        audioController = null
    }

    /**
     * One presenter pass. Returns true when pixels were presented.
     * Skips the surface lock entirely when the scene is unchanged
     * and this surface already shows it.
     */
    private fun presentOnce(): Boolean {
        audioPump?.pump(System.currentTimeMillis())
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
