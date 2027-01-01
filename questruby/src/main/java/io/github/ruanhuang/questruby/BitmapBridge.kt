package io.github.ruanhuang.questruby

import android.graphics.BitmapFactory

/**
 * BitmapFactory bridge (docs/BITMAPFACTORY-BRIDGE.md): candidate
 * name order and ARGB-to-RGBA conversion stay pure Kotlin with the
 * platform decoder injected so host JVM tests can use a fake;
 * [decodeFileToRgba] is the real Android decoder the JNI entry in
 * native/questruby_jni_smoke.c calls from the Ruby thread.
 */
internal object BitmapBridge {

    /** Extensions tried, in order, for an extensionless bitmap name. */
    val extensions: List<String> = listOf(".png", ".jpg", ".webp")

    private val knownExtensions = setOf(".png", ".jpg", ".jpeg", ".webp")

    /**
     * Candidate relative names for [name]: the name itself first
     * (games often include the extension), then [name] plus each
     * extension in order. A name already carrying a known image
     * extension is tried only as-is.
     */
    fun candidateNames(name: String): List<String> {
        val lower = name.lowercase()
        if (knownExtensions.any { lower.endsWith(it) }) return listOf(name)
        return listOf(name) + extensions.map { name + it }
    }

    /** One packed ARGB int to [r, g, b, a], each 0..255. */
    fun argbToRgba(argb: Int): IntArray = intArrayOf(
        (argb shr 16) and 0xFF,
        (argb shr 8) and 0xFF,
        argb and 0xFF,
        (argb ushr 24) and 0xFF,
    )

    /**
     * Decodes [path] through [decoder], which returns
     * `[width, height, argb...]` or null on failure, and converts to
     * `[width, height, r, g, b, a, ...]`. A null, malformed or
     * throwing decoder maps to null so the shim can raise RGSSError
     * instead of leaking a Java exception across JNI.
     */
    fun decodeToRgba(path: String, decoder: (String) -> IntArray?): IntArray? {
        val decoded = try {
            decoder(path)
        } catch (e: Exception) {
            return null
        } ?: return null
        if (decoded.size < 2) return null
        val width = decoded[0]
        val height = decoded[1]
        if (width <= 0 || height <= 0) return null
        if (decoded.size != 2 + width * height) return null
        val out = IntArray(2 + width * height * 4)
        out[0] = width
        out[1] = height
        for (i in 0 until width * height) {
            val rgba = argbToRgba(decoded[2 + i])
            rgba.copyInto(out, 2 + i * 4)
        }
        return out
    }

    /**
     * Real decoder: [BitmapFactory.decodeFile] + getPixels, recycled
     * after use, converted through [decodeToRgba]. Returns
     * `[width, height, r, g, b, a, ...]`, or null for a corrupt or
     * unsupported file so the shim raises RGSSError. Called from
     * native code via JNI reflection on the Ruby thread; @JvmName
     * pins the JVM name against internal-visibility mangling.
     */
    @JvmStatic
    @JvmName("decodeFileToRgba")
    fun decodeFileToRgba(path: String): IntArray? = decodeToRgba(path) { p ->
        val bitmap = BitmapFactory.decodeFile(p) ?: return@decodeToRgba null
        try {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 0 || height <= 0) return@decodeToRgba null
            val argb = IntArray(width * height)
            bitmap.getPixels(argb, 0, width, 0, 0, width, height)
            intArrayOf(width, height) + argb
        } finally {
            bitmap.recycle()
        }
    }
}
