package io.github.ruanhuang.questruby

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Thrown when an encrypted game archive is corrupt, truncated, or
 * fails the safety validation of [RgssArchiveEntry] /
 * [RgssArchiveEntries]. The message names the exact problem so a
 * host app can show it instead of a stack trace.
 */
class RgssArchiveException(message: String) : Exception(message)

/**
 * Original Apache-2.0 decoder for encrypted game archives supplied
 * by the user (`Game.rgssad` / `Game.rgss2a` / `Game.rgss3a`), written
 * from the format description in docs/ARCHIVE-FORMAT.md. No code is
 * copied from any existing decrypter.
 *
 * Both layouts share the header ([RgssArchiveHeader]), little-endian
 * unsigned 32-bit fields, and content encryption: content bytes are
 * XORed in 4-byte blocks against the entry key (little-endian byte
 * order), and the key advances as `key * 7 + 3` (wrapping) after
 * every block; a final partial block uses the low key bytes.
 *
 * XP/VX layout (engine byte 1): the table key starts at the fixed
 * value 0xDEADCAFE and the stream interleaves table and content. Per
 * entry, in stream order: name length XOR key, advance; each name
 * byte XOR the low key byte, advancing after every byte; content
 * size XOR key, advance; the resulting key is the entry key and the
 * content follows immediately. The table key does not advance over
 * content, so the next entry continues with the entry key.
 *
 * VX Ace layout (engine byte 3): a seed u32 follows the header and
 * the table key is `seed * 9 + 3`, constant for the whole table.
 * Records start at offset 12, each holding offset, size, entry key
 * and name length (each XOR the table key) followed by the name
 * bytes XORed with the table-key bytes cycling little-endian. A
 * record whose decoded offset is zero ends the table; content lives
 * at the recorded offsets past the table.
 *
 * Parsing validates everything through [RgssArchiveEntry] and
 * [RgssArchiveEntries]: unsafe or traversing paths, content outside
 * the archive, case-insensitive duplicate paths, overlapping
 * content, and absurd entry counts or name lengths are rejected
 * with [RgssArchiveException], never an index error. Entry paths
 * are decoded as strict UTF-8 when the bytes are valid UTF-8, else
 * Shift-JIS (the XP/VX-era encoding), then sanitized.
 */
