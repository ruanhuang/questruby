package io.github.ruanhuang.questruby

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import java.io.File

/**
 * Playback backend for [AudioPlayerController]. One voice per kind
 * for bgm/bgs/me (a new play replaces the old); se voices stack.
 * Volume is 0..1, pitch is the RGSS percent (50..150).
 */
internal interface AudioBackend {
    fun start(
        kind: String,
        file: File,
        volume: Float,
        pitch: Int,
        loop: Boolean,
        posMs: Long,
    ): Boolean

    fun stop(kind: String)
    fun setVolume(kind: String, volume: Float)

    /** Per-frame hook (Ogg loop-point seeks); default no-op. */
    fun tick() {}
    fun positionMs(kind: String): Long
    fun release()
}

/**
 * Consumes ordered [AudioCommand]s (docs/AUDIO-BRIDGE.md): bgm/bgs
 * loop, me/se play once, volume maps linearly from RGSS 0..100,
 * fades ramp linearly to silence then stop. Fade progress is driven
 * by [tick] from the host frame loop, so no extra thread is needed
 * and the ramp is unit-testable with a fake backend and clock.
 * A play whose file cannot be resolved starts nothing and is
 * remembered in [lastMissingFilename]; other commands still apply.
 */
internal class AudioPlayerController(
    private val backend: AudioBackend,
    private val fileResolver: (AudioCommand) -> File?,
) {
    private data class Fade(
        val startVolume: Float,
        val startMs: Long,
        val durationMs: Long,
    )

    private val volumes = mutableMapOf<String, Float>()
    private val fades = mutableMapOf<String, Fade>()

    var lastMissingFilename: String? = null
        private set

    fun apply(commands: List<AudioCommand>, nowMs: Long) {
        for (command in commands) {
            when (command.action) {
                "play" -> play(command)
                "stop" -> stop(command.kind)
                "fade" -> fade(command.kind, command.value, nowMs)
            }
        }
    }

    private fun play(command: AudioCommand) {
        val file = fileResolver(command)
        if (file == null) {
            lastMissingFilename = command.filename
            return
        }
        val volume = command.volume / 100f
        val loop = command.kind == "bgm" || command.kind == "bgs"
        if (backend.start(
                command.kind, file, volume, command.pitch, loop,
                command.value,
            )
        ) {
            volumes[command.kind] = volume
            fades.remove(command.kind)
        }
    }

    private fun stop(kind: String) {
        backend.stop(kind)
        volumes.remove(kind)
        fades.remove(kind)
    }

    private fun fade(kind: String, durationMs: Long, nowMs: Long) {
        val volume = volumes[kind] ?: return
        if (durationMs <= 0L) {
            stop(kind)
            return
        }
        fades[kind] = Fade(volume, nowMs, durationMs)
    }

    /** Advances fades and loop points; call once per host frame. */
    fun tick(nowMs: Long) {
        backend.tick()
        for ((kind, fade) in fades.toMap()) {
            val fraction = (nowMs - fade.startMs).toFloat() /
                fade.durationMs.toFloat()
            if (fraction >= 1f) {
                stop(kind)
            } else if (fraction > 0f) {
                val volume = fade.startVolume * (1f - fraction)
                backend.setVolume(kind, volume)
                volumes[kind] = volume
            }
        }
    }

    /** Current position of [kind] for RGSS `Audio.bgm_pos`/`bgs_pos`. */
    fun positionMs(kind: String): Long = backend.positionMs(kind)

    /** Current BGM position for RGSS `Audio.bgm_pos`; 0 if idle. */
    fun bgmPositionMs(): Long = positionMs("bgm")

    fun release() {
        backend.release()
        volumes.clear()
        fades.clear()
    }
}

/**
 * Resolves a play command under [gameRoot] via
 * [audioCandidatePaths], matching each path component
 * case-insensitively (games authored on Windows often differ in
 * case from the files shipped). Exact-case matches win within a
 * directory. Returns null when no candidate exists as a file.
 */
internal fun resolveAudioFile(
    roots: List<File>,
    command: AudioCommand,
): File? {
    for (root in roots) {
        resolveAudioFileIn(root, command)?.let { return it }
    }
    return null
}

internal fun resolveAudioFile(
    gameRoot: File,
    command: AudioCommand,
): File? = resolveAudioFileIn(gameRoot, command)

private fun resolveAudioFileIn(
    gameRoot: File,
    command: AudioCommand,
): File? {
    for (candidate in audioCandidatePaths(command)) {
        var current = gameRoot
        var found = true
        for (part in candidate.split('/')) {
            val children = current.listFiles()
            if (children == null) {
                found = false
                break
            }
            current = children.firstOrNull { it.name == part }
                ?: children.firstOrNull {
                    it.name.equals(part, ignoreCase = true)
                }
                ?: run {
                    found = false
                    current
                }
            if (!found) break
        }
        if (found && current.isFile) return current
    }
    return null
}

