package io.github.ruanhuang.questruby.sample

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.TextView
import io.github.ruanhuang.questruby.QuestRubyEngine
import io.github.ruanhuang.questruby.QuestRubyResult
import io.github.ruanhuang.questruby.QuestRubyView
import io.github.ruanhuang.questruby.RgssVersion
import java.io.File

/**
 * Smallest possible host app: a full-screen [QuestRubyView] game
 * surface with a small status overlay. If a game folder exists at
 * `Android/data/<package>/files/game` (the folder containing
 * `Data/`), it is booted with [QuestRubyEngine]; otherwise the
 * overlay explains where to put one. Games are user-supplied; the
 * sample bundles none.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val overlay = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(48, 48, 48, 48)
        }
        val gameDir = File(getExternalFilesDir(null), "game")
        val view = QuestRubyView(this)
        setContentView(
            FrameLayout(this).apply {
                addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ),
                )
                addView(
                    overlay,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
        )
        if (File(gameDir, "Data").isDirectory) {
            overlay.text = "QuestRuby sample: starting game..."
            view.gameRoot = gameDir
            view.requestFocus()
            QuestRubyEngine(this).start(gameDir) { result ->
                // Callback runs on the Ruby thread; post to UI.
                runOnUiThread {
                    overlay.text = when (result) {
                        QuestRubyResult.Finished ->
                            "QuestRuby sample: game finished."
                        is QuestRubyResult.Reset ->
                            "QuestRuby sample: reset requested " +
                                "(${result.scriptName}); restart the app."
                        is QuestRubyResult.Exit ->
                            "QuestRuby sample: game exited " +
                                "(status ${result.status})."
                        is QuestRubyResult.Failure ->
                            "QuestRuby sample: ${result.errorClass} " +
                                "in ${result.scriptName}: ${result.message}"
                    }
                }
            }
        } else {
            overlay.text = buildString {
                appendLine("QuestRuby sample")
                appendLine(
                    "Copy a game folder to ${gameDir.absolutePath} " +
                        "(containing Data/) and restart."
                )
                for (version in RgssVersion.entries) {
                    appendLine(
                        "${version.name}: ${version.defaultWidth}x" +
                            "${version.defaultHeight} @ " +
                            "${version.defaultFrameRate} FPS, " +
                            "Data/*.${version.dataExtension}"
                    )
                }
            }
        }
    }
}
