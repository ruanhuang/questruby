package io.github.ruanhuang.questruby.sample

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.TextView
import io.github.ruanhuang.questruby.QuestRubyView
import io.github.ruanhuang.questruby.RgssVersion

/**
 * Smallest possible host app: a full-screen [QuestRubyView] game
 * surface with a small status overlay. No game runs yet; the surface
 * presents black until the Ruby thread publishes its first scene.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val overlay = TextView(this).apply {
            text = buildString {
                appendLine("QuestRuby sample")
                appendLine("Pre-alpha: no game runs yet.")
                for (version in RgssVersion.entries) {
                    appendLine(
                        "${version.name}: ${version.defaultWidth}x" +
                            "${version.defaultHeight} @ " +
                            "${version.defaultFrameRate} FPS, " +
                            "Data/*.${version.dataExtension}"
                    )
                }
            }
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(48, 48, 48, 48)
        }
        setContentView(
            FrameLayout(this).apply {
                addView(
                    QuestRubyView(this@MainActivity),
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
    }
}
