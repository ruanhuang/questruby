package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RgssArchiveEntryTest {

    private fun path(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)

    @Test
    fun acceptsInBoundsEntryAndSanitizesPath() {
        val entry = RgssArchiveEntry.create(
            contentOffset = 100,
            contentSize = 50,
            entryKey = 0x1234,
            pathBytes = path("Data\\Map001.rxdata"),
            archiveSize = 150,
        )
        assertEquals(
            RgssArchiveEntry(100, 50, 0x1234, "Data/Map001.rxdata"),
            entry,
        )
    }

    @Test
    fun acceptsEmptyContentAtEndOfFile() {
        val entry = RgssArchiveEntry.create(
            contentOffset = 150,
            contentSize = 0,
            entryKey = 0,
            pathBytes = path("Data/empty.rxdata"),
            archiveSize = 150,
        )
        assertEquals(0L, entry?.contentSize)
    }

    @Test
    fun rejectsContentPastEndOfFile() {
        assertNull(
            RgssArchiveEntry.create(100, 51, 0, path("a.rxdata"), 150),
        )
        assertNull(
            RgssArchiveEntry.create(151, 0, 0, path("a.rxdata"), 150),
        )
    }

    @Test
    fun rejectsNegativeAndOverflowingFields() {
        assertNull(
            RgssArchiveEntry.create(-1, 10, 0, path("a.rxdata"), 150),
        )
        assertNull(
            RgssArchiveEntry.create(0, -10, 0, path("a.rxdata"), 150),
        )
        assertNull(
            RgssArchiveEntry.create(
                Long.MAX_VALUE, Long.MAX_VALUE, 0, path("a.rxdata"), 150,
            ),
        )
    }

    @Test
    fun rejectsEntryKeyOutsideU32() {
        assertNull(RgssArchiveEntry.create(0, 10, -1, path("a.rxdata"), 150))
        assertNull(
            RgssArchiveEntry.create(
                0, 10, 0x1_0000_0000L, path("a.rxdata"), 150,
            ),
        )
        assertEquals(
            0xFFFF_FFFFL,
            RgssArchiveEntry.create(
                0, 10, 0xFFFF_FFFFL, path("a.rxdata"), 150,
            )?.entryKey,
        )
    }

    @Test
    fun rejectsUnsafePath() {
        assertNull(
            RgssArchiveEntry.create(
                0, 10, 0, path("..\\outside.txt"), 150,
            ),
        )
    }
}
