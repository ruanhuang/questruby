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

    val sceneHolder: SceneSnapshotHolder = SceneSnapshotHolder()

    val bitmapCache: BitmapCache = BitmapCache()

    val audioQueue: AudioCommandQueue = AudioCommandQueue()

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
     * Publishes one scene frame from the Ruby thread. [flatCsv] is the
     * shim's snapshot rows flattened and comma-joined (16 integers per
     * row, docs/SCENE-SNAPSHOT.md; a provisional text encoding so the
     * JNI layer needs no new CRuby array exports). Returns a
     * comma-joined list of bitmap ids whose pixels the host does not
     * yet hold at the row's version, empty when nothing is needed or
     * the payload is malformed.
     */
    @JvmStatic
    @JvmName("publishScene")
    fun publishScene(flatCsv: String): String {
        val rows = parseSceneRows(flatCsv) ?: return ""
        sceneHolder.publish(SceneFrame(rows, System.nanoTime()))
        bitmapCache.retainOnly(rows)
        return rows
            .filter { bitmapCache.needsFetch(it.bitmapId, it.bitmapVersion) }
            .map { it.bitmapId }
            .distinct()
            .joinToString(",")
    }

    /**
     * Stores fetched bitmap pixels. [rgbaCsv] is width*height*4
     * comma-joined channel values in row order, as produced by the
     * shim's `rgba_rows`. Returns false on any malformed payload.
     */
    @JvmStatic
    @JvmName("publishBitmap")
    fun publishBitmap(
        id: Long,
        version: Long,
        width: Int,
        height: Int,
        rgbaCsv: String,
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        val values = parseCsvInts(rgbaCsv) ?: return false
        if (values.size != width * height * 4) return false
        if (values.any { it !in 0..255 }) return false
        bitmapCache.put(id, BitmapPixels(version, width, height, values))
        return true
    }

    /**
     * Queues RGSS Audio commands from the Ruby thread
     * (docs/AUDIO-BRIDGE.md). Returns false, queueing nothing, on
     * any malformed payload.
     */
    @JvmStatic
    @JvmName("publishAudio")
    fun publishAudio(payload: String): Boolean {
        val commands = parseAudioCommands(payload) ?: return false
        audioQueue.addAll(commands)
        return true
    }

    /** Ordered Audio commands for the player; clears the queue. */
    fun drainAudioCommands(): List<AudioCommand> = audioQueue.drain()

    /**
     * Player registered by the embedding app (it owns the game root
     * and frame loop that drains commands and ticks fades). Null
     * until then, so position queries fall back to the shim's
     * stored start position.
     */
    @Volatile
    var audioPlayer: AudioPlayerController? = null

    /**
     * Live position of [kind] ("bgm"/"bgs") for RGSS
     * `Audio.bgm_pos`/`bgs_pos`; -1 when no player is registered.
     */
    @JvmStatic
    @JvmName("audioPositionMs")
    fun audioPositionMs(kind: String): Long =
        audioPlayer?.positionMs(kind) ?: -1L

    /** Renderer sprites for the latest published frame, if any. */
    fun latestSceneSprites(): List<SpriteSnapshot> =
        sceneHolder.latest()?.toSpriteSnapshots(bitmapCache) ?: emptyList()

    private fun parseSceneRows(flatCsv: String): List<SceneRow>? {
        if (flatCsv.isEmpty()) return emptyList()
        val values = flatCsv.split(',').map {
            it.toLongOrNull() ?: return null
        }
        if (values.size % SceneRow.FIELD_COUNT != 0) return null
        return values.chunked(SceneRow.FIELD_COUNT).map { chunk ->
            SceneRow.fromLongs(chunk.toLongArray()) ?: return null
        }
    }

    private fun parseCsvInts(csv: String): IntArray? {
        if (csv.isEmpty()) return IntArray(0)
        val parts = csv.split(',')
        val out = IntArray(parts.size)
        for ((index, part) in parts.withIndex()) {
            out[index] = part.toIntOrNull() ?: return null
        }
        return out
    }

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
