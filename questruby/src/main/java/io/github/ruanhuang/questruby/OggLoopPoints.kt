package io.github.ruanhuang.questruby

import java.io.File

/**
 * Loop range inside an Ogg Vorbis file, in milliseconds. VX/VX Ace
 * BGM/BGS files carry `LOOPSTART`/`LOOPLENGTH` Vorbis comments in
 * samples: playback starts at the top, and at start+length jumps
 * back to start instead of replaying the intro (public convention,
 * see docs/AUDIO-BRIDGE.md). XP does not use these tags.
 */
internal data class OggLoopPoints(val startMs: Long, val endMs: Long)

private fun signature(first: Int): ByteArray =
    byteArrayOf(first.toByte()) + "vorbis".toByteArray(Charsets.US_ASCII)

private fun indexOf(bytes: ByteArray, needle: ByteArray): Int {
    if (needle.isEmpty() || bytes.size < needle.size) return -1
    outer@ for (i in 0..bytes.size - needle.size) {
        for (j in needle.indices) {
            if (bytes[i + j] != needle[j]) continue@outer
        }
        return i
    }
    return -1
}

private fun leInt(bytes: ByteArray, offset: Int): Int? {
    if (offset < 0 || offset + 4 > bytes.size) return null
    return (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}

/**
 * Parses the Vorbis identification + comment headers in [bytes]
 * (the head of an .ogg file is enough). Returns null when the
 * headers or either tag are missing or invalid, so callers fall
 * back to whole-file looping.
 */
internal fun parseOggLoopPoints(bytes: ByteArray): OggLoopPoints? {
    val idAt = indexOf(bytes, signature(1))
    if (idAt < 0) return null
    // Id header: signature(7) version(4) channels(1) sample rate(4).
    val sampleRate = leInt(bytes, idAt + 12) ?: return null
    if (sampleRate <= 0) return null
    val commentAt = indexOf(bytes, signature(3))
    if (commentAt < 0) return null
    var pos = commentAt + 7
    val vendorLength = leInt(bytes, pos) ?: return null
    if (vendorLength < 0) return null
    pos += 4 + vendorLength
    val count = leInt(bytes, pos) ?: return null
    if (count < 0 || count > 1024) return null
    pos += 4
    var loopStart: Long? = null
    var loopLength: Long? = null
    repeat(count) {
        val length = leInt(bytes, pos) ?: return null
        if (length < 0) return null
        pos += 4
        if (pos + length > bytes.size) return null
        val entry = String(bytes, pos, length, Charsets.UTF_8)
        pos += length
        val eq = entry.indexOf('=')
        if (eq > 0) {
            val key = entry.substring(0, eq).trim().uppercase()
            val value = entry.substring(eq + 1).trim().toLongOrNull()
            if (key == "LOOPSTART") loopStart = value
            if (key == "LOOPLENGTH") loopLength = value
        }
    }
    val start = loopStart ?: return null
    val length = loopLength ?: return null
    if (start < 0L || length <= 0L) return null
    val startMs = start * 1000L / sampleRate
    val endMs = (start + length) * 1000L / sampleRate
    if (endMs <= startMs) return null
    return OggLoopPoints(startMs, endMs)
}

/** Reads the head of an .ogg [file] and parses its loop points. */
internal fun readOggLoopPoints(file: File): OggLoopPoints? {
    if (!file.name.endsWith(".ogg", ignoreCase = true)) return null
    return try {
        val head = ByteArray(262144)
        val read = file.inputStream().use { it.read(head) }
        if (read <= 0) null else parseOggLoopPoints(head.copyOf(read))
    } catch (e: Exception) {
        null
    }
}
