package io.github.ruanhuang.questruby

/**
 * One validated entry of an encrypted game archive: where its content
 * sits in the archive file and the sanitized relative path it would
 * extract to. The per-entry key is the decoded table value the
 * decrypter ([RgssArchiveDecrypter]) feeds to the content cipher
 * (see docs/ARCHIVE-FORMAT.md).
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
            val path = RgssArchivePath.sanitize(pathBytes) ?: return null
            return build(
                contentOffset, contentSize, entryKey, path, archiveSize,
            )
        }

        /**
         * As [create], for a caller that already decoded the entry
         * path from its raw bytes (the decrypter tries strict UTF-8
         * before Shift-JIS). The decoded [path] still goes through
         * the same [RgssArchivePath] sanitization and every other
         * check is shared with [create].
         */
        fun createWithPath(
            contentOffset: Long,
            contentSize: Long,
            entryKey: Long,
            path: String,
            archiveSize: Long,
        ): RgssArchiveEntry? {
            val sanitized = RgssArchivePath.sanitize(path) ?: return null
            return build(
                contentOffset, contentSize, entryKey, sanitized,
                archiveSize,
            )
        }

        private fun build(
            contentOffset: Long,
            contentSize: Long,
            entryKey: Long,
            path: String,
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
            return RgssArchiveEntry(
                contentOffset = contentOffset,
                contentSize = contentSize,
                entryKey = entryKey,
                path = path,
            )
        }
    }
}
