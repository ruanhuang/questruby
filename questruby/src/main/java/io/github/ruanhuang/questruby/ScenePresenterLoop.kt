package io.github.ruanhuang.questruby

/**
 * Presenter thread loop (docs/SCENE-SNAPSHOT.md): repeatedly calls
 * [renderOnce] (typically SceneFrameRenderer.render + Canvas present
 * when it returns true) and sleeps [intervalNanos] between passes.
 * The loop never calls into Ruby; it only reads the latest published
 * scene. Start/stop are idempotent and stop joins the thread, so a
 * surface teardown cannot leak a drawing thread.
 */
internal class ScenePresenterLoop(
    private val renderOnce: () -> Boolean,
    private val intervalNanos: Long = 16_666_667L,
    private val sleeper: (Long) -> Unit = { nanos ->
        Thread.sleep(nanos / 1_000_000L, (nanos % 1_000_000L).toInt())
    },
) {
    @Volatile
    private var running: Boolean = false

    private var thread: Thread? = null

    val isRunning: Boolean
        get() = running

    @Synchronized
    fun start() {
        if (running) return
        running = true
        thread = Thread({
            while (running) {
                try {
                    renderOnce()
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                } catch (e: Exception) {
                    // A failed present must not kill the loop; the
                    // next frame retries with the latest scene.
                }
                try {
                    sleeper(intervalNanos)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }, "questruby-presenter").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop(joinTimeoutMillis: Long = 1_000L) {
        running = false
        val current = thread
        thread = null
        if (current != null && current !== Thread.currentThread()) {
            current.interrupt()
            current.join(joinTimeoutMillis)
        }
    }
}
