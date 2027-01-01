package io.github.ruanhuang.questruby

/**
 * Whole-table validation for archive entries, applied after each
 * record has passed [RgssArchiveEntry.create].
 *
 * Games are authored on a case-insensitive filesystem and this
 * runtime resolves game files case-insensitively, so two entries
 * whose sanitized paths differ only by letter case would be
 * ambiguous at lookup time (and would collide outright if extracted
 * onto a case-insensitive volume). Such a table is rejected whole
 * rather than silently keeping one of the duplicates.
 */
object RgssArchiveEntries {

    /**
     * Returns [entries] unchanged when every path is unique ignoring
     * case, or null when two entries collide.
     */
    fun validate(entries: List<RgssArchiveEntry>): List<RgssArchiveEntry>? {
        val seen = HashSet<String>(entries.size)
        for (entry in entries) {
            if (!seen.add(entry.path.lowercase())) return null
        }
        return entries
    }
}
