package io.github.ruanhuang.questruby

/**
 * One RGSS Audio command for the host player (docs/AUDIO-BRIDGE.md).
 * [action] is "play", "stop" or "fade"; [kind] is "bgm", "bgs", "me"
 * or "se". For play, [value] is the start position; for fade it is
 * the fade time in milliseconds; stop carries zeroes. Playback
 * itself (decoding, looping, mixing) is the next slice: this queue
 * is the exact, ordered hand-off the player will consume.
 */
internal data class AudioCommand(
    val action: String,
    val kind: String,
    val filename: String,
    val volume: Int,
    val pitch: Int,
    val value: Long,
)

/** Thread-safe FIFO: Ruby thread appends, player thread drains. */
internal class AudioCommandQueue {
    private val commands = ArrayDeque<AudioCommand>()

    @Synchronized
    fun addAll(newCommands: List<AudioCommand>) {
        commands.addAll(newCommands)
    }

    @Synchronized
    fun drain(): List<AudioCommand> {
        val out = commands.toList()
        commands.clear()
        return out
    }

    @Synchronized
    fun clear() {
        commands.clear()
    }
}

/**
 * Parses the shim's provisional text encoding: commands joined by
 * ';', each `action,kind,volume,pitch,value,filenameHex` with the
 * filename as UTF-8 hex so commas and newlines in names survive.
 * Returns null on any malformed command (nothing is queued then).
 */
internal fun parseAudioCommands(payload: String): List<AudioCommand>? {
    if (payload.isEmpty()) return emptyList()
    val actions = setOf("play", "stop", "fade")
    val kinds = setOf("bgm", "bgs", "me", "se")
    return payload.split(';').map { part ->
        val fields = part.split(',')
        if (fields.size != 6) return null
        val action = fields[0]
        val kind = fields[1]
        if (action !in actions || kind !in kinds) return null
        val volume = fields[2].toIntOrNull() ?: return null
        val pitch = fields[3].toIntOrNull() ?: return null
        val value = fields[4].toLongOrNull() ?: return null
        if (volume !in 0..100 || pitch !in 50..150 || value < 0) return null
        val hex = fields[5]
        if (hex.length % 2 != 0) return null
        val bytes = ByteArray(hex.length / 2)
        for (i in bytes.indices) {
            val hi = Character.digit(hex[2 * i], 16)
            val lo = Character.digit(hex[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        AudioCommand(action, kind, String(bytes, Charsets.UTF_8),
            volume, pitch, value)
    }
}

/**
 * Candidate game-relative paths for one play command, in probe
 * order. RGSS names usually carry no folder or extension: BGM
 * "Theme" means Audio/BGM/Theme.* in the game folder. A name that
 * already contains a folder is used as given (still extension-probed
 * when it has none). Absolute paths and ".." escapes are rejected
 * (empty list) so a game cannot reach outside its own folder; the
 * player probes these case-insensitively under the game root.
 */
internal fun audioCandidatePaths(command: AudioCommand): List<String> {
    if (command.action != "play") return emptyList()
    val name = command.filename.replace('\\', '/').trim()
    if (name.isEmpty() || name.startsWith("/") ||
        name.split('/').any { it == ".." }
    ) {
        return emptyList()
    }
    val base = if (name.contains('/')) {
        name
    } else {
        "Audio/${command.kind.uppercase()}/$name"
    }
    val leaf = base.substringAfterLast('/')
    if (leaf.contains('.')) return listOf(base)
    val extensions = listOf("ogg", "mp3", "wav", "mid", "midi", "wma")
    return extensions.map { "$base.$it" }
}
