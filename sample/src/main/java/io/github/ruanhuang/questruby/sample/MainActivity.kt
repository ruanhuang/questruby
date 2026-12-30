package io.github.ruanhuang.questruby.sample

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import io.github.ruanhuang.questruby.RgssVersion

/**
 * Smallest possible host app. For now it only proves the library links and
 * reports the RGSS generations it will support; game hosting arrives with
 * the interpreter spike.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = buildString {
            appendLine("QuestRuby sample")
            appendLine("Pre-alpha: no game runs yet.")
            appendLine()
            for (version in RgssVersion.entries) {
                appendLine(
                    "${version.name}: ${version.defaultWidth}x${version.defaultHeight}" +
                        " @ ${version.defaultFrameRate} FPS, Data/*.${version.dataExtension}"
                )
            }
        }
        setContentView(TextView(this).apply {
            this.text = text
            textSize = 16f
            setPadding(48, 48, 48, 48)
        })
    }
}
