package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RgssArchiveEntriesTest {

    private fun entry(path: String): RgssArchiveEntry =
        RgssArchiveEntry(0, 0, 0, path)

    @Test
    fun acceptsUniquePaths() {
        val entries = listOf(
            entry("Data/Map001.rxdata"),
            entry("Data/Map002.rxdata"),
            entry("Graphics/hero.png"),
        )
        assertEquals(entries, RgssArchiveEntries.validate(entries))
        assertEquals(
            emptyList<RgssArchiveEntry>(),
            RgssArchiveEntries.validate(emptyList()),
        )
    }

    @Test
    fun rejectsExactDuplicates() {
        assertNull(
            RgssArchiveEntries.validate(
                listOf(entry("Data/a.rxdata"), entry("Data/a.rxdata")),
            ),
        )
    }

    @Test
    fun rejectsCaseOnlyDuplicates() {
        assertNull(
            RgssArchiveEntries.validate(
                listOf(entry("Data/A.rxdata"), entry("data/a.RXDATA")),
            ),
        )
    }
}
