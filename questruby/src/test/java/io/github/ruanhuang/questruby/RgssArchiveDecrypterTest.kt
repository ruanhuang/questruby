package io.github.ruanhuang.questruby

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Round-trip tests for [RgssArchiveDecrypter] against a synthetic
 * test-only encoder implementing the same documented format
 * (docs/ARCHIVE-FORMAT.md), plus one published VX Ace table vector.
 * No real game archive is used.
 */
class RgssArchiveDecrypterTest {

    // ---- synthetic encoder (test only) ----

    private fun advance(key: UInt): UInt = key * 7u + 3u

    private fun ByteArrayOutputStream.writeU32(value: UInt) {
        for (i in 0 until 4) {
            write(((value shr (8 * i)) and 0xFFu).toInt())
        }
    }

    private fun encryptContent(content: ByteArray, entryKey: UInt): ByteArray {
        val out = ByteArray(content.size)
        var key = entryKey
        var i = 0
        while (i < content.size) {
            val block = minOf(4, content.size - i)
            for (j in 0 until block) {
                out[i + j] = (content[i + j].toInt() xor
                    (key shr (8 * j)).toByte().toInt()).toByte()
            }
            key = advance(key)
            i += block
        }
        return out
    }

    private fun encodeXpVx(
        entries: List<Pair<ByteArray, ByteArray>>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("RGSSAD".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write(1)
        var key = 0xDEADCAFEu
        for ((name, content) in entries) {
            out.writeU32(name.size.toUInt() xor key)
            key = advance(key)
            for (b in name) {
                out.write(b.toInt() xor (key and 0xFFu).toInt())
                key = advance(key)
            }
            out.writeU32(content.size.toUInt() xor key)
            key = advance(key)
            out.write(encryptContent(content, key))
        }
        return out.toByteArray()
    }

    private fun encodeVxAce(
        entries: List<Triple<ByteArray, ByteArray, UInt>>,
        seed: UInt = 0x12345678u,
    ): ByteArray {
        val key = seed * 9u + 3u
        var tableSize = 12
        for ((name, _, _) in entries) tableSize += 16 + name.size
        tableSize += 4 // terminating record
        val offsets = mutableListOf<Int>()
        var next = tableSize
        for ((_, content, _) in entries) {
            offsets.add(next)
            next += content.size
        }
        val out = ByteArrayOutputStream()
        out.write("RGSSAD".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write(3)
        out.writeU32(seed)
        entries.forEachIndexed { index, (name, content, entryKey) ->
            out.writeU32(offsets[index].toUInt() xor key)
            out.writeU32(content.size.toUInt() xor key)
            out.writeU32(entryKey xor key)
            out.writeU32(name.size.toUInt() xor key)
            for (i in name.indices) {
                out.write(
                    name[i].toInt() xor
                        (key shr (8 * (i % 4))).toByte().toInt(),
                )
            }
        }
        out.writeU32(key) // offset 0 XOR key ends the table
        for ((_, content, entryKey) in entries) {
            out.write(encryptContent(content, entryKey))
        }
        return out.toByteArray()
    }

    private fun name(path: String): ByteArray =
        path.toByteArray(Charsets.UTF_8)

    private fun assertArchiveFails(bytes: ByteArray, messagePart: String) {
        try {
            RgssArchiveDecrypter.parse(bytes)
            fail("expected RgssArchiveException containing: $messagePart")
        } catch (e: RgssArchiveException) {
            assertTrue(
                "message '${e.message}' should contain '$messagePart'",
                e.message!!.contains(messagePart),
            )
        }
    }

    // ---- round trips ----

    @Test
    fun xpVxRoundTripMultipleEntries() {
        val big = ByteArray(257) { (it * 31 % 256).toByte() }
        val archive = RgssArchiveDecrypter.parse(
            encodeXpVx(
                listOf(
                    name("Data\\Scripts.rxdata") to
                        "script bundle".toByteArray(),
                    name("Graphics\\hero.png") to big,
                    name("Data\\empty.rxdata") to ByteArray(0),
                    name("Audio\\theme.ogg") to
                        ByteArray(100) { it.toByte() },
                ),
            ),
        )
        assertEquals(false, archive.header.vxAceLayout)
        assertEquals(4, archive.entries.size)
        assertArrayEquals(
            "script bundle".toByteArray(),
            archive.readEntry("Data/Scripts.rxdata"),
        )
        assertArrayEquals(big, archive.readEntry("graphics/HERO.PNG"))
        assertArrayEquals(
            ByteArray(0), archive.readEntry("Data/empty.rxdata"),
        )
        assertArrayEquals(
            ByteArray(100) { it.toByte() },
            archive.readEntry("Audio/theme.ogg"),
        )
    }

    @Test
    fun vxAceRoundTripMultipleEntries() {
        val big = ByteArray(1027) { (it * 17 % 256).toByte() }
        val archive = RgssArchiveDecrypter.parse(
            encodeVxAce(
                listOf(
                    Triple(
                        name("Data\\Scripts.rvdata2"),
                        "ace scripts".toByteArray(), 0x0BADF00Du,
                    ),
                    Triple(name("Graphics\\map.png"), big, 0x11111111u),
                    Triple(
                        name("Data\\empty.rvdata2"),
                        ByteArray(0), 0u,
                    ),
                ),
            ),
        )
        assertEquals(true, archive.header.vxAceLayout)
        assertEquals(3, archive.entries.size)
        assertArrayEquals(
            "ace scripts".toByteArray(),
            archive.readEntry("data/scripts.rvdata2"),
        )
        assertArrayEquals(big, archive.readEntry("Graphics/map.png"))
        assertArrayEquals(
            ByteArray(0), archive.readEntry("Data/empty.rvdata2"),
        )
    }

    @Test
    fun lookupIsCaseInsensitiveWithExtensionFallback() {
        val archive = RgssArchiveDecrypter.parse(
            encodeVxAce(
                listOf(
                    Triple(
                        name("Data\\Scripts.rvdata2"),
                        byteArrayOf(1, 2, 3), 42u,
                    ),
                    Triple(
                        name("Graphics\\Hero.PNG"),
                        byteArrayOf(9), 43u,
                    ),
                ),
            ),
        )
        assertEquals(
            "Data/Scripts.rvdata2",
            archive.lookup("DATA\\scripts.RVDATA2")?.path,
        )
        assertEquals(
            "Graphics/Hero.PNG",
            archive.lookupWithExtensions(
                "graphics/hero", listOf("jpg", "png"),
            )?.path,
        )
        assertNull(archive.lookup("../Scripts.rvdata2"))
        assertNull(archive.lookup("Data/Missing.rvdata2"))
    }

    @Test
    fun shiftJisPathDecodes() {
        val sjis = Charset.forName("Shift_JIS")
        val path = "Data/日本語.rxdata"
        val archive = RgssArchiveDecrypter.parse(
            encodeXpVx(
                listOf(path.toByteArray(sjis) to byteArrayOf(5, 6)),
            ),
        )
        assertEquals(path, archive.entries.single().path)
        assertArrayEquals(byteArrayOf(5, 6), archive.readEntry(path))
    }

    @Test
    fun utf8PathDecodesInVxAce() {
        val path = "Data/日本語.rvdata2"
        val archive = RgssArchiveDecrypter.parse(
            encodeVxAce(
                listOf(
                    Triple(
                        path.replace('/', '\\').toByteArray(Charsets.UTF_8),
                        byteArrayOf(7), 99u,
                    ),
                ),
            ),
        )
        assertEquals(path, archive.entries.single().path)
        assertArrayEquals(byteArrayOf(7), archive.readEntry(path))
    }

    @Test
    fun extractToWritesDecryptedFiles() {
        val dir = Files.createTempDirectory("questruby-archive").toFile()
        try {
            val archive = RgssArchiveDecrypter.parse(
                encodeVxAce(
                    listOf(
                        Triple(
                            name("Data\\Scripts.rvdata2"),
                            "bundle".toByteArray(), 7u,
                        ),
                        Triple(
                            name("Graphics\\a.png"),
                            ByteArray(64) { (255 - it).toByte() }, 8u,
                        ),
                    ),
                ),
            )
            assertEquals(2, archive.extractTo(dir))
            assertEquals(
                "bundle",
                File(dir, "Data/Scripts.rvdata2").readText(),
            )
            assertArrayEquals(
                ByteArray(64) { (255 - it).toByte() },
                File(dir, "Graphics/a.png").readBytes(),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun openReadsArchiveFile() {
        val file = Files.createTempFile("questruby", ".rgss3a").toFile()
        try {
            file.writeBytes(
                encodeVxAce(
                    listOf(
                        Triple(
                            name("Data\\Scripts.rvdata2"),
                            byteArrayOf(3, 1, 4), 5u,
                        ),
                    ),
                ),
            )
            val archive = RgssArchiveDecrypter.open(file)
            assertArrayEquals(
                byteArrayOf(3, 1, 4),
                archive.readEntry("Data/Scripts.rvdata2"),
            )
        } finally {
            file.delete()
        }
    }

    /**
     * Published VX Ace vector (docs/ARCHIVE-FORMAT.md): seed bytes
     * 34 12 ed 5e give table key 0x5655A3D7 and the first record
     * decodes to offset 199, size 2913, name Data\Scripts.rvdata2.
     * The content area is padded so the entry bounds validate and a
     * terminating record follows the published one.
     */
    @Test
    fun publishedVxAceVectorDecodes() {
        fun hex(s: String): ByteArray =
            s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("RGSSAD".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write(3)
        out.write(hex("3412ed5e"))
        out.write(hex("10a35556")) // offset field
        out.write(hex("b6a85556")) // size field
        out.write(hex("aac9a14c")) // entry key field
        out.write(hex("c3a35556")) // name length field
        out.write(hex("93c22137" + "8bf03624" + "bed32125" +
            "f9d12332" + "b6d73464")) // name bytes
        out.writeU32(0x5655A3D7u) // terminating record (offset 0)
        while (out.size() < 199) out.write(0)
        out.write(ByteArray(2913))
        val archive = RgssArchiveDecrypter.parse(out.toByteArray())
        val entry = archive.entries.single()
        assertEquals("Data/Scripts.rvdata2", entry.path)
        assertEquals(199L, entry.contentOffset)
        assertEquals(2913L, entry.contentSize)
        assertEquals(0x1AF46A7DL, entry.entryKey)
    }

    // ---- corrupt input ----

    @Test
    fun rejectsBadMagicAndShortArchive() {
        assertArchiveFails(ByteArray(0), "too short")
        assertArchiveFails(
            "NOPEAD".toByteArray() + byteArrayOf(0, 3), "bad header",
        )
        assertArchiveFails(
            "RGSSAD".toByteArray() + byteArrayOf(0, 2), "bad header",
        )
    }

    @Test
    fun rejectsEmptyTables() {
        // XP/VX: header only.
        assertArchiveFails(
            "RGSSAD".toByteArray() + byteArrayOf(0, 1), "empty",
        )
        // VX Ace: seed + terminating record only.
        val out = ByteArrayOutputStream()
        out.write("RGSSAD".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write(3)
        out.writeU32(0x12345678u)
        out.writeU32(0x12345678u * 9u + 3u)
        assertArchiveFails(out.toByteArray(), "empty")
    }

    @Test
    fun rejectsTruncatedTable() {
        val full = encodeVxAce(
            listOf(
                Triple(name("Data\\Scripts.rvdata2"), byteArrayOf(1), 1u),
            ),
        )
        assertArchiveFails(full.copyOf(20), "truncated")
        // Missing terminating record: cut right after the name.
        assertArchiveFails(full.copyOf(12 + 16 + 20), "truncated")
        val xp = encodeXpVx(
            listOf(name("Data\\Scripts.rxdata") to byteArrayOf(1, 2, 3)),
        )
        assertArchiveFails(xp.copyOf(12), "truncated")
    }

    @Test
    fun rejectsTruncatedContent() {
        val xp = encodeXpVx(
            listOf(
                name("Data\\Scripts.rxdata") to ByteArray(50) { 1 },
            ),
        )
        assertArchiveFails(xp.copyOf(xp.size - 10), "truncated")
        val ace = encodeVxAce(
            listOf(
                Triple(
                    name("Data\\Scripts.rvdata2"),
                    ByteArray(50) { 1 }, 1u,
                ),
            ),
        )
        assertArchiveFails(ace.copyOf(ace.size - 10), "truncated")
    }

    @Test
    fun rejectsTraversalPath() {
        assertArchiveFails(
            encodeXpVx(listOf(name("..\\evil.txt") to byteArrayOf(1))),
            "invalid archive entry",
        )
        assertArchiveFails(
            encodeVxAce(
                listOf(Triple(name("Data\\..\\evil.txt"), byteArrayOf(1), 1u)),
            ),
            "invalid archive entry",
        )
    }

    @Test
    fun rejectsDuplicatePathsDifferingByCase() {
        assertArchiveFails(
            encodeVxAce(
                listOf(
                    Triple(name("Data\\Scripts.rvdata2"), byteArrayOf(1), 1u),
                    Triple(name("data\\scripts.RVDATA2"), byteArrayOf(2), 2u),
                ),
            ),
            "duplicate",
        )
        assertArchiveFails(
            encodeXpVx(
                listOf(
                    name("Data\\A.rxdata") to byteArrayOf(1),
                    name("DATA\\a.rxdata") to byteArrayOf(2),
                ),
            ),
            "duplicate",
        )
    }

    @Test
    fun rejectsAbsurdNameLength() {
        // XP/VX: first name-length field decodes to a huge value.
        val out = ByteArrayOutputStream()
        out.write("RGSSAD".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write(1)
        out.writeU32(1_000_000u xor 0xDEADCAFEu)
        assertArchiveFails(out.toByteArray(), "name length")
        // VX Ace: record with a huge name length.
        val seed = 0x12345678u
        val key = seed * 9u + 3u
        val ace = ByteArrayOutputStream()
        ace.write("RGSSAD".toByteArray(Charsets.US_ASCII))
        ace.write(0)
        ace.write(3)
        ace.writeU32(seed)
        ace.writeU32(100u xor key)
        ace.writeU32(1u xor key)
        ace.writeU32(0u xor key)
        ace.writeU32(1_000_000u xor key)
        assertArchiveFails(ace.toByteArray(), "name length")
    }
}