class RgssArchiveDecrypter private constructor(
    private val source: Source,
    val header: RgssArchiveHeader,
    /** Validated entries, in table order. */
    val entries: List<RgssArchiveEntry>,
) {
    private val index: Map<String, RgssArchiveEntry> =
        RgssArchiveEntries.index(entries)
            ?: throw RgssArchiveException("archive table failed validation")

    /** Case-insensitive lookup; see [RgssArchiveEntries.lookup]. */
    fun lookup(query: String): RgssArchiveEntry? =
        RgssArchiveEntries.lookup(index, query)

    /** Lookup with extension fallback; see [RgssArchiveEntries]. */
    fun lookupWithExtensions(
        query: String,
        extensions: List<String>,
    ): RgssArchiveEntry? =
        RgssArchiveEntries.lookupWithExtensions(index, query, extensions)

    /** Decrypted content of [entry] as a new byte array. */
    fun decrypt(entry: RgssArchiveEntry): ByteArray {
        if (entry.contentSize > MAX_IN_MEMORY_ENTRY) {
            throw RgssArchiveException(
                "entry ${entry.path} is ${entry.contentSize} bytes, " +
                    "too large to decrypt in memory; use extractTo",
            )
        }
        val out = ByteArrayOutputStream(entry.contentSize.toInt())
        decryptTo(entry, out)
        return out.toByteArray()
    }

    /** Decrypted content of the entry matching [query], or null. */
    fun readEntry(query: String): ByteArray? =
        lookup(query)?.let { decrypt(it) }

    /** Streams the decrypted content of [entry] into [out]. */
    fun decryptTo(entry: RgssArchiveEntry, out: OutputStream) {
        var key = entry.entryKey
        var remaining = entry.contentSize
        var offset = entry.contentOffset
        // Chunk size is a multiple of 4 so only the final chunk can
        // hold a partial key block; the cipher transform is applied
        // per chunk and the key advanced past its 4-byte groups.
        while (remaining > 0) {
            val want = minOf(remaining, CHUNK_SIZE.toLong()).toInt()
            val chunk = source.readAt(offset, want)
            val plain = RgssArchiveCipher.transform(chunk, key)
                ?: throw RgssArchiveException(
                    "entry key out of range for " + entry.path,
                )
            out.write(plain)
            repeat((chunk.size + 3) / 4) {
                key = RgssArchiveCipher.advance(key)
            }
            offset += chunk.size
            remaining -= chunk.size
        }
    }

    /**
     * Extracts every entry under [directory] (created if needed),
     * refusing any target that would escape it. Returns the number
     * of files written. Existing files are overwritten.
     */
    fun extractTo(directory: File): Int {
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException(
                "cannot create extraction directory " +
                    directory.absolutePath,
            )
        }
        val root = directory.canonicalFile
        for (entry in entries) {
            val target = File(root, entry.path).canonicalFile
            if (!target.path.startsWith(root.path + File.separator)) {
                throw RgssArchiveException(
                    "entry path escapes extraction directory: " +
                        entry.path,
                )
            }
            val parent = target.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw IOException(
                    "cannot create directory " + parent.absolutePath,
                )
            }
            // Re-check after mkdirs: a pre-existing symlink inside
            // the tree must not redirect the write outside.
            val checked = File(root, entry.path).canonicalFile
            if (!checked.path.startsWith(root.path + File.separator)) {
                throw RgssArchiveException(
                    "entry path escapes extraction directory: " +
                        entry.path,
                )
            }
            checked.outputStream().use { decryptTo(entry, it) }
        }
        return entries.size
    }

    /** Random-access byte source over the archive. */
    private interface Source {
        val size: Long
        fun readAt(offset: Long, length: Int): ByteArray
    }

    private class ByteArraySource(private val bytes: ByteArray) : Source {
        override val size: Long get() = bytes.size.toLong()

        override fun readAt(offset: Long, length: Int): ByteArray {
            checkRange(offset, length, size)
            return bytes.copyOfRange(
                offset.toInt(), offset.toInt() + length,
            )
        }
    }

    private class FileSource(private val file: File) : Source {
        override val size: Long = file.length()

        override fun readAt(offset: Long, length: Int): ByteArray {
            checkRange(offset, length, size)
            val out = ByteArray(length)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                raf.readFully(out)
            }
            return out
        }
    }

    companion object {
        /** Longest accepted raw entry-name length, in bytes. */
        const val MAX_NAME_LENGTH: Int = 8192

        private const val CHUNK_SIZE: Int = 64 * 1024
        private const val MAX_IN_MEMORY_ENTRY: Long = 256L * 1024 * 1024
        private val SHIFT_JIS: Charset = Charset.forName("Shift_JIS")

        /** Parses an archive held in memory. */
        fun parse(bytes: ByteArray): RgssArchiveDecrypter =
            parse(ByteArraySource(bytes))

        /**
         * Parses an archive [file] without loading it into memory;
         * content is read on demand during decryption/extraction.
         */
        fun open(file: File): RgssArchiveDecrypter {
            if (!file.isFile) {
                throw RgssArchiveException(
                    "archive file does not exist: " + file.absolutePath,
                )
            }
            return parse(FileSource(file))
        }

        private fun checkRange(offset: Long, length: Int, size: Long) {
            if (offset < 0 || length < 0 || offset > size ||
                length.toLong() > size - offset
            ) {
                throw RgssArchiveException(
                    "archive is truncated: need $length bytes at " +
                        "offset $offset, archive is $size bytes",
                )
            }
        }

        private fun advance(key: Long): Long =
            RgssArchiveCipher.advance(key)

        /** Unsigned 32-bit little-endian field, as a [Long]. */
        private fun readU32(source: Source, offset: Long): Long {
            val b = source.readAt(offset, 4)
            return (b[0].toLong() and 0xFF) or
                ((b[1].toLong() and 0xFF) shl 8) or
                ((b[2].toLong() and 0xFF) shl 16) or
                ((b[3].toLong() and 0xFF) shl 24)
        }

        /** Strict UTF-8 when valid, else Shift-JIS. */
        private fun decodePath(bytes: ByteArray): String {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                decoder.decode(ByteBuffer.wrap(bytes)).toString()
            } catch (e: CharacterCodingException) {
                String(bytes, SHIFT_JIS)
            }
        }

        private fun parse(source: Source): RgssArchiveDecrypter {
            if (source.size < RgssArchiveHeader.HEADER_SIZE) {
                throw RgssArchiveException(
                    "archive is too short: ${source.size} bytes, " +
                        "header alone needs " +
                        "${RgssArchiveHeader.HEADER_SIZE}",
                )
            }
            val head = source.readAt(0, RgssArchiveHeader.HEADER_SIZE)
            val header = RgssArchiveHeader.parse(head)
                ?: throw RgssArchiveException(
                    "not a valid encrypted game archive (bad header)",
                )
            val entries = if (header.vxAceLayout) {
                parseVxAce(source)
            } else {
                parseXpVx(source)
            }
            if (entries.isEmpty()) {
                throw RgssArchiveException("archive table is empty")
            }
            return RgssArchiveDecrypter(source, header, entries)
        }

        private fun checkedEntry(
            contentOffset: Long,
            contentSize: Long,
            entryKey: Long,
            nameBytes: ByteArray,
            archiveSize: Long,
            seenPaths: MutableSet<String>,
        ): RgssArchiveEntry {
            val decoded = decodePath(nameBytes)
            val entry = RgssArchiveEntry.createWithPath(
                contentOffset = contentOffset,
                contentSize = contentSize,
                entryKey = entryKey,
                path = decoded,
                archiveSize = archiveSize,
            ) ?: throw RgssArchiveException(
                "invalid archive entry (unsafe path or content " +
                    "outside the archive): " +
                    decoded.take(200),
            )
            if (!seenPaths.add(entry.path.lowercase())) {
                throw RgssArchiveException(
                    "duplicate archive entry path (case-insensitive): " +
                        entry.path,
                )
            }
            return entry
        }

        private fun checkNameLength(nameLength: Long) {
            if (nameLength == 0L) {
                throw RgssArchiveException(
                    "archive entry has an empty name",
                )
            }
            if (nameLength > MAX_NAME_LENGTH.toLong()) {
                throw RgssArchiveException(
                    "archive entry name length $nameLength exceeds " +
                        "the $MAX_NAME_LENGTH-byte limit",
                )
            }
        }

        private fun parseXpVx(source: Source): List<RgssArchiveEntry> {
            val entries = mutableListOf<RgssArchiveEntry>()
            val seenPaths = HashSet<String>()
            var key = RgssArchiveCipher.OLDER_START_KEY
            var pos = RgssArchiveHeader.HEADER_SIZE.toLong()
            while (pos < source.size) {
                if (entries.size >= RgssArchiveEntries.MAX_ENTRIES) {
                    throw RgssArchiveException(
                        "archive has more than " +
                            "${RgssArchiveEntries.MAX_ENTRIES} entries",
                    )
                }
                if (source.size - pos < 4) {
                    throw RgssArchiveException(
                        "archive table is truncated at offset $pos",
                    )
                }
                val nameLength = readU32(source, pos) xor key
                key = advance(key)
                pos += 4
                checkNameLength(nameLength)
                val nameLen = nameLength.toInt()
                if (source.size - pos < nameLen) {
                    throw RgssArchiveException(
                        "archive table is truncated in an entry " +
                            "name at offset $pos",
                    )
                }
                val rawName = source.readAt(pos, nameLen)
                val nameBytes = ByteArray(nameLen)
                for (i in 0 until nameLen) {
                    nameBytes[i] = (rawName[i].toInt() xor
                        (key and 0xFF).toInt()).toByte()
                    key = advance(key)
                }
                pos += nameLen
                if (source.size - pos < 4) {
                    throw RgssArchiveException(
                        "archive table is truncated before an " +
                            "entry size at offset $pos",
                    )
                }
                val contentSize = readU32(source, pos) xor key
                key = advance(key)
                pos += 4
                val entryKey = key
                val contentOffset = pos
                if (contentSize > source.size - contentOffset) {
                    throw RgssArchiveException(
                        "archive content is truncated: entry at " +
                            "offset $contentOffset claims " +
                            "$contentSize bytes, archive is " +
                            "${source.size} bytes",
                    )
                }
                entries.add(
                    checkedEntry(
                        contentOffset, contentSize, entryKey,
                        nameBytes, source.size, seenPaths,
                    ),
                )
                pos += contentSize
                // The table key does not advance over content.
            }
            if (RgssArchiveEntries.validate(entries) == null) {
                throw RgssArchiveException(
                    "archive table failed validation (overlapping " +
                        "content or file/folder path conflict)",
                )
            }
            return entries
        }

        private fun parseVxAce(source: Source): List<RgssArchiveEntry> {
            if (source.size < 12) {
                throw RgssArchiveException(
                    "archive is truncated before the table seed",
                )
            }
            val seed = readU32(source, 8)
            val key = (seed * 9 + 3) and 0xFFFF_FFFFL
            val entries = mutableListOf<RgssArchiveEntry>()
            val seenPaths = HashSet<String>()
            var pos = 12L
            while (true) {
                if (source.size - pos < 4) {
                    throw RgssArchiveException(
                        "archive table is truncated at offset $pos " +
                            "(no terminating record)",
                    )
                }
                val contentOffset = readU32(source, pos) xor key
                pos += 4
                if (contentOffset == 0L) break
                if (entries.size >= RgssArchiveEntries.MAX_ENTRIES) {
                    throw RgssArchiveException(
                        "archive has more than " +
                            "${RgssArchiveEntries.MAX_ENTRIES} entries",
                    )
                }
                if (source.size - pos < 12) {
                    throw RgssArchiveException(
                        "archive table is truncated in a record " +
                            "at offset $pos",
                    )
                }
                val contentSize = readU32(source, pos) xor key
                val entryKey = readU32(source, pos + 4) xor key
                val nameLength = readU32(source, pos + 8) xor key
                pos += 12
                checkNameLength(nameLength)
                val nameLen = nameLength.toInt()
                if (source.size - pos < nameLen) {
                    throw RgssArchiveException(
                        "archive table is truncated in an entry " +
                            "name at offset $pos",
                    )
                }
                val rawName = source.readAt(pos, nameLen)
                val nameBytes = ByteArray(nameLen)
                for (i in 0 until nameLen) {
                    val keyByte = (key shr (8 * (i % 4))).toByte()
                    nameBytes[i] = (rawName[i].toInt() xor
                        keyByte.toInt()).toByte()
                }
                pos += nameLen
                if (contentOffset > source.size ||
                    contentSize > source.size - contentOffset
                ) {
                    throw RgssArchiveException(
                        "archive content is truncated: entry at " +
                            "offset $contentOffset claims " +
                            "$contentSize bytes, archive is " +
                            "${source.size} bytes",
                    )
                }
                entries.add(
                    checkedEntry(
                        contentOffset, contentSize,
                        entryKey, nameBytes, source.size, seenPaths,
                    ),
                )
            }
            val tableEnd = pos
            if (RgssArchiveEntries.validate(entries, tableEnd) == null) {
                throw RgssArchiveException(
                    "archive table failed validation (content " +
                        "overlapping the table or another entry, or " +
                        "file/folder path conflict)",
                )
            }
            return entries
        }
    }
}
