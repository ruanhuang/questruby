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
 *
 * Two further whole-table guards: the entry count is capped (the
 * documented format limit is 2^20 entries; a table claiming more is
 * corrupt or hostile and must not drive unbounded allocation), and
 * non-empty content ranges must not overlap (each entry's bytes are
 * stored once, so overlapping ranges mean a corrupt table; zero-size
 * entries may share an offset), and no content may start before the
 * end of the entry table itself (content overlapping the header or
 * table would mean the table describes its own bytes as a file), and
 * no entry path may be a directory prefix of another (a file and a
 * folder cannot share one name at extraction/lookup time).
 */
object RgssArchiveEntries {

    /** Maximum entries accepted from one archive table. */
    const val MAX_ENTRIES: Int = 1 shl 20

    /**
     * Returns [entries] unchanged when the table is acceptable, or
     * null when it has too many entries, two paths collide ignoring
     * case, or two non-empty content ranges overlap.
     */
    fun validate(entries: List<RgssArchiveEntry>): List<RgssArchiveEntry>? =
        validate(entries, contentFloor = 0)

    /**
     * As [validate], plus every non-empty entry's content must start
     * at or after [contentFloor] (the first byte past the entry
     * table). A negative floor is malformed input, not "no floor".
     */
    fun validate(
        entries: List<RgssArchiveEntry>,
        contentFloor: Long,
    ): List<RgssArchiveEntry>? {
        if (contentFloor < 0) return null
        if (entries.size > MAX_ENTRIES) return null
        for (entry in entries) {
            if (entry.contentSize > 0 && entry.contentOffset < contentFloor) {
                return null
            }
        }
        val seen = HashSet<String>(entries.size)
        for (entry in entries) {
            if (!seen.add(entry.path.lowercase())) return null
        }
        // File/folder name conflict: "Data" and "Data/a.rxdata" cannot
        // both exist. Checking every ancestor of every path against
        // the full set catches either listing order.
        for (path in seen) {
            var slash = path.indexOf('/')
            while (slash >= 0) {
                if (path.substring(0, slash) in seen) return null
                slash = path.indexOf('/', slash + 1)
            }
        }
        val ranges = entries
            .filter { it.contentSize > 0 }
            .sortedBy { it.contentOffset }
        var coveredUntil = 0L
        for (entry in ranges) {
            if (entry.contentOffset < coveredUntil) return null
            // Entry bounds were checked against the archive size in
            // RgssArchiveEntry.create, so this sum cannot overflow.
            coveredUntil = entry.contentOffset + entry.contentSize
        }
        return entries
    }

    /**
     * Builds the case-insensitive lookup index for a table that has
     * already passed [validate], or returns null when the table is
     * not acceptable (so an index can never silently shadow a
     * duplicate). Keys are the sanitized paths lowercased, matching
     * the duplicate check in [validate].
     */
    fun index(
        entries: List<RgssArchiveEntry>,
    ): Map<String, RgssArchiveEntry>? {
        val valid = validate(entries) ?: return null
        return valid.associateBy { it.path.lowercase() }
    }

    /**
     * Finds the entry for a game-requested [query] path in an
     * [index] built by [index]. The query goes through the same
     * sanitization as stored paths (backslashes unified, `.` and
     * duplicate separators collapsed, traversal rejected), then
     * matches ignoring letter case, the way loose game files are
     * resolved. Returns null for an unsafe query or no match;
     * extension fallback (trying `.png` and friends) stays with
     * the caller, which knows which extensions apply.
     */
    fun lookup(
        index: Map<String, RgssArchiveEntry>,
        query: String,
    ): RgssArchiveEntry? {
        val normalized = RgssArchivePath.sanitize(query) ?: return null
        return index[normalized.lowercase()]
    }

