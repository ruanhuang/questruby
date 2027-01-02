package io.github.ruanhuang.questruby

/**
 * Content cipher of an encrypted game archive, written from the
 * format facts in docs/ARCHIVE-FORMAT.md: entry content is XORed
 * with a 32-bit key taken little-endian, four bytes at a time, and
 * after each group of four bytes the key advances as
 * `key = key * 7 + 3` (wrapping at 32 bits) before the next group.
 * XOR is its own inverse, so the same transform encrypts synthetic
 * test archives and decrypts user-supplied ones.
 *
 * This is only the content half of the decrypter; reading the entry
 * table that supplies each entry's key is separate work and archive
 * support is not claimed until table parsing is verified too.
 */
object RgssArchiveCipher {

    /** Key the XP/VX layout starts its stream from. */
    const val OLDER_START_KEY: Long = 0xDEAD_CAFEL

    /** Next key in the stream after a four-byte group. */
    fun advance(key: Long): Long =
        (key * 7 + 3) and 0xFFFF_FFFFL

    /**
     * Returns a transformed copy of [content] under [entryKey], or
     * null when [entryKey] is outside the unsigned 32-bit range a
     * table field can hold. The input array is never mutated, so a
     * caller can keep the encrypted bytes for a retry.
     */
    fun transform(content: ByteArray, entryKey: Long): ByteArray? {
        if (entryKey < 0 || entryKey > 0xFFFF_FFFFL) return null
        val out = ByteArray(content.size)
        var key = entryKey
        for (i in content.indices) {
            if (i > 0 && i % 4 == 0) key = advance(key)
            val keyByte = (key shr (8 * (i % 4))) and 0xFF
            out[i] = (content[i].toInt() xor keyByte.toInt()).toByte()
        }
        return out
    }
}
