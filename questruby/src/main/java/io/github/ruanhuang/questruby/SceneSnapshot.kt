package io.github.ruanhuang.questruby

import java.util.concurrent.atomic.AtomicReference

/**
 * Host side of the scene snapshot (docs/SCENE-SNAPSHOT.md). The Ruby
 * thread publishes one immutable [SceneFrame] per `Graphics.update`;
 * the presenter thread renders the latest frame and never calls
 * into Ruby. Bitmap pixels cross only when their version changes:
 * [BitmapCache] remembers id+version pairs already held.
 */

/** One visible sprite row, mirroring the shim's snapshot array. */
internal data class SceneRow(
    val z: Int,
    val order: Int,
    val x: Int,
    val y: Int,
    val srcX: Int,
    val srcY: Int,
    val srcWidth: Int,
    val srcHeight: Int,
    val opacity: Int,
    val clip: ClipRect,
    val bitmapId: Long,
    val bitmapVersion: Long,
    val bitmapWidth: Int,
    /** Destination size after Sprite zoom; defaults to source size. */
    val destWidth: Int = srcWidth,
    val destHeight: Int = srcHeight,
    /** Sprite mirror (horizontal flip). */
    val mirror: Boolean = false,
) {
    companion object {
        /** Shim row length; see QuestRuby.scene_snapshot. */
        const val FIELD_COUNT = 19

        /** Parses one shim row; null when malformed. */
        fun fromLongs(values: LongArray): SceneRow? {
            if (values.size != FIELD_COUNT) return null
            return SceneRow(
                z = values[0].toInt(),
                order = values[1].toInt(),
                x = values[2].toInt(),
                y = values[3].toInt(),
                srcX = values[4].toInt(),
                srcY = values[5].toInt(),
                srcWidth = values[6].toInt(),
                srcHeight = values[7].toInt(),
                opacity = values[8].toInt(),
                clip = ClipRect(
                    values[9].toInt(), values[10].toInt(),
                    values[11].toInt(), values[12].toInt(),
                ),
                bitmapId = values[13],
                bitmapVersion = values[14],
                bitmapWidth = values[15].toInt(),
                destWidth = values[16].toInt(),
                destHeight = values[17].toInt(),
                mirror = values[18] != 0L,
            )
        }
    }
}

/** Immutable scene at a monotonic timestamp; latest wins. */
internal data class SceneFrame(
    val rows: List<SceneRow>,
    val timestampNanos: Long,
)

/** Thread-safe latest-wins holder, same contract as input. */
internal class SceneSnapshotHolder {
    private val current = AtomicReference<SceneFrame?>(null)

    fun publish(frame: SceneFrame): Boolean {
        while (true) {
            val held = current.get()
            if (held != null && frame.timestampNanos < held.timestampNanos) {
                return false
            }
            if (current.compareAndSet(held, frame)) return true
        }
    }

    fun latest(): SceneFrame? = current.get()

    fun clear() {
        current.set(null)
    }
}

/** RGBA pixels for one bitmap id at one version. */
internal data class BitmapPixels(
    val version: Long,
    val width: Int,
    val height: Int,
    val rgba: IntArray,
)

/**
 * Bitmap pixels already fetched from Ruby, keyed by bitmap id.
 * Accessed from the Ruby thread (fetch decisions) and the presenter
 * thread (rendering), so all operations are synchronized.
 */
internal class BitmapCache {
    private val entries = HashMap<Long, BitmapPixels>()

    /** True when [id] at [version] is not already held. */
    @Synchronized
    fun needsFetch(id: Long, version: Long): Boolean =
        entries[id]?.version != version

    @Synchronized
    fun put(id: Long, pixels: BitmapPixels) {
        entries[id] = pixels
    }

    @Synchronized
    fun get(id: Long): BitmapPixels? = entries[id]

    /** Drops bitmaps no longer referenced by [rows]. */
    @Synchronized
    fun retainOnly(rows: List<SceneRow>) {
        val live = rows.mapTo(HashSet()) { it.bitmapId }
        entries.keys.retainAll(live)
    }
}

/**
 * Converts snapshot rows to renderer sprites, skipping rows whose
 * bitmap pixels have not been fetched yet.
 */
internal fun SceneFrame.toSpriteSnapshots(
    cache: BitmapCache,
): List<SpriteSnapshot> = rows.mapNotNull { row ->
    val pixels = cache.get(row.bitmapId) ?: return@mapNotNull null
    SpriteSnapshot(
        z = row.z,
        order = row.order,
        x = row.x,
        y = row.y,
        width = row.srcWidth,
        height = row.srcHeight,
        rgba = pixels.rgba,
        opacity = row.opacity,
        srcX = row.srcX,
        srcY = row.srcY,
        bitmapWidth = row.bitmapWidth,
        clip = row.clip,
        destWidth = row.destWidth,
        destHeight = row.destHeight,
        mirror = row.mirror,
    )
}
