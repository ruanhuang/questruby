package io.github.ruanhuang.questruby

/**
 * Single host-side entry point the JNI layer will call through
 * reflection (same pattern as BitmapBridge): the Ruby thread reads
 * the latest input mask and waits for frame pacing here, while the
 * embedding app publishes input snapshots and surface state from its
 * UI thread. Keeping one object means native code needs exactly two
 * static method lookups, and failure to find them leaves the shim's
 * idle/no-pump behaviour intact.
 */
internal object HostBridge {

    val inputHolder: InputSnapshotHolder = InputSnapshotHolder()

    val framePump: FramePump = FramePump(
        clockNanos = { System.nanoTime() },
        sleeper = { waitNanos ->
            Thread.sleep(waitNanos / 1_000_000L, (waitNanos % 1_000_000L).toInt())
        },
    )

    /** Latest held-button mask for `QuestRuby.input_source`; 0 = idle. */
    @JvmStatic
    @JvmName("latestInputMask")
    fun latestInputMask(): Int = inputHolder.latestMask()

    /**
     * Blocks the Ruby thread until the next frame deadline at
     * [frameRate]; returns the frame timestamp in nanoseconds.
     * Interrupt restores the interrupt flag and returns immediately
     * so shutdown is never stuck in pacing.
     */
    @JvmStatic
    @JvmName("awaitFrame")
    fun awaitFrame(frameRate: Int): Long = try {
        framePump.awaitFrame(frameRate)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        System.nanoTime()
    }
}
