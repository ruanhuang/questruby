package io.github.ruanhuang.questruby

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Outcome of a [QuestRubyEngine.start] run. */
sealed class QuestRubyResult {
    /** Game scripts ran to completion. */
    object Finished : QuestRubyResult()

    /** The game asked to reset (RGSSReset); host may start again. */
    data class Reset(val scriptName: String) : QuestRubyResult()

    /** The game exited with [status] (SystemExit). */
    data class Exit(val scriptName: String, val status: Int) :
        QuestRubyResult()

    /** A script failed; no script source or backtrace is included. */
    data class Failure(
        val scriptName: String,
        val errorClass: String,
        val message: String,
    ) : QuestRubyResult()
}

/**
 * Boots a user-supplied game: extracts the packaged Ruby stdlib once,
 * starts the interpreter on its dedicated thread, changes into the
 * game folder and evaluates its `Data/Scripts.*` bundle. A game
 * folder holding only an encrypted archive (`Game.rgssad` /
 * `Game.rgss2a` / `Game.rgss3a`, no loose `Data/Scripts.*`) is
 * decrypted and extracted to an app-private cache folder first
 * (see [RgssArchiveDecrypter]); loose scripts keep priority when
 * both are present. Pair with
 * [QuestRubyView] (scene + audio; set its `gameRoot` to the same
 * folder) and [QuestRubyInput] for on-screen controls.
 *
 * One engine per process: the interpreter cannot restart in-process,
 * so a second [start] on any engine fails with [QuestRubyResult.Failure]
 * instead of corrupting state. [onResult] runs on the Ruby thread;
 * post to the UI thread before touching views.
 */
class QuestRubyEngine(context: Context) {

    private val appContext = context.applicationContext
    private val thread = RubyEngineThread()

    /**
     * Starts the game in [gameRoot] (the folder containing `Data/`).
     * Returns immediately; the game loop runs on the Ruby thread
     * until it finishes, resets, exits or fails.
     */
    fun start(
        gameRoot: File,
        rtpRoots: List<File> = emptyList(),
        onResult: (QuestRubyResult) -> Unit,
    ) {
        if (!bootClaimed.compareAndSet(false, true)) {
            onResult(
                QuestRubyResult.Failure(
                    "",
                    "IllegalStateException",
                    "a game was already started in this process",
                )
            )
            return
        }
        val root = gameRoot.absoluteFile
        Thread {
            val result = try {
                boot(root, rtpRoots.map { it.absoluteFile })
            } catch (e: Exception) {
                QuestRubyResult.Failure(
                    "", e.javaClass.simpleName, e.message ?: "",
                )
            }
            onResult(result)
        }.apply {
            name = "questruby-boot"
            isDaemon = true
        }.start()
    }

