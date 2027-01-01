package io.github.ruanhuang.questruby

import android.content.Context
import java.io.File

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
 * game folder and evaluates its `Data/Scripts.*` bundle. Pair with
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
    fun start(gameRoot: File, onResult: (QuestRubyResult) -> Unit) {
        val root = gameRoot.absoluteFile
        Thread {
            val result = try {
                boot(root)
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

    private fun boot(gameRoot: File): QuestRubyResult {
        require(gameRoot.isDirectory) {
            "game folder does not exist: ${gameRoot.absolutePath}"
        }
        val runtimeRoot = File(appContext.filesDir, "questruby-runtime")
        StdlibExtractor.extractIfNeeded(appContext, runtimeRoot)
        check(thread.configure(runtimeRoot.absolutePath).get()) {
            "interpreter already started or runtime root rejected"
        }
        check(thread.chdir(gameRoot.absolutePath).get()) {
            "cannot enter game folder ${gameRoot.absolutePath}"
        }
        val script = "QuestRuby::Boot.load_game_scripts(" +
            rubyStringLiteral(gameRoot.absolutePath) + ")"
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
}

/** Single-quoted Ruby string literal for [value] (path-safe). */
internal fun rubyStringLiteral(value: String): String =
    "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"
