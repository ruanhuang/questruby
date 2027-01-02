package io.github.ruanhuang.questruby

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RgssArchiveContentTest {

    @Test
    fun decryptsEntrySliceWithItsKey() {
        val plain = "Data\\Scripts.rxdata".toByteArray(Charsets.US_ASCII)
        val encrypted = RgssArchiveCipher.transform(plain, 0x0BAD_F00DL)!!
        val archive = byteArrayOf(9, 9, 9) + encrypted + byteArrayOf(7)
        val entry = RgssArchiveEntry(
            contentOffset = 3,
            contentSize = plain.size.toLong(),
            entryKey = 0x0BAD_F00DL,
            path = "Data/Scripts.rxdata",
        )
        assertArrayEquals(plain, RgssArchiveContent.read(archive, entry))
    }

    @Test
    fun emptyEntryReadsAsEmpty() {
        val entry = RgssArchiveEntry(0, 0, 1L, "a.txt")
        assertArrayEquals(
            ByteArray(0),
            RgssArchiveContent.read(ByteArray(0), entry),
        )
    }

    @Test
    fun rejectsRangesOutsideArchive() {
        val archive = ByteArray(4)
        assertNull(
            RgssArchiveContent.read(
                archive, RgssArchiveEntry(3, 2, 1L, "a.txt"),
            ),
        )
        assertNull(
            RgssArchiveContent.read(
                archive, RgssArchiveEntry(5, 0, 1L, "a.txt"),
            ),
        )
        assertNull(
            RgssArchiveContent.read(
                archive, RgssArchiveEntry(-1, 1, 1L, "a.txt"),
            ),
        )
    }
}