    private fun boot(gameRoot: File, rtpRoots: List<File>): QuestRubyResult {
        require(gameRoot.isDirectory) {
            "game folder does not exist: ${gameRoot.absolutePath}"
        }
        val archive = gameRoot.listFiles()
            ?.filter { file ->
                file.isFile && RgssVersion.entries.any {
                    file.name.endsWith(
                        "." + it.archiveExtension, ignoreCase = true,
                    )
                }
            }
            ?.sortedWith(
                compareByDescending<File> {
                    it.name.startsWith("Game.", ignoreCase = true)
                }.thenBy { it.name.lowercase() },
            )
            ?.firstOrNull()
        val dataDir = gameRoot.listFiles()?.firstOrNull {
            it.isDirectory && it.name.equals("Data", ignoreCase = true)
        }
        val hasScripts = dataDir?.listFiles()?.any { file ->
            RgssVersion.entries.any {
                file.name.equals(
                    "Scripts." + it.dataExtension, ignoreCase = true,
                )
            }
        } == true
        val effectiveRoot = if (!hasScripts && archive != null) {
            extractArchive(archive)
        } else {
            gameRoot
        }
        val runtimeRoot = File(appContext.filesDir, "questruby-runtime")
        StdlibExtractor.extractIfNeeded(appContext, runtimeRoot)
        if (!thread.configure(runtimeRoot.absolutePath).get()) {
            // configure() also returns false when the interpreter is
            // already running on the shared Ruby thread (e.g. a host
            // that evaluated first); that is fine to boot on. The
            // runtime root is app-private and always well-formed, so
            // a failed probe means a real start failure.
            check(thread.evalLong("40 + 2").get() == 42L) {
                "interpreter failed to start"
            }
        }
        check(thread.chdir(effectiveRoot.absolutePath).get()) {
            "cannot enter game folder ${effectiveRoot.absolutePath}"
        }
        val rtpLiteral = rtpRoots.joinToString(", ", "[", "]") {
            rubyStringLiteral(it.absolutePath)
        }
        val script = "QuestRuby::Boot.load_game_scripts(" +
            rubyStringLiteral(effectiveRoot.absolutePath) + ", " +
            rtpLiteral + ")"
        return when (val result = thread.evalResult(script).get()) {
            is EngineResult.Success -> QuestRubyResult.Finished
            is EngineResult.Reset -> QuestRubyResult.Reset(result.scriptName)
            is EngineResult.Exit ->
                QuestRubyResult.Exit(result.scriptName, result.status)
            is EngineResult.Failure -> QuestRubyResult.Failure(
                result.scriptName, result.errorClass, result.message,
            )
            is EngineResult.Unknown -> QuestRubyResult.Failure(
                "", "Unknown", result.diagnostic,
            )
        }
    }

    /**
     * Decrypts [archive] into an app-private cache folder and
     * returns the extracted game root. A marker file records the
     * archive size, modification time and entry count; when it
     * still matches, the previous extraction is reused instead of
     * decrypting again. Any archive problem fails with a precise
     * message naming the archive.
     */
    private fun extractArchive(archive: File): File {
        val decrypter = try {
            RgssArchiveDecrypter.open(archive)
        } catch (e: RgssArchiveException) {
            error(
                "${archive.name} is not a valid encrypted game " +
                    "archive: ${e.message}",
            )
        } catch (e: IOException) {
            error("cannot read ${archive.name}: ${e.message}")
        }
        val hasBundle = decrypter.entries.any { entry ->
            RgssVersion.entries.any { version ->
                entry.path.equals(
                    "Data/Scripts." + version.dataExtension,
                    ignoreCase = true,
                )
            }
        }
        if (!hasBundle) {
            error(
                "${archive.name} contains no Data/Scripts.* bundle; " +
                    "it does not look like a complete game archive",
            )
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(archive.absolutePath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
        val cacheBase = File(
            File(appContext.cacheDir, "questruby-archive"), digest,
        )
        val extractedRoot = File(cacheBase, "game")
        val marker = File(cacheBase, "marker.txt")
        val markerText = listOf(
            archive.length().toString(),
            archive.lastModified().toString(),
            decrypter.entries.size.toString(),
        ).joinToString("\n")
        val reusable = extractedRoot.isDirectory && marker.isFile &&
            runCatching { marker.readText() }.getOrNull() == markerText
        if (reusable) return extractedRoot
        try {
            if (extractedRoot.exists()) {
                extractedRoot.deleteRecursively()
            }
            decrypter.extractTo(extractedRoot)
            cacheBase.mkdirs()
            marker.writeText(markerText)
        } catch (e: RgssArchiveException) {
            error(
                "${archive.name} is not a valid encrypted game " +
                    "archive: ${e.message}",
            )
        } catch (e: IOException) {
            error(
                "cannot extract ${archive.name} to the app cache: " +
                    e.message,
            )
        }
        return extractedRoot
    }

    private companion object {
        val bootClaimed = AtomicBoolean(false)
    }
}

/** Single-quoted Ruby string literal for [value] (path-safe). */
internal fun rubyStringLiteral(value: String): String =
    "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"
