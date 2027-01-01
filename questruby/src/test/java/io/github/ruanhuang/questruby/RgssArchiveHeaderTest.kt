package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RgssArchiveHeaderTest {

    private fun header(engine: Int): ByteArray =
        byteArrayOf(
            'R'.code.toByte(), 'G'.code.toByte(), 'S'.code.toByte(),
            'S'.code.toByte(), 'A'.code.toByte(), 'D'.code.toByte(), 0,
            engine.toByte(),
        )

    @Test
    fun parsesOlderLayout() {
        assertEquals(
            RgssArchiveHeader(vxAceLayout = false),
            RgssArchiveHeader.parse(header(1)),
        )
    }

    @Test
    fun parsesVxAceLayout() {
        assertEquals(
            RgssArchiveHeader(vxAceLayout = true),
            RgssArchiveHeader.parse(header(3) + byteArrayOf(1, 2, 3, 4)),
        )
    }

    @Test
    fun rejectsUnknownEngineByte() {
        assertNull(RgssArchiveHeader.parse(header(2)))
    }

    @Test
    fun rejectsBadMagicAndShortInput() {
        val bad = header(3)
        bad[0] = 'X'.code.toByte()
        assertNull(RgssArchiveHeader.parse(bad))
        assertNull(RgssArchiveHeader.parse(header(3).copyOf(7)))
        assertNull(RgssArchiveHeader.parse(ByteArray(0)))
    }
}
