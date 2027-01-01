package io.github.ruanhuang.questruby

import java.nio.charset.Charset

/**
 * Sanitizes an entry path stored inside a user-supplied encrypted
 * archive before it is ever joined onto an extraction directory.
 *
 * Entry paths are raw bytes in the game's encoding (often Shift-JIS,
 * see docs/ARCHIVE-FORMAT.md). The bytes are decoded first and only
 * then split on `\`, because a Shift-JIS trail byte can equal the
 * backslash byte and must not become a separator.
 *
 * Returns a normalized relative path using `/` separators, or null
 * when the entry must be rejected: empty, absolute, drive-qualified,
 * containing a control character or a `:` (drive/ADS separator on
 * Windows-authored archives), escaping the root via `..`, or longer
 * than the filesystem can hold (a segment over 255 UTF-8 bytes, the
 * ext4/f2fs NAME_MAX, or a normalized path over 4096 characters,
 * PATH_MAX; such an entry could never be extracted or looked up on
 * Android, so it marks a corrupt or hostile table), or with a
 * segment ending in a dot or space (Windows strips those when a
 * game is authored, so "Data." and "Data" would be the same folder
 * there but different paths here: ambiguous, hence rejected), or a
 * segment whose base name is a Windows reserved device name (CON,
 * PRN, AUX, NUL, COM1-9, LPT1-9, with or without an extension: such
 * a name can never be a real file in a Windows-authored game, so it
 * marks a corrupt or hostile table), or containing a character
 * Windows forbids in file names (`<`, `>`, `"`, `|`, `?`, `*`;
 * `:` and control characters are rejected above, `/` and `\\` are
 * separators here). Fullwidth lookalikes (e.g. U+FF1F) are ordinary
 * characters and stay accepted.
 * `.` segments and duplicate separators are collapsed. Table parsing
 * and decryption are not implemented yet; this is the path-safety
 * half of archive support, usable on its own.
 */
object RgssArchivePath {

    private val SHIFT_JIS: Charset = Charset.forName("Shift_JIS")

    private val RESERVED_DEVICE_NAMES: Set<String> = buildSet {
        addAll(listOf("CON", "PRN", "AUX", "NUL"))
        for (i in 1..9) {
            add("COM$i")
            add("LPT$i")
        }
    }

    /** Sanitizes raw entry-path [bytes] decoded as Shift-JIS. */
    fun sanitize(bytes: ByteArray): String? =
        sanitize(String(bytes, SHIFT_JIS))

    /** Sanitizes an already-decoded entry [path]. */
    fun sanitize(path: String): String? {
        if (path.isEmpty()) return null
        if (path.any {
                it < ' ' || it == '\u007F' || it == ':' ||
                    it == '<' || it == '>' || it == '"' ||
                    it == '|' || it == '?' || it == '*'
            }
        ) {
            return null
        }
        val unified = path.replace('\\', '/')
        if (unified.startsWith("/")) return null
        // Drive-qualified Windows path, e.g. "C:/..." or "C:...".
        if (unified.length >= 2 && unified[1] == ':' &&
            unified[0].isLetter()
        ) {
            return null
        }
        val segments = mutableListOf<String>()
        for (segment in unified.split('/')) {
            when (segment) {
                "", "." -> Unit // collapse duplicate separators and "."
                ".." -> return null
                else -> {
                    if (segment.endsWith('.') || segment.endsWith(' ')) {
                        return null
                    }
                    val baseName = segment.substringBefore('.')
                    if (baseName.uppercase() in RESERVED_DEVICE_NAMES) {
                        return null
                    }
                    if (segment.toByteArray(Charsets.UTF_8).size > 255) {
                        return null
                    }
                    segments.add(segment)
                }
            }
        }
        if (segments.isEmpty()) return null
        val normalized = segments.joinToString("/")
        if (normalized.length > 4096) return null
        return normalized
    }
}
