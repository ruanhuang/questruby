package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioBridgeTest {

    @Test
    fun parsesPlayFadeStopInOrder() {
        // "a,b" as UTF-8 hex is 612c62.
        val parsed = parseAudioCommands(
            "play,bgm,80,90,123,612c62;fade,bgm,0,100,500,;" +
                "stop,bgs,0,100,0,",
        )
        assertEquals(
            listOf(
                AudioCommand("play", "bgm", "a,b", 80, 90, 123L),
                AudioCommand("fade", "bgm", "", 0, 100, 500L),
                AudioCommand("stop", "bgs", "", 0, 100, 0L),
            ),
            parsed,
        )
    }

    @Test
    fun rejectsMalformedPayloads() {
        assertNull(parseAudioCommands("play,bgm,80,90,0"))
        assertNull(parseAudioCommands("jump,bgm,80,90,0,"))
        assertNull(parseAudioCommands("play,xyz,80,90,0,"))
        assertNull(parseAudioCommands("play,bgm,101,90,0,"))
        assertNull(parseAudioCommands("play,bgm,80,49,0,"))
        assertNull(parseAudioCommands("fade,bgm,0,100,-1,"))
        assertNull(parseAudioCommands("play,bgm,80,90,0,612"))
        assertNull(parseAudioCommands("play,bgm,80,90,0,zz"))
        assertTrue(parseAudioCommands("").isNullOrEmpty())
    }

    @Test
    fun queueDrainsInOrderAndClears() {
        val queue = AudioCommandQueue()
        val command = AudioCommand("play", "se", "hit", 70, 110, 0L)
        queue.addAll(listOf(command))
        assertEquals(listOf(command), queue.drain())
        assertTrue(queue.drain().isEmpty())
    }

    @Test
    fun candidatePathsProbeKindFolderAndExtensions() {
        assertEquals(
            listOf(
                "Audio/BGM/Theme.ogg", "Audio/BGM/Theme.mp3",
                "Audio/BGM/Theme.wav", "Audio/BGM/Theme.mid",
                "Audio/BGM/Theme.midi", "Audio/BGM/Theme.wma",
            ),
            audioCandidatePaths(
                AudioCommand("play", "bgm", "Theme", 100, 100, 0L),
            ),
        )
        assertEquals(
            listOf("Audio/SE/hit.wav"),
            audioCandidatePaths(
                AudioCommand("play", "se", "hit.wav", 100, 100, 0L),
            ),
        )
        assertEquals(
            listOf("Custom/song.ogg"),
            audioCandidatePaths(
                AudioCommand("play", "me", "Custom\\song.ogg", 100, 100, 0L),
            ),
        )
        assertTrue(
            audioCandidatePaths(
                AudioCommand("play", "bgm", "../secret", 100, 100, 0L),
            ).isEmpty(),
        )
        assertTrue(
            audioCandidatePaths(
                AudioCommand("stop", "bgm", "Theme", 0, 100, 0L),
            ).isEmpty(),
        )
    }
}