    /**
     * As [lookup], then retries with each of [extensions] appended
     * in order: games commonly request a graphic or sound by its
     * extensionless name and the runtime supplies the extension.
     * An exact match always wins over an appended one. Extensions
     * may be given with or without the leading dot; anything that
     * is not a plain alphanumeric extension is skipped rather than
     * letting it smuggle a separator into the query.
     */
    fun lookupWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        query: String,
        extensions: List<String>,
    ): RgssArchiveEntry? {
        lookup(index, query)?.let { return it }
        for (extension in extensions) {
            val ext = extension.removePrefix(".")
            if (ext.isEmpty() || !ext.all { it.isLetterOrDigit() }) {
                continue
            }
            lookup(index, "$query.$ext")?.let { return it }
        }
        return null
    }

    /**
     * Lists the names directly inside [directory] in an [index]
     * built by [index]: file names plus immediate subdirectory
     * names, the way a directory listing of loose game files would
     * read. The directory query is sanitized and matched ignoring
     * case like [lookup]; "" and "." mean the archive root. Names
     * keep their stored case, duplicates differing only by case
     * (possible for subdirectory names across entries) collapse to
     * one, and the result is sorted ignoring case. Returns null
     * for an unsafe directory query, an empty list when nothing
     * lives there.
     */
    fun childNames(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): List<String>? {
        val dirSegments = if (directory.isEmpty() || directory == ".") {
            emptyList()
        } else {
            val normalized = RgssArchivePath.sanitize(directory)
                ?: return null
            normalized.split('/').map { it.lowercase() }
        }
        val names = LinkedHashMap<String, String>()
        for (entry in index.values) {
            val segments = entry.path.split('/')
            if (segments.size <= dirSegments.size) continue
            val parent = segments.subList(0, dirSegments.size)
                .map { it.lowercase() }
            if (parent != dirSegments) continue
            val name = segments[dirSegments.size]
            names.putIfAbsent(name.lowercase(), name)
        }
        return names.values.sortedBy { it.lowercase() }
    }

    /**
     * How many names [childNames] would list inside [directory]
     * (direct files plus immediate subdirectories), for progress
     * totals over one folder level without materializing the
     * listing. Null for an unsafe directory query, zero when
     * nothing lives there.
     */
    fun countChildNames(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Int? {
        val names = childNames(index, directory) ?: return null
        return names.size
    }

    /**
     * Whether [directory] holds at least one direct file or
     * immediate subdirectory, for callers deciding whether a
     * folder level has anything to list at all. Null for an
     * unsafe directory query, false when nothing lives there.
     */
    fun hasChildNames(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Boolean? {
        val count = countChildNames(index, directory) ?: return null
        return count > 0
    }

    /**
     * Total content bytes of the direct file entries inside
     * [directory] (subdirectory contents excluded), for size
     * estimates over one folder level without recursing. Null
     * for an unsafe directory query, zero when no file lives
     * there.
     */
    fun totalChildFileSize(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Long? {
        val files = childFiles(index, directory) ?: return null
        return files.sumOf { it.contentSize }
    }

    /**
     * The largest direct file entry inside [directory] by content
     * size (ties keep the first in [childFiles] path order), for
     * callers spotting the heavy file on one folder level. Null
     * for an unsafe directory query or when no file lives there.
     */
    fun largestChildFile(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): RgssArchiveEntry? {
        val files = childFiles(index, directory) ?: return null
        return files.maxByOrNull { it.contentSize }
    }

    /**
     * Total content bytes of the direct file entries inside
     * [directory] whose name ends in one of [extensions] (the
     * [childFilesWithExtensions] set), for sizing one file kind on
     * one folder level. Null for an unsafe directory query, zero
     * when nothing matches.
     */
    fun totalChildFileSizeWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Long? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return files.sumOf { it.contentSize }
    }

    /**
     * The largest direct file entry inside [directory] whose name
     * ends in one of [extensions], by content size (ties keep the
     * first in [childFiles] path order). Null for an unsafe
     * directory query or when nothing matches.
     */
    fun largestChildFileWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): RgssArchiveEntry? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return files.maxByOrNull { it.contentSize }
    }

    /**
     * The smallest direct file entry inside [directory] by content
     * size (ties keep the first in [childFiles] path order), for
     * callers spotting stub or placeholder files on one folder
     * level. Null for an unsafe directory query or when no file
     * lives there.
     */
    fun smallestChildFile(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): RgssArchiveEntry? {
        val files = childFiles(index, directory) ?: return null
        return files.minByOrNull { it.contentSize }
    }

    /**
     * The smallest direct file entry inside [directory] whose name
     * ends in one of [extensions], by content size (ties keep the
     * first in [childFiles] path order). Null for an unsafe
     * directory query or when nothing matches.
     */
    fun smallestChildFileWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): RgssArchiveEntry? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return files.minByOrNull { it.contentSize }
    }

    /**
     * Largest single content size among the direct file entries
     * inside [directory] (subdirectory contents excluded), for
     * sizing a read buffer for one folder level without recursing.
     * Zero when no file lives there; null for an unsafe directory
     * query.
     */
    fun maxChildFileSize(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Long? {
        val files = childFiles(index, directory) ?: return null
        return files.maxOfOrNull { it.contentSize } ?: 0L
    }

    /**
     * Largest single content size among the direct file entries
     * inside [directory] whose name ends in one of [extensions].
     * Zero when nothing matches; null for an unsafe directory
     * query.
     */
    fun maxChildFileSizeWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Long? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return files.maxOfOrNull { it.contentSize } ?: 0L
    }

    /**
     * Smallest single content size among the direct file entries
     * inside [directory] (subdirectory contents excluded). Zero
     * when no file lives there; null for an unsafe directory
     * query.
     */
    fun minChildFileSize(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Long? {
        val files = childFiles(index, directory) ?: return null
        return files.minOfOrNull { it.contentSize } ?: 0L
    }

    /**
     * Smallest single content size among the direct file entries
     * inside [directory] whose name ends in one of [extensions].
     * Zero when nothing matches; null for an unsafe directory
     * query.
     */
    fun minChildFileSizeWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Long? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return files.minOfOrNull { it.contentSize } ?: 0L
    }

    /**
     * Mean content size of the direct file entries inside
     * [directory] (subdirectory contents excluded), for estimating
     * a typical file on one folder level. Zero when no file lives
     * there; null for an unsafe directory query.
     */
    fun averageChildFileSize(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        if (files.isEmpty()) return 0.0
        return files.sumOf { it.contentSize }.toDouble() / files.size
    }

    /**
     * Mean content size of the direct file entries inside
     * [directory] whose name ends in one of [extensions]. Zero
     * when nothing matches; null for an unsafe directory query.
     */
    fun averageChildFileSizeWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        if (files.isEmpty()) return 0.0
        return files.sumOf { it.contentSize }.toDouble() / files.size
    }

    /**
     * Lists only the immediate subdirectory names inside
     * [directory] (not direct files), for callers walking the
     * archive folder tree level by level. Same sanitization,
     * case-insensitive matching, stored-case, deduplication and
     * sorting as [childNames]; "" and "." mean the archive root.
     * Returns null for an unsafe directory query, an empty list
     * when no subdirectory lives there.
     */
    fun childDirectories(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): List<String>? {
        val dirSegments = if (directory.isEmpty() || directory == ".") {
            emptyList()
        } else {
            val normalized = RgssArchivePath.sanitize(directory)
                ?: return null
            normalized.split('/').map { it.lowercase() }
        }
        val names = LinkedHashMap<String, String>()
        for (entry in index.values) {
            val segments = entry.path.split('/')
            if (segments.size <= dirSegments.size + 1) continue
            val parent = segments.subList(0, dirSegments.size)
                .map { it.lowercase() }
            if (parent != dirSegments) continue
            val name = segments[dirSegments.size]
            names.putIfAbsent(name.lowercase(), name)
        }
        return names.values.sortedBy { it.lowercase() }
    }

    /**
     * How many immediate subdirectories [childDirectories] would
     * list inside [directory], for progress totals over a
     * level-by-level tree walk. Null for an unsafe directory
     * query, zero when no subdirectory lives there.
     */
    fun countChildDirectories(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Int? {
        val names = childDirectories(index, directory) ?: return null
        return names.size
    }

    /**
     * Lists the file entries directly inside [directory] (not
     * files in subdirectories), sorted by path ignoring case, for
     * callers scanning one folder level without recursing. Same
     * sanitization and case-insensitive matching as [childNames];
     * "" and "." mean the archive root. Returns null for an unsafe
     * directory query, an empty list when no file lives there.
     */
    fun childFiles(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): List<RgssArchiveEntry>? {
        val dirSegments = if (directory.isEmpty() || directory == ".") {
            emptyList()
        } else {
            val normalized = RgssArchivePath.sanitize(directory)
                ?: return null
            normalized.split('/').map { it.lowercase() }
        }
        return index.values.filter { entry ->
            val segments = entry.path.split('/')
            segments.size == dirSegments.size + 1 &&
                segments.subList(0, dirSegments.size)
                    .map { it.lowercase() } == dirSegments
        }.sortedBy { it.path.lowercase() }
    }

    /**
     * How many direct file entries [childFiles] would list inside
     * [directory], for progress totals over one folder level.
     * Null for an unsafe directory query, zero when no file lives
     * there.
     */
    fun countChildFiles(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Int? {
        val files = childFiles(index, directory) ?: return null
        return files.size
    }

    /**
     * Whether [directory] holds at least one immediate
     * subdirectory, for callers deciding whether a tree walk
     * needs to descend another level. Null for an unsafe
     * directory query, false when no subdirectory lives there.
     */
    fun hasChildDirectories(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Boolean? {
        val count = countChildDirectories(index, directory)
            ?: return null
        return count > 0
    }

    /**
     * Whether [directory] holds at least one direct file entry,
     * for callers deciding whether a folder level has anything
     * to scan. Null for an unsafe directory query, false when
     * no file lives there.
     */
    fun hasChildFiles(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Boolean? {
        val count = countChildFiles(index, directory) ?: return null
        return count > 0
    }

    /**
     * Lists the direct file entries inside [directory] whose file
     * name ends in one of [extensions], sorted by path ignoring
     * case like [childFiles]: one folder level of one file kind,
     * without recursing into subdirectories. Extension matching
     * follows [entriesUnderWithExtensions] (case-insensitive,
     * leading dot optional, malformed extensions skipped, a name
     * that is only an extension does not count). Returns null for
     * an unsafe directory query, an empty list when nothing
     * matches.
     */
    fun childFilesWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): List<RgssArchiveEntry>? {
        val files = childFiles(index, directory) ?: return null
        val wanted = extensions
            .map { it.removePrefix(".").lowercase() }
            .filter { ext ->
                ext.isNotEmpty() && ext.all { it.isLetterOrDigit() }
            }
            .toSet()
        if (wanted.isEmpty()) return emptyList()
        return files.filter { entry ->
            val name = entry.path.substringAfterLast('/')
            val dot = name.lastIndexOf('.')
            dot > 0 && name.substring(dot + 1).lowercase() in wanted
        }
    }

    /**
     * How many direct file entries [childFilesWithExtensions]
     * would return for [directory] and [extensions], for progress
     * totals over one folder level of one file kind. Null for an
     * unsafe directory query, zero when nothing matches.
     */
    fun countChildFilesWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Int? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return files.size
    }

    /**
     * Whether [directory] holds at least one direct file entry
     * whose name ends in one of [extensions], for callers deciding
     * whether a folder level has anything of one file kind to
     * scan. Null for an unsafe directory query, false when
     * nothing matches.
     */
    fun hasChildFilesWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Boolean? {
        val count = countChildFilesWithExtensions(
            index, directory, extensions) ?: return null
        return count > 0
    }

    /**
     * Lists every entry at or below [directory] in an [index] built
     * by [index], recursively, sorted by path ignoring case: the
     * set a caller would extract or scan when a script walks a
     * folder tree inside the archive. The directory query is
     * sanitized and matched ignoring case like [lookup]; "" and
     * "." mean the archive root (every entry). A file entry whose
     * path equals the directory is not itself "under" it, so the
     * result holds only entries strictly below. Returns null for
     * an unsafe directory query, an empty list when nothing lives
     * there.
     */
    fun entriesUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): List<RgssArchiveEntry>? {
        if (directory.isEmpty() || directory == ".") {
            return index.values.sortedBy { it.path.lowercase() }
        }
        val normalized = RgssArchivePath.sanitize(directory)
            ?: return null
        val prefix = normalized.lowercase() + "/"
        return index.values
            .filter { it.path.lowercase().startsWith(prefix) }
            .sortedBy { it.path.lowercase() }
    }

    /**
     * Whether [directory] names a folder inside the archive: true
     * when at least one entry lives strictly below it, the way a
     * directory-existence check over loose game files would answer
     * (scripts probing optional folders before listing them). The
     * archive root ("" or ".") always exists, even for an empty
     * table. A file entry's own path is not a directory. The query
     * is sanitized and matched ignoring case like [lookup];
     * returns null for an unsafe query so callers can tell
     * "malformed" from "absent".
     */
    fun isDirectory(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Boolean? {
        if (directory.isEmpty() || directory == ".") return true
        val normalized = RgssArchivePath.sanitize(directory)
            ?: return null
        val prefix = normalized.lowercase() + "/"
        return index.values.any {
            it.path.lowercase().startsWith(prefix)
        }
    }

    /**
     * Whether [query] names a file entry in the archive: true only
     * for an exact (case-insensitive) entry path, the way a
     * file-existence check over loose game files would answer
     * (scripts probing optional data files). A folder that merely
     * contains entries is not a file, and neither is the root.
     * The query is sanitized like [lookup]; returns null for an
     * unsafe query so callers can tell "malformed" from "absent".
     */
    fun exists(
        index: Map<String, RgssArchiveEntry>,
        query: String,
    ): Boolean? {
        if (query.isEmpty() || query == ".") return false
        val normalized = RgssArchivePath.sanitize(query) ?: return null
        return normalized.lowercase() in index
    }

    /**
     * Whether [query] names a file entry in the archive once the
     * caller's [extensions] are tried, the existence-probe twin of
     * [lookupWithExtensions] for scripts checking an optional
     * graphic or sound by its extensionless name. An exact match
     * counts, malformed extensions are skipped, and a folder that
     * merely contains entries is not a file. Returns null for an
     * unsafe query so callers can tell "malformed" from "absent".
     */
    fun existsWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        query: String,
        extensions: List<String>,
    ): Boolean? {
        if (query.isEmpty() || query == ".") return false
        RgssArchivePath.sanitize(query) ?: return null
        return lookupWithExtensions(index, query, extensions) != null
    }

    /**
     * Total content bytes of every entry at or below [directory]
     * (root "" or "." means the whole archive), for extraction
     * size estimates and progress totals without materializing
     * the entry list. Returns null for an unsafe directory query.
     * Entry bounds were validated against the archive size, so
     * the sum fits in a Long.
     */
    fun totalSizeUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Long? {
        val entries = entriesUnder(index, directory) ?: return null
        return entries.sumOf { it.contentSize }
    }

    /**
     * Number of entries strictly below [directory] (root "" or "."
     * means every entry), for progress denominators paired with
     * [totalSizeUnder] without materializing the entry list.
     * Returns null for an unsafe directory query.
     */
    fun countUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Int? {
        val entries = entriesUnder(index, directory) ?: return null
        return entries.size
    }

    /**
     * Whether anything lives strictly below [directory] (root ""
     * or "." means the whole archive), for callers deciding
     * whether a subtree is worth walking at all. Null for an
     * unsafe directory query, false when nothing lives there.
     */
    fun hasUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Boolean? {
        val count = countUnder(index, directory) ?: return null
        return count > 0
    }

    /**
     * Largest single content size below [directory] (root "" or "."
     * means the whole archive), for sizing a read buffer before
     * extracting a tree. Zero when nothing lives there; null for an
     * unsafe directory query.
     */
    fun maxContentSizeUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Long? {
        val entries = entriesUnder(index, directory) ?: return null
        return entries.maxOfOrNull { it.contentSize } ?: 0L
    }

    /**
     * The largest entry below [directory] itself (root "" or "."
     * means the whole archive), for naming the file that drives a
     * buffer-size or extraction-time estimate. Ties resolve to the
     * first path in case-insensitive order, matching
     * [entriesUnder]. Null when nothing lives there, and null for
     * an unsafe directory query; callers that must tell those
     * apart can probe with [isDirectory] first.
     */
    fun largestEntryUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): RgssArchiveEntry? {
        val entries = entriesUnder(index, directory) ?: return null
        return entries.maxByOrNull { it.contentSize }
    }

    /**
     * Smallest single content size below [directory] (root "" or "."
     * means the whole archive). Zero when nothing lives there; null
     * for an unsafe directory query.
     */
    fun minContentSizeUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Long? {
        val entries = entriesUnder(index, directory) ?: return null
        return entries.minOfOrNull { it.contentSize } ?: 0L
    }

    /**
     * The smallest entry below [directory] itself (root "" or "."
     * means the whole archive). Ties resolve to the first path in
     * case-insensitive order, matching [entriesUnder]. Null when
     * nothing lives there, and null for an unsafe directory query;
     * callers that must tell those apart can probe with
     * [isDirectory] first.
     */
    fun smallestEntryUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): RgssArchiveEntry? {
        val entries = entriesUnder(index, directory) ?: return null
        return entries.minByOrNull { it.contentSize }
    }

    /**
     * Entries below [directory] whose file name ends in one of
     * [extensions], sorted by path ignoring case like
     * [entriesUnder]: the set a caller scans when loading every
     * data or graphic file of a kind from a folder tree. Matching
     * ignores letter case, extensions may be given with or without
     * the leading dot, and anything that is not a plain
     * alphanumeric extension is skipped (as in
     * [lookupWithExtensions]) rather than matching literally. A
     * name that is only an extension (".rxdata" with no stem) does
     * not count. Returns null for an unsafe directory query, an
     * empty list when nothing matches.
     */
    fun entriesUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): List<RgssArchiveEntry>? {
        val entries = entriesUnder(index, directory) ?: return null
        val wanted = extensions
            .map { it.removePrefix(".").lowercase() }
            .filter { ext ->
                ext.isNotEmpty() && ext.all { it.isLetterOrDigit() }
            }
            .toSet()
        if (wanted.isEmpty()) return emptyList()
        return entries.filter { entry ->
            val name = entry.path.substringAfterLast('/')
            val dot = name.lastIndexOf('.')
            dot > 0 && name.substring(dot + 1).lowercase() in wanted
        }
    }

    /**
     * Total content bytes of the entries [entriesUnderWithExtensions]
     * would return for [directory] and [extensions], for sizing a
     * bulk load of one file kind from a folder tree. Null for an
     * unsafe directory query, zero when nothing matches.
     */
    fun totalSizeUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Long? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return entries.sumOf { it.contentSize }
    }

    /**
     * How many entries [entriesUnderWithExtensions] would return
     * for [directory] and [extensions], for progress totals over a
     * bulk load of one file kind. Null for an unsafe directory
     * query, zero when nothing matches.
     */
    fun countUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Int? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return entries.size
    }

    /**
     * Whether anything below [directory] ends in one of
     * [extensions], for callers deciding whether a subtree holds
     * any file of one kind before walking it. Null for an unsafe
     * directory query, false when nothing matches.
     */
    fun hasUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Boolean? {
        val count = countUnderWithExtensions(
            index, directory, extensions) ?: return null
        return count > 0
    }

    /**
     * Largest single content size among the entries
     * [entriesUnderWithExtensions] would return for [directory]
     * and [extensions], for buffer sizing over a bulk load of one
     * file kind. Null for an unsafe directory query, zero when
     * nothing matches.
     */
    fun maxContentSizeUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Long? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return entries.maxOfOrNull { it.contentSize } ?: 0L
    }

    /**
     * The largest entry [entriesUnderWithExtensions] would return
     * for [directory] and [extensions] itself, for naming the
     * file that drives a bulk-load estimate. Ties resolve to the
     * first path in case-insensitive order. Null when nothing
     * matches, and null for an unsafe directory query.
     */
    fun largestEntryUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): RgssArchiveEntry? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return entries.maxByOrNull { it.contentSize }
    }

    /**
     * Smallest single content size among the entries
     * [entriesUnderWithExtensions] would return for [directory]
     * and [extensions]. Null for an unsafe directory query, zero
     * when nothing matches.
     */
    fun minContentSizeUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Long? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return entries.minOfOrNull { it.contentSize } ?: 0L
    }

    /**
     * The smallest entry [entriesUnderWithExtensions] would return
     * for [directory] and [extensions] itself. Ties resolve to the
     * first path in case-insensitive order. Null when nothing
     * matches, and null for an unsafe directory query.
     */
    fun smallestEntryUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): RgssArchiveEntry? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return entries.minByOrNull { it.contentSize }
    }

    /**
     * Mean content size of every entry below [directory] (root ""
     * or "." means the whole archive), for estimating a typical
     * file in a folder tree. Zero when nothing lives there; null
     * for an unsafe directory query.
     */
    fun averageContentSizeUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        if (entries.isEmpty()) return 0.0
        return entries.sumOf { it.contentSize }.toDouble() / entries.size
    }

    /**
     * Mean content size of the entries [entriesUnderWithExtensions]
     * would return for [directory] and [extensions]. Zero when
     * nothing matches; null for an unsafe directory query.
     */
    fun averageContentSizeUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        if (entries.isEmpty()) return 0.0
        return entries.sumOf { it.contentSize }.toDouble() / entries.size
    }

    /**
     * Median content size of the direct file entries inside
     * [directory] (subdirectory contents excluded), resistant to
     * one huge file skewing a typical-size estimate. Zero when no
     * file lives there; null for an unsafe directory query.
     */
    fun medianChildFileSize(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return medianSize(files)
    }

    /**
     * Median content size of the direct file entries inside
     * [directory] whose name ends in one of [extensions]. Zero
     * when nothing matches; null for an unsafe directory query.
     */
    fun medianChildFileSizeWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return medianSize(files)
    }

    /**
     * Median content size of every entry below [directory] (root ""
     * or "." means the whole archive), resistant to one huge file
     * skewing a typical-size estimate for a folder tree. Zero when
     * nothing lives there; null for an unsafe directory query.
     */
    fun medianContentSizeUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return medianSize(entries)
    }

    /**
     * Median content size of the entries
     * [entriesUnderWithExtensions] would return for [directory]
     * and [extensions]. Zero when nothing matches; null for an
     * unsafe directory query.
     */
    fun medianContentSizeUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return medianSize(entries)
    }

    /**
     * Spread (largest minus smallest) of the direct file sizes
     * inside [directory] (subdirectory contents excluded), for
     * judging how uniform one folder level is. Zero when fewer
     * than two files live there; null for an unsafe directory
     * query.
     */
    fun childFileSizeRange(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Long? {
        val files = childFiles(index, directory) ?: return null
        return sizeRange(files)
    }

    /**
     * Spread of the direct file sizes inside [directory] whose
     * name ends in one of [extensions]. Zero when fewer than two
     * files match; null for an unsafe directory query.
     */
    fun childFileSizeRangeWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Long? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeRange(files)
    }

    /**
     * Spread (largest minus smallest) of every entry size below
     * [directory] (root "" or "." means the whole archive), for
     * judging how uniform a folder tree is. Zero when fewer than
     * two entries live there; null for an unsafe directory query.
     */
    fun contentSizeRangeUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Long? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeRange(entries)
    }

    /**
     * Spread of the entry sizes [entriesUnderWithExtensions]
     * would return for [directory] and [extensions]. Zero when
     * fewer than two entries match; null for an unsafe directory
     * query.
     */
    fun contentSizeRangeUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Long? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeRange(entries)
    }

    /**
     * Population variance of the direct file sizes inside
     * [directory] (subdirectory contents excluded), for judging
     * how uneven one folder level is beyond its spread. Zero
     * when fewer than two files live there; null for an unsafe
     * directory query.
     */
    fun childFileSizeVariance(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeVariance(files)
    }

    /**
     * Population variance of the direct file sizes inside
     * [directory] whose name ends in one of [extensions]. Zero
     * when fewer than two files match; null for an unsafe
     * directory query.
     */
    fun childFileSizeVarianceWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeVariance(files)
    }

    /**
     * Population variance of every entry size below [directory]
     * (root "" or "." means the whole archive), for judging how
     * uneven a folder tree is beyond its spread. Zero when
     * fewer than two entries live there; null for an unsafe
     * directory query.
     */
    fun contentSizeVarianceUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeVariance(entries)
    }

    /**
     * Population variance of the entry sizes
     * [entriesUnderWithExtensions] would return for [directory]
     * and [extensions]. Zero when fewer than two entries match;
     * null for an unsafe directory query.
     */
    fun contentSizeVarianceUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeVariance(entries)
    }

    /**
     * Population standard deviation of the direct file sizes
     * inside [directory] (subdirectory contents excluded), in
     * bytes, for judging typical deviation from the mean size.
     * Zero when fewer than two files live there; null for an
     * unsafe directory query.
     */
    fun childFileSizeStdDev(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return Math.sqrt(sizeVariance(files))
    }

    /**
     * Population standard deviation of the direct file sizes
     * inside [directory] whose name ends in one of [extensions].
     * Zero when fewer than two files match; null for an unsafe
     * directory query.
     */
    fun childFileSizeStdDevWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return Math.sqrt(sizeVariance(files))
    }

    /**
     * Population standard deviation of every entry size below
     * [directory] (root "" or "." means the whole archive), in
     * bytes. Zero when fewer than two entries live there; null
     * for an unsafe directory query.
     */
    fun contentSizeStdDevUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return Math.sqrt(sizeVariance(entries))
    }

    /**
     * Population standard deviation of the entry sizes
     * [entriesUnderWithExtensions] would return for [directory]
     * and [extensions]. Zero when fewer than two entries match;
     * null for an unsafe directory query.
     */
    fun contentSizeStdDevUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return Math.sqrt(sizeVariance(entries))
    }

    /**
     * Mean absolute deviation of the direct file sizes inside
     * [directory] (subdirectory contents excluded), in bytes,
     * for judging typical distance from the mean size without
     * squaring. Zero when fewer than two files live there; null
     * for an unsafe directory query.
     */
    fun childFileSizeMeanAbsDev(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeMeanAbsDev(files)
    }

    /**
     * Mean absolute deviation of the direct file sizes inside
     * [directory] whose name ends in one of [extensions]. Zero
     * when fewer than two files match; null for an unsafe
     * directory query.
     */
    fun childFileSizeMeanAbsDevWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeMeanAbsDev(files)
    }

    /**
     * Mean absolute deviation of every entry size below
     * [directory] (root "" or "." means the whole archive), in
     * bytes. Zero when fewer than two entries live there; null
     * for an unsafe directory query.
     */
    fun contentSizeMeanAbsDevUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeMeanAbsDev(entries)
    }

    /**
     * Mean absolute deviation of the entry sizes
     * [entriesUnderWithExtensions] would return for [directory]
     * and [extensions]. Zero when fewer than two entries match;
     * null for an unsafe directory query.
     */
    fun contentSizeMeanAbsDevUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeMeanAbsDev(entries)
    }

    /**
     * Coefficient of variation (population standard deviation
     * divided by mean) of the direct file sizes inside
     * [directory], unitless, for comparing size spread across
     * levels with different typical sizes. Zero when fewer than
     * two files live there or the mean is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeCoeffVar(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeCoeffVar(files)
    }

    /**
     * Coefficient of variation of the direct file sizes inside
     * [directory] whose name ends in one of [extensions]. Zero
     * when fewer than two files match or the mean is zero; null
     * for an unsafe directory query.
     */
    fun childFileSizeCoeffVarWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeCoeffVar(files)
    }

    /**
     * Coefficient of variation of every entry size below
     * [directory] (root "" or "." means the whole archive),
     * unitless. Zero when fewer than two entries live there or
     * the mean is zero; null for an unsafe directory query.
     */
    fun contentSizeCoeffVarUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeCoeffVar(entries)
    }

    /**
     * Coefficient of variation of the entry sizes
     * [entriesUnderWithExtensions] would return for [directory]
     * and [extensions]. Zero when fewer than two entries match
     * or the mean is zero; null for an unsafe directory query.
     */
    fun contentSizeCoeffVarUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeCoeffVar(entries)
    }

