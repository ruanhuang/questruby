package io.github.ruanhuang.questruby

/**
 * One validated entry of an encrypted game archive: where its content
 * sits in the archive file and the sanitized relative path it would
 * extract to. The per-entry key is carried as stored; decryption is
 * not implemented yet (see docs/ARCHIVE-FORMAT.md).
 *
 * Offsets and sizes come from unsigned 32-bit table fields, so they
 * are held as [Long] and range-checked here, once, instead of at
 * every use site. A record whose content would fall outside the
 * archive file, or whose path is unsafe, never becomes an entry.
 */
data class RgssArchiveEntry(
    val contentOffset: Long,
    val contentSize: Long,
    val entryKey: Long,
    /** Sanitized relative path with `/` separators. */
    val path: String,
) {
    companion object {
        /**
         * Builds an entry from raw table fields, or returns null when
         * the record is malformed: negative or overflowing
         * offset/size, an [entryKey] outside the unsigned 32-bit table
         * field it came from, content extending past [archiveSize], or
         * an unsafe [pathBytes] (see [RgssArchivePath]).
         */
        fun create(
            contentOffset: Long,
            contentSize: Long,
            entryKey: Long,
            pathBytes: ByteArray,
            archiveSize: Long,
        ): RgssArchiveEntry? {
            if (contentOffset < 0 || contentSize < 0 || archiveSize < 0) {
                return null
            }
            if (entryKey < 0 || entryKey > 0xFFFF_FFFFL) return null
            // Overflow-safe form of contentOffset + contentSize > size.
            if (contentOffset > archiveSize ||
                contentSize > archiveSize - contentOffset
            ) {
                return null
            }
            val path = RgssArchivePath.sanitize(pathBytes) ?: return null
            return RgssArchiveEntry(
                contentOffset = contentOffset,
                contentSize = contentSize,
                entryKey = entryKey,
                path = path,
            )
        }
    }
}
