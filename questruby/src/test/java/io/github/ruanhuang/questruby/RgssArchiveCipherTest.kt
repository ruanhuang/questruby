package io.github.ruanhuang.questruby

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RgssArchiveCipherTest {

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun advancesKeyBySevenPlusThreeWrappingAt32Bits() {
        assertEquals(10L, RgssArchiveCipher.advance(1L))
        assertEquals(3L, RgssArchiveCipher.advance(0L))
        assertEquals(
            (0xFFFF_FFFFL * 7 + 3) and 0xFFFF_FFFFL,
            RgssArchiveCipher.advance(0xFFFF_FFFFL),
        )
    }

    @Test
    fun zeroContentRevealsKeyWordsLittleEndian() {
        // Key 1, then advance(1) = 10: words 01 00 00 00, 0a 00 00 00.
        val out = RgssArchiveCipher.transform(ByteArray(8), 1L)!!
        assertEquals("010000000a000000", hex(out))
    }

    @Test
    fun matchesSyntheticVectorFromOlderStartKey() {
        val plain = "Hello, QuestRuby!".toByteArray(Charsets.US_ASCII)
        val out = RgssArchiveCipher.transform(
            plain, RgssArchiveCipher.OLDER_START_KEY,
        )!!
        assertEquals("b6afc1b29aa0e047c3bf30ebaf8fb823cf", hex(out))
    }

    @Test
    fun roundTripsEveryLengthAcrossKeyGroups() {
        for (size in 0..17) {
            val plain = ByteArray(size) { (it * 37 + 11).toByte() }
            val encrypted = RgssArchiveCipher.transform(plain, 0x1234_5678L)!!
            val decrypted =
                RgssArchiveCipher.transform(encrypted, 0x1234_5678L)!!
            assertArrayEquals("size $size", plain, decrypted)
        }
    }

    @Test
    fun doesNotMutateInputAndRejectsOutOfRangeKeys() {
        val input = byteArrayOf(1, 2, 3, 4, 5)
        RgssArchiveCipher.transform(input, 42L)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), input)
        assertNull(RgssArchiveCipher.transform(input, -1L))
        assertNull(RgssArchiveCipher.transform(input, 0x1_0000_0000L))
    }
}
