package io.github.ruanhuang.questruby

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator proof that a user-supplied .mid BGM plays through the
 * platform MediaPlayer backend (Android supported-formats lists
 * MIDI type 0/1 .mid). The fixture is a synthetic type-0 file
 * generated here: one two-second note. Audible output on a real
 * device is not claimed.
 */
@RunWith(AndroidJUnit4::class)
class AudioMidiInstrumentedTest {

    @Test
    fun midiBgmStartsAndAdvances() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "questruby-synthetic.mid")
        file.writeBytes(syntheticMidi())
        val backend = MediaPlayerAudioBackend()
        try {
            assertTrue(
                "MediaPlayer backend refused synthetic .mid",
                backend.start("bgm", file, 0.5f, 100, true, 0L),
            )
            val deadline = System.currentTimeMillis() + 3000L
            var advanced = false
            while (System.currentTimeMillis() < deadline) {
                if (backend.positionMs("bgm") > 0L) {
                    advanced = true
                    break
                }
                Thread.sleep(50L)
            }
            assertTrue("MIDI position never advanced", advanced)
        } finally {
            backend.stop("bgm")
            backend.release()
            file.delete()
        }
    }

    private fun syntheticMidi(): ByteArray {
        // MThd: format 0, one track, 480 ticks per quarter note.
        // MTrk: tempo 500000 us/quarter, note-on C4, 1920 ticks
        // (two seconds), note-off, end-of-track.
        val track = byteArrayOf(
            0x00, 0xFF.toByte(), 0x51, 0x03, 0x07, 0xA1.toByte(), 0x20,
            0x00, 0x90.toByte(), 0x3C, 0x64,
            0x8F.toByte(), 0x00, 0x80.toByte(), 0x3C, 0x40,
            0x00, 0xFF.toByte(), 0x2F, 0x00,
        )
        val header = byteArrayOf(
            'M'.code.toByte(), 'T'.code.toByte(),
            'h'.code.toByte(), 'd'.code.toByte(),
            0, 0, 0, 6, 0, 0, 0, 1, 0x01, 0xE0.toByte(),
            'M'.code.toByte(), 'T'.code.toByte(),
            'r'.code.toByte(), 'k'.code.toByte(),
            0, 0, 0, track.size.toByte(),
        )
        return header + track
    }
}
