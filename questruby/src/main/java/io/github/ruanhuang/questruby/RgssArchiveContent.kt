package io.github.ruanhuang.questruby

/**
 * Reads one entry's decrypted content out of a whole archive held in
 * memory. The entry is expected to come from a validated table (see
 * [RgssArchiveEntries]), but bounds are re-checked against the actual
 * array here so a stale or hand-built entry can never read past the
 * archive or hand the cipher a key outside its range.
 */
object RgssArchiveContent {

    /**
     * Decrypted bytes for [entry] in [archive], or null when the
     * entry's content range does not fit inside [archive].
     */
    fun read(archive: ByteArray, entry: RgssArchiveEntry): ByteArray? {
        if (entry.contentOffset < 0 || entry.contentSize < 0) return null
        if (entry.contentOffset > archive.size ||
            entry.contentSize > archive.size - entry.contentOffset
        ) {
            return null
        }
        val start = entry.contentOffset.toInt()
        val end = start + entry.contentSize.toInt()
        return RgssArchiveCipher.transform(
            archive.copyOfRange(start, end),
            entry.entryKey,
        )
    }
}
