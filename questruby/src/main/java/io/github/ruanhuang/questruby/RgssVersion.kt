package io.github.ruanhuang.questruby

/**
 * The three RGSS generations this library targets.
 *
 * Defaults are the original runtimes' defaults; games may resize the screen
 * (RGSS2/3) or change the frame rate at runtime.
 */
enum class RgssVersion(
    val defaultWidth: Int,
    val defaultHeight: Int,
    val defaultFrameRate: Int,
    val dataExtension: String,
    val archiveExtension: String,
) {
    RGSS1(640, 480, 40, "rxdata", "rgssad"),
    RGSS2(544, 416, 60, "rvdata", "rgss2a"),
    RGSS3(544, 416, 60, "rvdata2", "rgss3a"),
}
