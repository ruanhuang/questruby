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
    fun rejectsOverlongSegmentsAndPaths() {
        // 255 UTF-8 bytes is the filesystem segment limit (NAME_MAX).
        val longest = "a".repeat(255)
        assertEquals(
            "Data/$longest",
            RgssArchivePath.sanitize("Data\\$longest"),
        )
        assertNull(RgssArchivePath.sanitize("Data\\" + "a".repeat(256)))
        // Multibyte characters count by UTF-8 bytes, not characters:
        // 86 x U+8868 is 258 bytes in 86 characters.
        assertNull(
            RgssArchivePath.sanitize("Data\\" + "\u8868".repeat(86)),
        )
        // A normalized path past PATH_MAX (4096) is rejected whole.
        val deep = List(20) { "d".repeat(220) }.joinToString("\\")
        assertNull(RgssArchivePath.sanitize(deep))
    }

    @Test
    fun rejectsTrailingDotOrSpaceSegments() {
        // Windows strips trailing dots/spaces, so these would alias
        // the plain name there but not on Android.
        assertNull(RgssArchivePath.sanitize("Data./a.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data /a.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/a.rxdata."))
        assertNull(RgssArchivePath.sanitize("Data/a.rxdata "))
        assertEquals(
            "Data/a.b.rxdata",
            RgssArchivePath.sanitize("Data\\a.b.rxdata"),
        )
    }

    @Test
    fun rejectsWindowsReservedDeviceNames() {
        // Reserved device names, with or without an extension and in
        // any letter case, can never be real files in a
        // Windows-authored game.
        assertNull(RgssArchivePath.sanitize("Data/CON.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/nul"))
        assertNull(RgssArchivePath.sanitize("AUX/a.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/com1.png"))
        assertNull(RgssArchivePath.sanitize("Data/LPT9.txt"))
        // Lookalikes that are ordinary names stay accepted.
        assertEquals(
            "Data/CONSOLE.rxdata",
            RgssArchivePath.sanitize("Data\\CONSOLE.rxdata"),
        )
        assertEquals(
            "Data/com10.png",
            RgssArchivePath.sanitize("Data\\com10.png"),
        )
    }

    @Test
    fun rejectsWindowsForbiddenCharacters() {
        // Characters Windows forbids in file names can never appear
        // in a Windows-authored game archive.
        assertNull(RgssArchivePath.sanitize("Data/a<b.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/a>b.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/a\"b.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/a|b.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/a?b.rxdata"))
        assertNull(RgssArchivePath.sanitize("Data/a*b.rxdata"))
        // Fullwidth lookalikes are ordinary characters.
        assertEquals(
            "Data/\uFF1F.rxdata",
            RgssArchivePath.sanitize("Data\\\uFF1F.rxdata"),
        )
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
