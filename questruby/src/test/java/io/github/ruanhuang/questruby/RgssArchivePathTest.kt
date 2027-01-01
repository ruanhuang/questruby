package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.Charset

class RgssArchivePathTest {

    @Test
    fun normalizesBackslashSeparators() {
        assertEquals(
            "Data/Map001.rxdata",
            RgssArchivePath.sanitize("Data\\Map001.rxdata"),
        )
        assertEquals(
            "Graphics/Characters/hero.png",
            RgssArchivePath.sanitize("Graphics/Characters/hero.png"),
        )
    }

    @Test
    fun collapsesDotAndDuplicateSeparators() {
        assertEquals("Data/a.rxdata", RgssArchivePath.sanitize("./Data//a.rxdata"))
        assertEquals("Data/a.rxdata", RgssArchivePath.sanitize("Data/./a.rxdata"))
    }

    @Test
    fun rejectsTraversalAbsoluteAndDrivePaths() {
        assertNull(RgssArchivePath.sanitize("../outside.txt"))
        assertNull(RgssArchivePath.sanitize("Data/../../outside.txt"))
        assertNull(RgssArchivePath.sanitize("Data\\..\\outside.txt"))
        assertNull(RgssArchivePath.sanitize("/etc/passwd"))
        assertNull(RgssArchivePath.sanitize("\\Windows\\system.ini"))
        assertNull(RgssArchivePath.sanitize("C:/Games/evil.rxdata"))
        assertNull(RgssArchivePath.sanitize("C:evil.rxdata"))
    }

    @Test
    fun rejectsEmptyAndNulPaths() {
        assertNull(RgssArchivePath.sanitize(""))
        assertNull(RgssArchivePath.sanitize("."))
        assertNull(RgssArchivePath.sanitize("Data/\u0000.rxdata"))
    }

    @Test
    fun rejectsColonAndControlCharacters() {
        assertNull(RgssArchivePath.sanitize("Data/a.rxdata:stream"))
        assertNull(RgssArchivePath.sanitize("Data/a\u0001.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/a\u007F.rxdata"))
    }

    @Test
    fun decodesShiftJisBeforeSplitting() {
        // U+8868 encodes in Shift-JIS as 0x95 0x5C: the trail byte is
        // the backslash byte and must not become a path separator.
        val name = "Data\\\u8868.rxdata"
        val bytes = name.toByteArray(Charset.forName("Shift_JIS"))
        assertEquals("Data/\u8868.rxdata", RgssArchivePath.sanitize(bytes))
    }
}
