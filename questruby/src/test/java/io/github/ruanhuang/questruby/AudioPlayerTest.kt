package io.github.ruanhuang.questruby

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioPlayerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private class FakeBackend : AudioBackend {
        val starts = mutableListOf<String>()
        val stops = mutableListOf<String>()
        val volumes = mutableListOf<Pair<String, Float>>()
        var position = 0L
        var ticks = 0

        override fun start(
            kind: String,
            file: File,
            volume: Float,
            pitch: Int,
            loop: Boolean,
            posMs: Long,
        ): Boolean {
            starts.add("$kind:${file.name}:$volume:$pitch:$loop:$posMs")
            return true
        }

        override fun stop(kind: String) {
            stops.add(kind)
        }

        override fun setVolume(kind: String, volume: Float) {
            volumes.add(kind to volume)
        }

        override fun tick() {
            ticks++
        }

        override fun positionMs(kind: String): Long = position

        override fun release() {}
    }

    private fun controller(
        backend: FakeBackend,
        root: File,
    ): AudioPlayerController = AudioPlayerController(backend) { command ->
        resolveAudioFile(root, command)
    }

    private fun makeFile(path: String): File {
        val file = File(temp.root, path)
        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3))
        return file
    }

    @Test
    fun resolvesCaseInsensitivelyUnderKindFolder() {
        val file = makeFile("audio/bgm/theme.OGG")
        val resolved = resolveAudioFile(
            temp.root,
            AudioCommand("play", "bgm", "Theme", 100, 100, 0L),
        )
        assertEquals(file.absolutePath, resolved?.absolutePath)
        assertNull(
            resolveAudioFile(
                temp.root,
                AudioCommand("play", "bgm", "Missing", 100, 100, 0L),
            ),
        )
        assertNull(
            resolveAudioFile(
                temp.root,
                AudioCommand("play", "bgm", "../secret", 100, 100, 0L),
            ),
        )
    }

    @Test
    fun resolvesInRtpRootAfterGameRoot() {
        val game = File(temp.root, "game").apply { mkdirs() }
        val rtpFile = makeFile("rtp/Audio/BGM/Theme.ogg")
        val command = AudioCommand("play", "bgm", "Theme", 100, 100, 0L)
        assertEquals(
            rtpFile.absolutePath,
            resolveAudioFile(
                listOf(game, File(temp.root, "rtp")), command,
            )?.absolutePath,
        )
        val gameFile = makeFile("game/Audio/BGM/Theme.ogg")
        assertEquals(
            gameFile.absolutePath,
            resolveAudioFile(
                listOf(game, File(temp.root, "rtp")), command,
            )?.absolutePath,
        )
    }

    @Test
    fun playLoopsBgmOnlyAndMapsVolumePitchPos() {
        makeFile("Audio/BGM/Theme.ogg")
        makeFile("Audio/SE/hit.wav")
        val backend = FakeBackend()
        val player = controller(backend, temp.root)
        player.apply(
            listOf(
                AudioCommand("play", "bgm", "Theme", 80, 90, 123L),
                AudioCommand("play", "se", "hit", 50, 110, 0L),
            ),
            nowMs = 0L,
        )
        assertEquals(
            listOf(
                "bgm:Theme.ogg:0.8:90:true:123",
                "se:hit.wav:0.5:110:false:0",
            ),
            backend.starts,
        )
    }

    @Test
    fun missingFileStartsNothingButLaterCommandsApply() {
        makeFile("Audio/SE/hit.wav")
        val backend = FakeBackend()
        val player = controller(backend, temp.root)
        player.apply(
            listOf(
                AudioCommand("play", "bgm", "Nope", 100, 100, 0L),
                AudioCommand("play", "se", "hit", 100, 100, 0L),
            ),
            nowMs = 0L,
        )
        assertEquals("Nope", player.lastMissingFilename)
        assertEquals(1, backend.starts.size)
        assertTrue(backend.starts[0].startsWith("se:"))
    }

    @Test
    fun fadeRampsLinearlyThenStopsAndStopCancelsFade() {
        makeFile("Audio/BGM/Theme.ogg")
        makeFile("Audio/BGS/Rain.ogg")
        val backend = FakeBackend()
        val player = controller(backend, temp.root)
        player.apply(
            listOf(
                AudioCommand("play", "bgm", "Theme", 80, 100, 0L),
                AudioCommand("play", "bgs", "Rain", 100, 100, 0L),
                AudioCommand("fade", "bgm", "", 0, 100, 1000L),
                AudioCommand("fade", "bgs", "", 0, 100, 1000L),
            ),
            nowMs = 0L,
        )
        player.tick(500L)
        assertEquals(
            listOf("bgm" to 0.4f, "bgs" to 0.5f),
            backend.volumes,
        )
        player.apply(
            listOf(AudioCommand("stop", "bgs", "", 0, 100, 0L)),
            nowMs = 600L,
        )
        player.tick(1000L)
        assertEquals(listOf("bgs", "bgm"), backend.stops)
        // No further volume writes after both fades ended/cancelled.
        player.tick(2000L)
        assertEquals(2, backend.volumes.size)
    }

    @Test
    fun hostBridgePositionFallsBackUntilPlayerRegistered() {
        val backend = FakeBackend()
        backend.position = 777L
        HostBridge.audioPlayer = null
        assertEquals(-1L, HostBridge.audioPositionMs("bgm"))
        try {
            HostBridge.audioPlayer = controller(backend, temp.root)
            assertEquals(777L, HostBridge.audioPositionMs("bgs"))
        } finally {
            HostBridge.audioPlayer = null
        }
    }

    @Test
    fun pumpDrainsCommandsThenTicksFade() {
        makeFile("Audio/BGM/Theme.ogg")
        val backend = FakeBackend()
        val queue = AudioCommandQueue()
        queue.addAll(
            listOf(
                AudioCommand("play", "bgm", "Theme", 100, 100, 0L),
                AudioCommand("fade", "bgm", "", 0, 100, 1000L),
            ),
        )
        val pump = AudioPump(controller(backend, temp.root)) {
            queue.drain()
        }
        pump.pump(0L)
        assertEquals(1, backend.starts.size)
        pump.pump(500L)
        assertEquals(listOf("bgm" to 0.5f), backend.volumes)
        assertTrue(queue.drain().isEmpty())
    }

    private fun oggHead(
        sampleRate: Int,
        comments: List<String>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun le(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }
        out.write(1)
        out.write("vorbis".toByteArray(Charsets.US_ASCII))
        le(0) // version
        out.write(2) // channels
        le(sampleRate)
        le(0); le(0); le(0) // bitrates
        out.write(0) // block sizes
        out.write(1) // framing
        out.write(3)
        out.write("vorbis".toByteArray(Charsets.US_ASCII))
        val vendor = "questruby-test".toByteArray(Charsets.UTF_8)
        le(vendor.size)
        out.write(vendor)
        le(comments.size)
        for (comment in comments) {
            val bytes = comment.toByteArray(Charsets.UTF_8)
            le(bytes.size)
            out.write(bytes)
        }
        out.write(1) // framing
        return out.toByteArray()
    }

    @Test
    fun parsesOggLoopPointsFromVorbisComments() {
        val points = parseOggLoopPoints(
            oggHead(
                44100,
                listOf("TITLE=Theme", "LOOPSTART=44100", "LOOPLENGTH=88200"),
            ),
        )
        assertEquals(OggLoopPoints(1000L, 3000L), points)
        assertEquals(
            OggLoopPoints(500L, 1500L),
            parseOggLoopPoints(
                oggHead(48000, listOf("loopstart=24000", "LoopLength=48000")),
            ),
        )
    }

    @Test
    fun oggLoopPointsMissingOrInvalidFallBackToNull() {
        assertNull(parseOggLoopPoints(oggHead(44100, listOf("TITLE=x"))))
        assertNull(
            parseOggLoopPoints(oggHead(44100, listOf("LOOPSTART=100"))),
        )
        assertNull(
            parseOggLoopPoints(
                oggHead(44100, listOf("LOOPSTART=-1", "LOOPLENGTH=100")),
            ),
        )
        assertNull(
            parseOggLoopPoints(
                oggHead(44100, listOf("LOOPSTART=100", "LOOPLENGTH=0")),
            ),
        )
        assertNull(parseOggLoopPoints(byteArrayOf(1, 2, 3)))
        assertNull(parseOggLoopPoints(ByteArray(0)))
    }

    @Test
    fun controllerTickAdvancesBackendLoopPoints() {
        val backend = FakeBackend()
        val player = controller(backend, temp.root)
        player.tick(16L)
        player.tick(32L)
        assertEquals(2, backend.ticks)
    }

    @Test
    fun bgmPositionComesFromBackend() {
        val backend = FakeBackend()
        backend.position = 4321L
        val player = controller(backend, temp.root)
        assertEquals(4321L, player.bgmPositionMs())
    }
}