/**
 * [AudioBackend] on Android [MediaPlayer] (platform decoder, no
 * bundled component): Ogg/MP3/WAV/MIDI as the device supports.
 * Pitch uses [PlaybackParams] speed, which also shifts tempo; that
 * is provisional until a resampling decoder slice. SE voices are
 * capped so a script spamming effects cannot exhaust players.
 */
internal class MediaPlayerAudioBackend : AudioBackend {
    private val players = mutableMapOf<String, MediaPlayer>()
    private val sePlayers = mutableListOf<MediaPlayer>()
    private val loopPoints = mutableMapOf<String, OggLoopPoints>()

    override fun start(
        kind: String,
        file: File,
        volume: Float,
        pitch: Int,
        loop: Boolean,
        posMs: Long,
    ): Boolean {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            player.setDataSource(file.absolutePath)
            // With Ogg LOOPSTART/LOOPLENGTH tags the loop range is
            // inside the file, so whole-file looping stays off and
            // tick()/completion seek back to the loop start.
            val points = if (loop) readOggLoopPoints(file) else null
            player.isLooping = loop && points == null
            player.setVolume(volume, volume)
            player.prepare()
            if (posMs > 0L) {
                player.seekTo(posMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            if (pitch != 100) {
                try {
                    player.playbackParams =
                        PlaybackParams().setSpeed(pitch / 100f)
                } catch (e: RuntimeException) {
                    // Some decoders reject speed changes; play at 100%.
                }
            }
            if (kind == "se") {
                while (sePlayers.size >= MAX_SE_VOICES) {
                    releasePlayer(sePlayers.removeAt(0))
                }
                sePlayers.add(player)
                player.setOnCompletionListener {
                    sePlayers.remove(it)
                    releasePlayer(it)
                }
            } else {
                players.remove(kind)?.let { releasePlayer(it) }
                players[kind] = player
                if (points != null) {
                    loopPoints[kind] = points
                } else {
                    loopPoints.remove(kind)
                }
                if (!loop || points != null) {
                    player.setOnCompletionListener {
                        if (points != null && players[kind] === it) {
                            try {
                                it.seekTo(points.startMs.toInt())
                                it.start()
                            } catch (e: IllegalStateException) {
                                players.remove(kind)
                                loopPoints.remove(kind)
                                releasePlayer(it)
                            }
                        } else {
                            if (players[kind] === it) {
                                players.remove(kind)
                            }
                            releasePlayer(it)
                        }
                    }
                }
            }
            player.start()
            true
        } catch (e: Exception) {
            if (players[kind] === player) {
                players.remove(kind)
                loopPoints.remove(kind)
            }
            releasePlayer(player)
            false
        }
    }

    override fun stop(kind: String) {
        if (kind == "se") {
            sePlayers.forEach { releasePlayer(it) }
            sePlayers.clear()
        } else {
            players.remove(kind)?.let { releasePlayer(it) }
            loopPoints.remove(kind)
        }
    }

    override fun tick() {
        for ((kind, points) in loopPoints.toMap()) {
            val player = players[kind] ?: continue
            try {
                if (player.isPlaying &&
                    player.currentPosition.toLong() >= points.endMs
                ) {
                    player.seekTo(points.startMs.toInt())
                }
            } catch (e: IllegalStateException) {
                // Player finished between frames; completion or the
                // next command settles it.
            }
        }
    }

    override fun setVolume(kind: String, volume: Float) {
        try {
            if (kind == "se") {
                sePlayers.forEach { it.setVolume(volume, volume) }
            } else {
                players[kind]?.setVolume(volume, volume)
            }
        } catch (e: IllegalStateException) {
            // Player finished between tick and apply; nothing to fade.
        }
    }

    override fun positionMs(kind: String): Long = try {
        players[kind]?.currentPosition?.toLong() ?: 0L
    } catch (e: IllegalStateException) {
        0L
    }

    override fun release() {
        players.values.forEach { releasePlayer(it) }
        players.clear()
        loopPoints.clear()
        sePlayers.forEach { releasePlayer(it) }
        sePlayers.clear()
    }

    private fun releasePlayer(player: MediaPlayer) {
        try {
            player.stop()
        } catch (e: IllegalStateException) {
            // Not started or already stopped; release still applies.
        }
        player.release()
    }

    private companion object {
        const val MAX_SE_VOICES = 16
    }
}

/**
 * One host-frame audio pass: drain queued commands into the
 * controller in order, then advance fades. The view's presenter
 * loop calls [pump] every frame; keeping it separate from the view
 * makes the drain+tick ordering unit-testable.
 */
internal class AudioPump(
    private val controller: AudioPlayerController,
    private val drain: () -> List<AudioCommand>,
) {
    fun pump(nowMs: Long) {
        controller.apply(drain(), nowMs)
        controller.tick(nowMs)
    }
}