/**
     * Population skewness (standardized third central moment) of
     * the direct file sizes inside [directory], unitless, for
     * judging whether a few large files dominate one level.
     * Positive means a long tail of large files. Zero when fewer
     * than two files live there or all sizes are equal; null for
     * an unsafe directory query.
     */
    fun childFileSizeSkewness(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeSkewness(files)
    }

    /**
     * Population skewness of the direct file sizes inside
     * [directory] whose name ends in one of [extensions]. Zero
     * when fewer than two files match or all sizes are equal;
     * null for an unsafe directory query.
     */
    fun childFileSizeSkewnessWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeSkewness(files)
    }

    /**
     * Population skewness of every entry size below [directory]
     * (root "" or "." means the whole archive), unitless. Zero
     * when fewer than two entries live there or all sizes are
     * equal; null for an unsafe directory query.
     */
    fun contentSizeSkewnessUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeSkewness(entries)
    }

    /**
     * Population skewness of the entry sizes
     * [entriesUnderWithExtensions] would return for [directory]
     * and [extensions]. Zero when fewer than two entries match
     * or all sizes are equal; null for an unsafe directory
     * query.
     */
    fun contentSizeSkewnessUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeSkewness(entries)
    }

    /**
     * Population excess kurtosis of the direct file sizes
     * inside [directory], unitless. Zero when fewer than two
     * files live there or all sizes are equal; null for an
     * unsafe directory query.
     */
    fun childFileSizeKurtosis(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeKurtosis(files)
    }

    /**
     * Population excess kurtosis of the direct file sizes
     * inside [directory] whose name ends in one of
     * [extensions]. Zero when fewer than two files match or
     * all sizes are equal; null for an unsafe directory query.
     */
    fun childFileSizeKurtosisWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeKurtosis(files)
    }

    /**
     * Population excess kurtosis of every entry size below
     * [directory] (root "" or "." means the whole archive),
     * unitless. Zero when fewer than two entries live there
     * or all sizes are equal; null for an unsafe directory
     * query.
     */
    fun contentSizeKurtosisUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeKurtosis(entries)
    }

    /**
     * Population excess kurtosis of the entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when fewer than two
     * entries match or all sizes are equal; null for an
     * unsafe directory query.
     */
    fun contentSizeKurtosisUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeKurtosis(entries)
    }

    /**
     * Interquartile range (75th minus 25th percentile, linear
     * interpolation) of the direct file sizes inside
     * [directory], in bytes. Zero when fewer than two files
     * live there; null for an unsafe directory query.
     */
    fun childFileSizeIqr(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeIqr(files)
    }

    /**
     * Interquartile range of the direct file sizes inside
     * [directory] whose name ends in one of [extensions].
     * Zero when fewer than two files match; null for an
     * unsafe directory query.
     */
    fun childFileSizeIqrWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeIqr(files)
    }

    /**
     * Interquartile range of every entry size below
     * [directory] (root "" or "." means the whole archive),
     * in bytes. Zero when fewer than two entries live there;
     * null for an unsafe directory query.
     */
    fun contentSizeIqrUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeIqr(entries)
    }

    /**
     * Interquartile range of the entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when fewer than two
     * entries match; null for an unsafe directory query.
     */
    fun contentSizeIqrUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeIqr(entries)
    }

    /**
     * Median absolute deviation from the median of the
     * direct file sizes inside [directory], in bytes. Zero
     * when fewer than two files live there; null for an
     * unsafe directory query.
     */
    fun childFileSizeMedianAbsDev(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeMedianAbsDev(files)
    }

    /**
     * Median absolute deviation of the direct file sizes
     * inside [directory] whose name ends in one of
     * [extensions]. Zero when fewer than two files match;
     * null for an unsafe directory query.
     */
    fun childFileSizeMedianAbsDevWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeMedianAbsDev(files)
    }

    /**
     * Median absolute deviation of every entry size below
     * [directory] (root "" or "." means the whole archive),
     * in bytes. Zero when fewer than two entries live
     * there; null for an unsafe directory query.
     */
    fun contentSizeMedianAbsDevUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeMedianAbsDev(entries)
    }

    /**
     * Median absolute deviation of the entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when fewer than
     * two entries match; null for an unsafe directory
     * query.
     */
    fun contentSizeMedianAbsDevUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeMedianAbsDev(entries)
    }

    /**
     * Gini coefficient (0 = equal, approaching 1 = one file
     * holds nearly all bytes) of the direct file sizes inside
     * [directory]. Zero when fewer than two files live there
     * or their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeGini(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeGini(files)
    }

    /**
     * Gini coefficient of the direct file sizes inside
     * [directory] whose name ends in one of [extensions].
     * Zero when fewer than two files match or their total
     * size is zero; null for an unsafe directory query.
     */
    fun childFileSizeGiniWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeGini(files)
    }

    /**
     * Gini coefficient of every entry size below [directory]
     * (root "" or "." means the whole archive). Zero when
     * fewer than two entries live there or their total size
     * is zero; null for an unsafe directory query.
     */
    fun contentSizeGiniUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeGini(entries)
    }

    /**
     * Gini coefficient of the entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when fewer than two
     * entries match or their total size is zero; null for an
     * unsafe directory query.
     */
    fun contentSizeGiniUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeGini(entries)
    }

    /**
     * Herfindahl index (sum of squared byte shares; near
     * 1/n when equal, near 1 when one file holds nearly all
     * bytes) of the direct file sizes inside [directory].
     * Zero when fewer than two files live there or their
     * total size is zero; null for an unsafe directory query.
     */
    fun childFileSizeHerfindahl(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeHerfindahl(files)
    }

    /**
     * Herfindahl index of the direct file sizes inside
     * [directory] whose name ends in one of [extensions].
     * Zero when fewer than two files match or their total
     * size is zero; null for an unsafe directory query.
     */
    fun childFileSizeHerfindahlWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeHerfindahl(files)
    }

    /**
     * Herfindahl index of every entry size below [directory]
     * (root "" or "." means the whole archive). Zero when
     * fewer than two entries live there or their total size
     * is zero; null for an unsafe directory query.
     */
    fun contentSizeHerfindahlUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeHerfindahl(entries)
    }

    /**
     * Herfindahl index of the entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when fewer than
     * two entries match or their total size is zero; null
     * for an unsafe directory query.
     */
    fun contentSizeHerfindahlUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeHerfindahl(entries)
    }

    /**
     * Shannon entropy, in bits, of the byte shares of the
     * direct file sizes inside [directory] (near log2 of the
     * file count when equal, near 0 when one file holds
     * nearly all bytes). Zero when fewer than two files live
     * there or their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeEntropy(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeEntropy(files)
    }

    /**
     * Shannon entropy, in bits, of the byte shares of the
     * direct file sizes inside [directory] whose name ends
     * in one of [extensions]. Zero when fewer than two files
     * match or their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeEntropyWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeEntropy(files)
    }

    /**
     * Shannon entropy, in bits, of the byte shares of every
     * entry size below [directory] (root "" or "." means the
     * whole archive). Zero when fewer than two entries live
     * there or their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeEntropyUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeEntropy(entries)
    }

    /**
     * Shannon entropy, in bits, of the byte shares of the
     * entry sizes [entriesUnderWithExtensions] would return
     * for [directory] and [extensions]. Zero when fewer than
     * two entries match or their total size is zero; null
     * for an unsafe directory query.
     */
    fun contentSizeEntropyUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeEntropy(entries)
    }

    /**
     * Largest byte share (0..1) among the direct file sizes
     * inside [directory]. Zero when no file lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeTopShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeTopShare(files)
    }

    /**
     * Largest byte share among the direct file sizes inside
     * [directory] whose name ends in one of [extensions].
     * Zero when no file matches or their total size is
     * zero; null for an unsafe directory query.
     */
    fun childFileSizeTopShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeTopShare(files)
    }

    /**
     * Largest byte share among every entry size below
     * [directory] (root "" or "." means the whole archive).
     * Zero when no entry lives there or their total size is
     * zero; null for an unsafe directory query.
     */
    fun contentSizeTopShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeTopShare(entries)
    }

    /**
     * Largest byte share among the entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when no entry
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun contentSizeTopShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeTopShare(entries)
    }

    /**
     * Combined byte share (0..1) of the two largest direct
     * file sizes inside [directory]. Zero when no file lives
     * there or their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeTopTwoShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeTopTwoShare(files)
    }

    /**
     * Combined byte share of the two largest direct file
     * sizes inside [directory] whose name ends in one of
     * [extensions]. Zero when no file matches or their total
     * size is zero; null for an unsafe directory query.
     */
    fun childFileSizeTopTwoShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeTopTwoShare(files)
    }

    /**
     * Combined byte share of the two largest entry sizes
     * below [directory] (root "" or "." means the whole
     * archive). Zero when no entry lives there or their
     * total size is zero; null for an unsafe directory query.
     */
    fun contentSizeTopTwoShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeTopTwoShare(entries)
    }

    /**
     * Combined byte share of the two largest entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when no entry
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun contentSizeTopTwoShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeTopTwoShare(entries)
    }

    /**
     * Smallest byte share (0..1) among the direct file sizes
     * inside [directory]. Zero when no file lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeBottomShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBottomShare(files)
    }

    /**
     * Smallest byte share among the direct file sizes inside
     * [directory] whose name ends in one of [extensions].
     * Zero when no file matches or their total size is
     * zero; null for an unsafe directory query.
     */
    fun childFileSizeBottomShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBottomShare(files)
    }

    /**
     * Smallest byte share among every entry size below
     * [directory] (root "" or "." means the whole archive).
     * Zero when no entry lives there or their total size is
     * zero; null for an unsafe directory query.
     */
    fun contentSizeBottomShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBottomShare(entries)
    }

    /**
     * Smallest byte share among the entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when no entry
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun contentSizeBottomShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBottomShare(entries)
    }

    /**
     * Combined byte share (0..1) of the two smallest direct
     * file sizes inside [directory]. Zero when no file lives
     * there or their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeBottomTwoShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBottomTwoShare(files)
    }

    /**
     * Combined byte share (0..1) of the two smallest direct file
     * sizes inside [directory] whose name ends in one of
     * [extensions]. Zero when no file matches or their total
     * size is zero; null for an unsafe directory query.
     */
    fun childFileSizeBottomTwoShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBottomTwoShare(files)
    }

    /**
     * Combined byte share of the two smallest entry sizes
     * below [directory] (root "" or "." means the whole
     * archive). Zero when no entry lives there or their
     * total size is zero; null for an unsafe directory
     * query.
     */
    fun contentSizeBottomTwoShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBottomTwoShare(entries)
    }

    /**
     * Combined byte share of the two smallest entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when no entry
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun contentSizeBottomTwoShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBottomTwoShare(entries)
    }

    /**
     * Combined byte share (0..1) of the three largest direct
     * file sizes inside [directory]. Zero when no file lives
     * there or their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeTopThreeShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeTopThreeShare(files)
    }

    /**
     * Combined byte share (0..1) of the three largest direct file
     * sizes inside [directory] whose name ends in one of
     * [extensions]. Zero when no file matches or their total
     * size is zero; null for an unsafe directory query.
     */
    fun childFileSizeTopThreeShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeTopThreeShare(files)
    }

    /**
     * Combined byte share of the three largest entry sizes
     * below [directory] (root "" or "." means the whole
     * archive). Zero when no entry lives there or their
     * total size is zero; null for an unsafe directory
     * query.
     */
    fun contentSizeTopThreeShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeTopThreeShare(entries)
    }

    /**
     * Combined byte share of the three largest entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when no entry
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun contentSizeTopThreeShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeTopThreeShare(entries)
    }

    /**
     * Combined byte share (0..1) of the three smallest direct
     * file sizes inside [directory]. Zero when no file lives
     * there or their total size is zero; null for an unsafe
     * directory query.
     */
    fun childFileSizeBottomThreeShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBottomThreeShare(files)
    }

    /**
     * Combined byte share (0..1) of the three smallest direct file
     * sizes inside [directory] whose name ends in one of
     * [extensions]. Zero when no file matches or their total
     * size is zero; null for an unsafe directory query.
     */
    fun childFileSizeBottomThreeShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBottomThreeShare(files)
    }

    /**
     * Combined byte share of the three smallest entry sizes
     * below [directory] (root "" or "." means the whole
     * archive). Zero when no entry lives there or their
     * total size is zero; null for an unsafe directory
     * query.
     */
    fun contentSizeBottomThreeShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBottomThreeShare(entries)
    }

    /**
     * Combined byte share of the three smallest entry sizes
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when no entry
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun contentSizeBottomThreeShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBottomThreeShare(entries)
    }

    /**
     * Byte-size range (largest minus smallest) as a share
     * (0..1) of the total direct file size inside
     * [directory]. Zero when no file lives there or their
     * total size is zero; null for an unsafe directory
     * query.
     */
    fun childFileSizeRangeShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeRangeShare(files)
    }

    /**
     * Byte-size range as a share (0..1) of the total direct
     * file size inside [directory] for files whose name ends
     * in one of [extensions]. Zero when no file matches or
     * their total size is zero; null for an unsafe directory
     * query.
     */
    fun childFileSizeRangeShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeRangeShare(files)
    }

    /**
     * Byte-size range as a share of the total entry size
     * below [directory] (root "" or "." means the whole
     * archive). Zero when no entry lives there or their
     * total size is zero; null for an unsafe directory
     * query.
     */
    fun contentSizeRangeShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeRangeShare(entries)
    }

    /**
     * Byte-size range as a share of the total size of the
     * entries [entriesUnderWithExtensions] would return for
     * [directory] and [extensions]. Zero when no entry
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun contentSizeRangeShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeRangeShare(entries)
    }


    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is strictly above the mean direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveMeanShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveMeanShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is strictly above the mean matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveMeanShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveMeanShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is strictly above the mean
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveMeanShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveMeanShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is strictly above the mean
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveMeanShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveMeanShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is strictly below the mean direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowMeanShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowMeanShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is strictly below the mean matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowMeanShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowMeanShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is strictly below the mean
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowMeanShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowMeanShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is strictly below the mean
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowMeanShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowMeanShare(entries)
    }



    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is strictly above the median direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveMedianShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveMedianShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is strictly above the median matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveMedianShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveMedianShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is strictly above the median
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveMedianShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveMedianShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is strictly above the median
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveMedianShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveMedianShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is strictly below the median direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowMedianShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowMedianShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is strictly below the median matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowMedianShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowMedianShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is strictly below the median
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowMedianShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowMedianShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is strictly below the median
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowMedianShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowMedianShare(entries)
    }


    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the mean direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveMeanShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveMeanShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the mean matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveMeanShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveMeanShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the mean
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveMeanShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveMeanShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the mean
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveMeanShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveMeanShare(entries)
    }


    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the mean direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowMeanShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowMeanShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the mean matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowMeanShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowMeanShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the mean
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowMeanShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowMeanShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the mean
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowMeanShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowMeanShare(entries)
    }


    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the median direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveMedianShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveMedianShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the median matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveMedianShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveMedianShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the median
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveMedianShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveMedianShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the median
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveMedianShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveMedianShare(entries)
    }


    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the median direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowMedianShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowMedianShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the median matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowMedianShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowMedianShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the median
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowMedianShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowMedianShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the median
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowMedianShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowMedianShare(entries)
    }



    private fun sizeAtOrAboveMeanShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val mean = total / entries.size
        val matched = entries.filter {
            it.contentSize.toDouble() >= mean
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowMeanShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val mean = total / entries.size
        val matched = entries.filter {
            it.contentSize.toDouble() <= mean
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveMedianShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val median = medianSize(entries)
        val matched = entries.filter {
            it.contentSize.toDouble() >= median
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowMedianShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val median = medianSize(entries)
        val matched = entries.filter {
            it.contentSize.toDouble() <= median
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size equals the mean direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtMeanShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtMeanShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * equals the mean matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtMeanShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtMeanShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size equals the mean
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtMeanShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtMeanShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size equals the mean
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtMeanShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtMeanShare(entries)
    }


    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size equals the median direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtMedianShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtMedianShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * equals the median matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtMedianShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtMedianShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size equals the median
     * entry size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtMedianShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtMedianShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size equals the median
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtMedianShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtMedianShare(entries)
    }



    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the mean direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtMeanShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtMeanShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the mean matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtMeanShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtMeanShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the mean entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtMeanShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtMeanShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the mean
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtMeanShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtMeanShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the median direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtMedianShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtMedianShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the median matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtMedianShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtMedianShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the median entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtMedianShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtMedianShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the median
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtMedianShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtMedianShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the first-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveFirstQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveFirstQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the first-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveFirstQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveFirstQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the first-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveFirstQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveFirstQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the first-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveFirstQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveFirstQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the first-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowFirstQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowFirstQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the first-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowFirstQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowFirstQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the first-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowFirstQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowFirstQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the first-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowFirstQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowFirstQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the third-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveThirdQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveThirdQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the third-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveThirdQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveThirdQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the third-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveThirdQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveThirdQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the third-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveThirdQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveThirdQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the third-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowThirdQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowThirdQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the third-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowThirdQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowThirdQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the third-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowThirdQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowThirdQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the third-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowThirdQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowThirdQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the first-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveFirstQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveFirstQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the first-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveFirstQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveFirstQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the first-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveFirstQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveFirstQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the first-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveFirstQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveFirstQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the first-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowFirstQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowFirstQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the first-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowFirstQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowFirstQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the first-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowFirstQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowFirstQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the first-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowFirstQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowFirstQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the third-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveThirdQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveThirdQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the third-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveThirdQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveThirdQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the third-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveThirdQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveThirdQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the third-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveThirdQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveThirdQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the third-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowThirdQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowThirdQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the third-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowThirdQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowThirdQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the third-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowThirdQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowThirdQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the third-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowThirdQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowThirdQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the first-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtFirstQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtFirstQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the first-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtFirstQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtFirstQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the first-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtFirstQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtFirstQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the first-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtFirstQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtFirstQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the third-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtThirdQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtThirdQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the third-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtThirdQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtThirdQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the third-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtThirdQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtThirdQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the third-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtThirdQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtThirdQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the first-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtFirstQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtFirstQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the first-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtFirstQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtFirstQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the first-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtFirstQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtFirstQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the first-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtFirstQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtFirstQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the third-quartile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtThirdQuartileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtThirdQuartileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the third-quartile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtThirdQuartileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtThirdQuartileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the third-quartile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtThirdQuartileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtThirdQuartileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the third-quartile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtThirdQuartileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtThirdQuartileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the tenth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveTenthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveTenthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the tenth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveTenthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveTenthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the tenth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveTenthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveTenthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the tenth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveTenthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveTenthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the tenth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowTenthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowTenthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the tenth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowTenthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowTenthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the tenth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowTenthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowTenthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the tenth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowTenthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowTenthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninetieth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetiethPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetiethPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninetieth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetiethPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetiethPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninetieth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetiethPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetiethPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninetieth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetiethPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetiethPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninetieth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetiethPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetiethPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninetieth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetiethPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetiethPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninetieth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetiethPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetiethPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninetieth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetiethPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetiethPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the tenth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveTenthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveTenthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the tenth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveTenthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveTenthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the tenth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveTenthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveTenthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the tenth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveTenthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveTenthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the tenth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowTenthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowTenthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the tenth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowTenthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowTenthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the tenth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowTenthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowTenthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the tenth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowTenthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowTenthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninetieth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetiethPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetiethPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninetieth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetiethPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetiethPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninetieth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetiethPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetiethPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninetieth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetiethPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetiethPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninetieth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetiethPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetiethPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninetieth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetiethPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetiethPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninetieth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetiethPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetiethPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninetieth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetiethPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetiethPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the tenth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtTenthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtTenthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the tenth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtTenthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtTenthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the tenth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtTenthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtTenthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the tenth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtTenthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtTenthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninetieth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetiethPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetiethPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninetieth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetiethPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetiethPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninetieth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetiethPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetiethPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninetieth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetiethPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetiethPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the tenth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtTenthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtTenthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the tenth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtTenthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtTenthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the tenth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtTenthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtTenthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the tenth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtTenthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtTenthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninetieth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetiethPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetiethPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninetieth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetiethPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetiethPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninetieth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetiethPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetiethPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninetieth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetiethPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetiethPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetyFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetyFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetyFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetyFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetyFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetyFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtFifthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-fifth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetyFifthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-fifth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetyFifthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyFifthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-fifth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyFifthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetyFifthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-fifth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyFifthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyFifthPercentileShare(entries)
    }
    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the first-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the first-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the first-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the first-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the first-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the first-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the first-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the first-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the first-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the first-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the first-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the first-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the first-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the first-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the first-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the first-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the first-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the first-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the first-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the first-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the first-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the first-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the first-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the first-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyNinthPercentileShare(entries)
    }





    private fun sizeAtMeanShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val mean = total / entries.size
        val matched = entries.filter {
            it.contentSize.toDouble() == mean
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtMedianShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val median = medianSize(entries)
        val matched = entries.filter {
            it.contentSize.toDouble() == median
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtMeanShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = total / entries.size
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtMedianShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = medianSize(entries)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveFirstQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowFirstQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveThirdQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.75)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowThirdQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.75)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun percentileSize(
        entries: List<RgssArchiveEntry>,
        p: Double,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val sizes = entries.map { it.contentSize.toDouble() }.sorted()
        val pos = p * (sizes.size - 1)
        val lower = pos.toInt()
        val fraction = pos - lower
        val upper = minOf(lower + 1, sizes.size - 1)
        return sizes[lower] +
            fraction * (sizes[upper] - sizes[lower])
    }

    private fun sizeAtOrAboveFirstQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowFirstQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrAboveThirdQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.75)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowThirdQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.75)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtFirstQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtThirdQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.75)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtFirstQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtThirdQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.75)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveSecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveSecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveSecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveSecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveSecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveSecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveSecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveSecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowSecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowSecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowSecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowSecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowSecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowSecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowSecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowSecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetyEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetyEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetyEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetyEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveSecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveSecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveSecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveSecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveSecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveSecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveSecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveSecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowSecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowSecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowSecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowSecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowSecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowSecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowSecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowSecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtSecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtSecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtSecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtSecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtSecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtSecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtSecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtSecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetyEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetyEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtSecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtSecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtSecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtSecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtSecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtSecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtSecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtSecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetyEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetyEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetyEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyEighthPercentileShare(entries)
    }



    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetySeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetySeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetySeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetySeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetySeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetySeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetySeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetySeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetySeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetySeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetySeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetySeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetySeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetySeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetySeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetySeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetySeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetySeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetySeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetySeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetySeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetySeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetySeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetySeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetySeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetySeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetySeventhPercentileShare(entries)
    }


    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetySixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetySixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetySixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetySixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetySixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetySixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetySixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetySixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetySixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetySixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetySixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetySixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetySixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetySixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetySixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetySixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetySixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetySixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetySixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetySixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetySixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetySixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetySixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetySixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetySixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetySixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetySixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetySixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetySixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetySixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetySixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetySixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetySixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetySixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetySixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetySixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetySixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetySixthPercentileShare(entries)
    }


    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveSixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveSixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveSixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveSixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveSixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveSixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveSixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveSixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowSixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowSixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowSixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowSixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowSixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowSixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowSixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowSixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetyFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetyFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetyFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetyFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveSixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveSixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveSixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveSixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveSixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveSixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveSixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveSixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowSixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowSixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowSixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowSixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowSixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowSixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowSixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowSixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtSixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtSixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtSixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtSixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtSixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtSixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtSixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtSixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetyFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetyFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the sixth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtSixthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtSixthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the sixth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtSixthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtSixthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the sixth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtSixthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtSixthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the sixth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtSixthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtSixthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-fourth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetyFourthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-fourth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetyFourthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyFourthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-fourth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyFourthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-fourth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyFourthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyFourthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveSeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveSeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveSeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveSeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveSeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveSeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveSeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveSeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowSeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowSeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowSeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowSeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowSeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowSeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowSeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowSeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetyThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetyThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetyThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetyThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveSeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveSeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveSeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveSeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveSeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveSeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveSeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveSeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowSeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowSeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowSeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowSeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowSeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowSeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowSeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowSeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtSeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtSeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtSeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtSeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtSeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtSeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtSeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtSeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetyThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetyThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the seventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtSeventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtSeventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the seventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtSeventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtSeventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the seventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtSeventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtSeventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the seventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtSeventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtSeventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-third-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetyThirdPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-third-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetyThirdPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyThirdPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-third-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyThirdPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-third-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyThirdPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyThirdPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetySecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetySecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetySecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetySecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetySecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetySecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetySecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetySecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetySecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetySecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetySecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetySecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetySecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetySecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetySecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetySecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetySecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetySecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetySecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetySecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetySecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetySecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetySecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetySecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetySecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetySecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetySecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetySecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetySecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetySecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtEighthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtEighthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtEighthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtEighthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtEighthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtEighthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtEighthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtEighthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetySecondPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetySecondPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetySecondPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetySecondPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetySecondPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetySecondPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetySecondPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetySecondPercentileShare(entries)
    }

    private fun sizeAboveSecondQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowSecondQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrAboveSecondQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowSecondQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtSecondQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtSecondQuartileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.25)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveTenthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.10)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowTenthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.10)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveNinetiethPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.90)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowNinetiethPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.90)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveTenthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.10)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowTenthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.10)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveNinetiethPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.90)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowNinetiethPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.90)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtTenthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.10)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtNinetiethPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.90)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtTenthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.10)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtNinetiethPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.90)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.05)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.05)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveNinetyFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.95)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowNinetyFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.95)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.05)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.05)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveNinetyFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.95)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowNinetyFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.95)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.05)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtNinetyFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.95)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.05)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtNinetyFifthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.95)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.01)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.01)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveNinetyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.99)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowNinetyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.99)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.01)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.01)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveNinetyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.99)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowNinetyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.99)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.01)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtNinetyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.99)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.01)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtNinetyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.99)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }



    private fun sizeAboveSecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.02)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowSecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.02)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveNinetyEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.98)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowNinetyEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.98)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveSecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.02)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowSecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.02)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveNinetyEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.98)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowNinetyEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.98)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtSecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.02)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtNinetyEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.98)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtSecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.02)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtNinetyEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.98)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }




    private fun sizeAboveThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.03)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.03)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveNinetySeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.97)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowNinetySeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.97)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.03)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.03)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveNinetySeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.97)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowNinetySeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.97)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.03)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtNinetySeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.97)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.03)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtNinetySeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.97)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.04)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.04)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveNinetySixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.96)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowNinetySixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.96)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.04)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.04)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveNinetySixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.96)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowNinetySixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.96)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.04)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtNinetySixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.96)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.04)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtNinetySixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.96)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveSixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.06)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowSixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.06)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveNinetyFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.94)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowNinetyFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.94)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveSixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.06)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowSixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.06)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveNinetyFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.94)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowNinetyFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.94)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtSixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.06)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtNinetyFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.94)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtSixthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.06)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtNinetyFourthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.94)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveSeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.07)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowSeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.07)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAboveNinetyThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.93)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeBelowNinetyThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.93)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveSeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.07)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowSeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.07)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrAboveNinetyThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.93)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtOrBelowNinetyThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.93)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtSeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.07)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeAtNinetyThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.93)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtSeventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.07)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }


    private fun sizeNotAtNinetyThirdPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.93)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.08)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.08)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveNinetySecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.92)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowNinetySecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.92)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrAboveEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.08)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.08)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrAboveNinetySecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.92)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowNinetySecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.92)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.08)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtNinetySecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.92)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtEighthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.08)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtNinetySecondPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.92)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveMedianShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val median = medianSize(entries)
        val above = entries.filter {
            it.contentSize.toDouble() > median
        }.sumOf { it.contentSize }
        return above.toDouble() / total
    }

    private fun sizeBelowMedianShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val median = medianSize(entries)
        val below = entries.filter {
            it.contentSize.toDouble() < median
        }.sumOf { it.contentSize }
        return below.toDouble() / total
    }

    private fun sizeAboveMeanShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val mean = total / entries.size
        val above = entries.filter {
            it.contentSize.toDouble() > mean
        }.sumOf { it.contentSize }
        return above.toDouble() / total
    }

    private fun sizeBelowMeanShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val mean = total / entries.size
        val below = entries.filter {
            it.contentSize.toDouble() < mean
        }.sumOf { it.contentSize }
        return below.toDouble() / total
    }

    private fun sizeBottomThreeShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val bottomThree = entries.map { it.contentSize }
            .sorted().take(3).sum()
        return bottomThree.toDouble() / total
    }

    private fun sizeRangeShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val range = entries.maxOf { it.contentSize } -
            entries.minOf { it.contentSize }
        return range.toDouble() / total
    }

    private fun sizeBottomTwoShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val bottomTwo = entries.map { it.contentSize }
            .sorted().take(2).sum()
        return bottomTwo.toDouble() / total
    }

    private fun sizeTopThreeShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val topThree = entries.map { it.contentSize }
            .sortedDescending().take(3).sum()
        return topThree.toDouble() / total
    }

    private fun sizeBottomShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        return entries.minOf { it.contentSize }.toDouble() / total
    }

    private fun sizeTopTwoShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val topTwo = entries.map { it.contentSize }
            .sortedDescending().take(2).sum()
        return topTwo.toDouble() / total
    }

    private fun sizeTopShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        return entries.maxOf { it.contentSize }.toDouble() / total
    }

    private fun sizeEntropy(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.size < 2) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val log2 = kotlin.math.ln(2.0)
        return entries.sumOf {
            val share = it.contentSize.toDouble() / total
            if (share == 0.0) 0.0
            else -share * kotlin.math.ln(share) / log2
        }
    }

    private fun sizeHerfindahl(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.size < 2) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        return entries.sumOf {
            val share = it.contentSize.toDouble() / total
            share * share
        }
    }

    private fun sizeGini(entries: List<RgssArchiveEntry>): Double {
        if (entries.size < 2) return 0.0
        val sizes = entries.map { it.contentSize.toDouble() }.sorted()
        val total = sizes.sum()
        if (total == 0.0) return 0.0
        var weighted = 0.0
        for ((i, size) in sizes.withIndex()) {
            weighted += (i + 1) * size
        }
        val n = sizes.size.toDouble()
        return 2.0 * weighted / (n * total) - (n + 1.0) / n
    }

    private fun sizeIqr(entries: List<RgssArchiveEntry>): Double {
        if (entries.size < 2) return 0.0
        val sizes = entries.map { it.contentSize.toDouble() }.sorted()
        fun percentile(p: Double): Double {
            val pos = p * (sizes.size - 1)
            val lower = pos.toInt()
            val fraction = pos - lower
            val upper = minOf(lower + 1, sizes.size - 1)
            return sizes[lower] +
                fraction * (sizes[upper] - sizes[lower])
        }
        return percentile(0.75) - percentile(0.25)
    }

    private fun sizeMedianAbsDev(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.size < 2) return 0.0
        val sizes = entries.map { it.contentSize.toDouble() }.sorted()
        fun median(values: List<Double>): Double {
            val mid = values.size / 2
            return if (values.size % 2 == 1) {
                values[mid]
            } else {
                (values[mid - 1] + values[mid]) / 2.0
            }
        }
        val center = median(sizes)
        val deviations = sizes.map { kotlin.math.abs(it - center) }
            .sorted()
        return median(deviations)
    }

    private fun sizeKurtosis(entries: List<RgssArchiveEntry>): Double {
        if (entries.size < 2) return 0.0
        val mean = entries.sumOf { it.contentSize }.toDouble() /
            entries.size
        val variance = sizeVariance(entries)
        if (variance == 0.0) return 0.0
        val fourthMoment = entries.sumOf {
            val delta = it.contentSize.toDouble() - mean
            delta * delta * delta * delta
        } / entries.size
        return fourthMoment / (variance * variance) - 3.0
    }

    private fun sizeSkewness(entries: List<RgssArchiveEntry>): Double {
        if (entries.size < 2) return 0.0
        val mean = entries.sumOf { it.contentSize }.toDouble() /
            entries.size
        val variance = sizeVariance(entries)
        if (variance == 0.0) return 0.0
        val thirdMoment = entries.sumOf {
            val delta = it.contentSize.toDouble() - mean
            delta * delta * delta
        } / entries.size
        return thirdMoment / Math.pow(variance, 1.5)
    }

    private fun sizeCoeffVar(entries: List<RgssArchiveEntry>): Double {
        if (entries.size < 2) return 0.0
        val mean = entries.sumOf { it.contentSize }.toDouble() /
            entries.size
        if (mean == 0.0) return 0.0
        return Math.sqrt(sizeVariance(entries)) / mean
    }

    private fun sizeMeanAbsDev(entries: List<RgssArchiveEntry>): Double {
        if (entries.size < 2) return 0.0
        val mean = entries.sumOf { it.contentSize }.toDouble() /
            entries.size
        return entries.sumOf {
            Math.abs(it.contentSize.toDouble() - mean)
        } / entries.size
    }

    private fun sizeVariance(entries: List<RgssArchiveEntry>): Double {
        if (entries.size < 2) return 0.0
        val mean = entries.sumOf { it.contentSize }.toDouble() /
            entries.size
        return entries.sumOf {
            val delta = it.contentSize.toDouble() - mean
            delta * delta
        } / entries.size
    }

    private fun sizeRange(entries: List<RgssArchiveEntry>): Long {
        if (entries.size < 2) return 0L
        return entries.maxOf { it.contentSize } -
            entries.minOf { it.contentSize }
    }

    private fun medianSize(entries: List<RgssArchiveEntry>): Double {
        if (entries.isEmpty()) return 0.0
        val sizes = entries.map { it.contentSize }.sorted()
        val middle = sizes.size / 2
        return if (sizes.size % 2 == 1) {
            sizes[middle].toDouble()
        } else {
            (sizes[middle - 1].toDouble() + sizes[middle].toDouble()) / 2.0
        }
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveNinetyFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveNinetyFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveNinetyFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowNinetyFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowNinetyFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowNinetyFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveNinetyFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveNinetyFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowNinetyFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowNinetyFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtNinetyFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtNinetyFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtNinetyFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the eighth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the eighth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the eighth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the eighth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the ninety-second-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtNinetyFirstPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the ninety-second-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtNinetyFirstPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyFirstPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the ninety-second-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyFirstPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtNinetyFirstPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the ninety-second-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtNinetyFirstPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtNinetyFirstPercentileShare(entries)
    }

    private fun sizeAboveNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.09)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.09)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveNinetyFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.91)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowNinetyFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.91)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrAboveNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.09)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.09)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrAboveNinetyFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.91)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowNinetyFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.91)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.09)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtNinetyFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.91)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.09)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtNinetyFirstPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.91)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the eleventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveEleventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveEleventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the eleventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveEleventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveEleventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the eleventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveEleventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveEleventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the eleventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveEleventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveEleventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the eleventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowEleventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowEleventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the eleventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowEleventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowEleventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the eleventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowEleventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowEleventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the eleventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowEleventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowEleventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is above the eighty-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAboveEightyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAboveEightyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is above the eighty-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAboveEightyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveEightyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is above the eighty-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveEightyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAboveEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is above the eighty-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAboveEightyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAboveEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is below the eighty-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeBelowEightyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeBelowEightyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is below the eighty-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeBelowEightyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowEightyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is below the eighty-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowEightyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeBelowEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is below the eighty-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeBelowEightyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeBelowEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the eleventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveEleventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveEleventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the eleventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveEleventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveEleventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the eleventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveEleventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveEleventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the eleventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveEleventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveEleventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the eleventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowEleventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowEleventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the eleventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowEleventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowEleventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the eleventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowEleventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowEleventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the eleventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowEleventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowEleventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or above the eighty-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrAboveEightyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrAboveEightyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or above the eighty-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrAboveEightyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveEightyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or above the eighty-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveEightyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrAboveEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or above the eighty-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrAboveEightyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrAboveEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is at or below the eighty-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtOrBelowEightyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtOrBelowEightyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is at or below the eighty-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtOrBelowEightyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowEightyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is at or below the eighty-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowEightyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtOrBelowEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is at or below the eighty-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtOrBelowEightyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtOrBelowEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the eleventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtEleventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtEleventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the eleventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtEleventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtEleventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the eleventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtEleventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtEleventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the eleventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtEleventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtEleventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is equal to the eighty-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeAtEightyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeAtEightyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is equal to the eighty-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeAtEightyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtEightyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is equal to the eighty-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtEightyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeAtEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is equal to the eighty-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeAtEightyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeAtEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the eleventh-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtEleventhPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtEleventhPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the eleventh-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtEleventhPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtEleventhPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the eleventh-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtEleventhPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtEleventhPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the eleventh-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtEleventhPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtEleventhPercentileShare(entries)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose size is not equal to the eighty-ninth-percentile direct-file size. Zero when no
     * file lives there or their total size is zero; null for
     * an unsafe directory query.
     */
    fun childFileSizeNotAtEightyNinthPercentileShare(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val files = childFiles(index, directory) ?: return null
        return sizeNotAtEightyNinthPercentileShare(files)
    }

    /**
     * Byte share (0..1) of direct files inside [directory]
     * whose name ends in one of [extensions] and whose size
     * is not equal to the eighty-ninth-percentile matching-file size. Zero when no file
     * matches or their total size is zero; null for an
     * unsafe directory query.
     */
    fun childFileSizeNotAtEightyNinthPercentileShareWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val files = childFilesWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtEightyNinthPercentileShare(files)
    }

    /**
     * Byte share of entries below [directory] (root "" or
     * "." means the whole archive) whose size is not equal to the eighty-ninth-percentile entry
     * size there. Zero when no entry lives there or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtEightyNinthPercentileShareUnder(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
    ): Double? {
        val entries = entriesUnder(index, directory) ?: return null
        return sizeNotAtEightyNinthPercentileShare(entries)
    }

    /**
     * Byte share of the entries
     * [entriesUnderWithExtensions] would return for
     * [directory] and [extensions] whose size is not equal to the eighty-ninth-percentile
     * matching-entry size. Zero when no entry matches or
     * their total size is zero; null for an unsafe
     * directory query.
     */
    fun contentSizeNotAtEightyNinthPercentileShareUnderWithExtensions(
        index: Map<String, RgssArchiveEntry>,
        directory: String,
        extensions: List<String>,
    ): Double? {
        val entries = entriesUnderWithExtensions(
            index, directory, extensions) ?: return null
        return sizeNotAtEightyNinthPercentileShare(entries)
    }

    private fun sizeAboveEleventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.11)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowEleventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.11)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAboveEightyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.89)
        val matched = entries.filter {
            it.contentSize.toDouble() > threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeBelowEightyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.89)
        val matched = entries.filter {
            it.contentSize.toDouble() < threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrAboveEleventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.11)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowEleventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.11)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrAboveEightyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.89)
        val matched = entries.filter {
            it.contentSize.toDouble() >= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtOrBelowEightyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.89)
        val matched = entries.filter {
            it.contentSize.toDouble() <= threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtEleventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.11)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeAtEightyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.89)
        val matched = entries.filter {
            it.contentSize.toDouble() == threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtEleventhPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.11)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }

    private fun sizeNotAtEightyNinthPercentileShare(
        entries: List<RgssArchiveEntry>,
    ): Double {
        if (entries.isEmpty()) return 0.0
        val total = entries.sumOf { it.contentSize }.toDouble()
        if (total == 0.0) return 0.0
        val threshold = percentileSize(entries, 0.89)
        val matched = entries.filter {
            it.contentSize.toDouble() != threshold
        }.sumOf { it.contentSize }
        return matched.toDouble() / total
    }
}
