package io.github.ruanhuang.questruby

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Extracts the packaged CRuby stdlib (`.rb` files staged as AAR assets
 * under `assets/questruby/ruby/3.4.0/` by CI from the pinned, verified
 * CRuby tarball) to `<runtimeRoot>/lib/ruby/3.4.0/`, the layout
 * [NativeSmoke.configure] puts on Ruby's loadpath. Extraction runs once:
 * a marker file written last proves a previous extraction completed, so
 * an interrupted extraction is redone instead of trusted.
 */
internal object StdlibExtractor {

    private const val ASSET_ROOT = "questruby/ruby/3.4.0"
    private const val MARKER_NAME = ".stdlib-3.4.0-complete"

    /** Extracts if needed and returns the stdlib directory. */
    fun extractIfNeeded(context: Context, runtimeRoot: File): File {
        val stdlibDir = File(runtimeRoot, "lib/ruby/3.4.0")
        val marker = File(runtimeRoot, MARKER_NAME)
        if (marker.isFile && File(stdlibDir, "set.rb").isFile) {
            return stdlibDir
        }
        check(runtimeRoot.mkdirs() || runtimeRoot.isDirectory) {
            "cannot create runtime root ${runtimeRoot.absolutePath}"
        }
        copyAssetTree(context, ASSET_ROOT, stdlibDir)
        check(File(stdlibDir, "set.rb").isFile) {
            "stdlib extraction missing set.rb under ${stdlibDir.absolutePath}"
        }
        marker.writeText("3.4.0\n")
        return stdlibDir
    }

    private fun copyAssetTree(context: Context, assetPath: String, dest: File) {
        val children = context.assets.list(assetPath)
        if (children.isNullOrEmpty()) {
            // A file (or an empty directory, which fails to open).
            try {
                context.assets.open(assetPath).use { input ->
                    dest.parentFile?.mkdirs()
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (e: IOException) {
                check(dest.mkdirs() || dest.isDirectory) {
                    "cannot create ${dest.absolutePath}"
                }
            }
            return
        }
        check(dest.mkdirs() || dest.isDirectory) {
            "cannot create ${dest.absolutePath}"
        }
        for (child in children) {
            copyAssetTree(context, "$assetPath/$child", File(dest, child))
        }
    }
}
