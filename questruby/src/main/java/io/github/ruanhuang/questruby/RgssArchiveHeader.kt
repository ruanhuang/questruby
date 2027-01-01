package io.github.ruanhuang.questruby

/**
 * Header of an encrypted game archive supplied by the user
 * (`Game.rgssad` / `Game.rgss2a` / `Game.rgss3a`).
 *
 * Documented layout (see docs/ARCHIVE-FORMAT.md): the 7-byte magic
 * `RGSSAD\0` followed by one engine byte: 1 for the XP/VX generations,
 * 3 for VX Ace. Entry-table parsing and decryption are not implemented
 * yet; this type only validates the header so the engine can fail with a
 * precise error instead of guessing.
 */
data class RgssArchiveHeader(
    /** True for the VX Ace layout (engine byte 3), false for XP/VX (1). */
    val vxAceLayout: Boolean,
) {
    companion object {
        /** Magic + engine byte. */
        const val HEADER_SIZE = 8

        private val MAGIC = byteArrayOf(
            'R'.code.toByte(), 'G'.code.toByte(), 'S'.code.toByte(),
            'S'.code.toByte(), 'A'.code.toByte(), 'D'.code.toByte(), 0,
        )

        /**
         * Parses [bytes] (at least the first [HEADER_SIZE] bytes of the
         * archive), or returns null when the magic or engine byte does not
         * match a known archive.
         */
        fun parse(bytes: ByteArray): RgssArchiveHeader? {
            if (bytes.size < HEADER_SIZE) return null
            for (i in MAGIC.indices) {
                if (bytes[i] != MAGIC[i]) return null
            }
            return when (bytes[7].toInt()) {
                1 -> RgssArchiveHeader(vxAceLayout = false)
                3 -> RgssArchiveHeader(vxAceLayout = true)
                else -> null
            }
        }
    }
}
