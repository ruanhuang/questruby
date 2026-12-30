package io.github.ruanhuang.questruby

/** Result of detecting a game's RGSS generation, with the evidence used. */
data class DetectedGame(
    val version: RgssVersion,
    val evidence: String,
)

/**
 * Detects which RGSS generation a game belongs to, from file names alone.
 *
 * Detection order: the scripts data file wins, then any data file, then an
 * encrypted archive. [detectFromGameIni] covers games where only `Game.ini`
 * is visible. File names may use either path separator and any case, because
 * games were authored on Windows.
 */
object RgssGameDetector {

    fun detect(fileNames: Collection<String>): DetectedGame? {
        val names = fileNames.map { it.replace('\\', '/').substringAfterLast('/').lowercase() }

        for (version in RgssVersion.entries) {
            val scripts = "scripts." + version.dataExtension
            if (scripts in names) return DetectedGame(version, scripts)
        }
        for (version in RgssVersion.entries) {
            val data = names.firstOrNull { it.endsWith("." + version.dataExtension) }
            if (data != null) return DetectedGame(version, data)
        }
        for (version in RgssVersion.entries) {
            val archive = names.firstOrNull { it.endsWith("." + version.archiveExtension) }
            if (archive != null) return DetectedGame(version, archive)
        }
        return null
    }

    fun detectFromGameIni(content: String): RgssVersion? {
        val library = content.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.lowercase().startsWith("library=") }
            ?.substringAfter('=')
            ?.trim()
            ?.lowercase()
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            ?: return null
        return when {
            "rgss3" in library -> RgssVersion.RGSS3
            "rgss2" in library -> RgssVersion.RGSS2
            "rgss1" in library || library.startsWith("rgss") -> RgssVersion.RGSS1
            else -> null
        }
    }
}
