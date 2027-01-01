package io.github.ruanhuang.questruby

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BitmapBridgeTest {

    @Test
    fun extensionlessNameTriesBareThenPngJpgWebp() {
        assertEquals(
            listOf(
                "Graphics/Pictures/Photo",
                "Graphics/Pictures/Photo.png",
                "Graphics/Pictures/Photo.jpg",
                "Graphics/Pictures/Photo.webp",
            ),
            BitmapBridge.candidateNames("Graphics/Pictures/Photo"),
        )
    }

    @Test
    fun nameWithKnownExtensionTriedAsIsOnly() {
        assertEquals(
            listOf("Graphics/Pictures/Photo.JPG"),
            BitmapBridge.candidateNames("Graphics/Pictures/Photo.JPG"),
        )
        assertEquals(
            listOf("a/b.webp"),
            BitmapBridge.candidateNames("a/b.webp"),
        )
    }

    @Test
    fun argbConversionKeepsAlpha() {
        // Opaque red, half-transparent green-blue.
        assertArrayEquals(
            intArrayOf(255, 0, 0, 255),
            BitmapBridge.argbToRgba(0xFFFF0000.toInt()),
        )
        assertArrayEquals(
            intArrayOf(0, 128, 255, 128),
            BitmapBridge.argbToRgba(0x800080FF.toInt()),
        )
    }

    @Test
    fun fakeDecoderPixelsConvertToRgba() {
        val fake: (String) -> IntArray? = { path ->
            assertEquals("/game/photo.jpg", path)
            intArrayOf(2, 1, 0xFFFF0000.toInt(), 0xFF00FF00.toInt())
        }
        assertArrayEquals(
            intArrayOf(2, 1, 255, 0, 0, 255, 0, 255, 0, 255),
            BitmapBridge.decodeToRgba("/game/photo.jpg", fake),
        )
    }

    @Test
    fun decoderFailureMapsToNull() {
        assertNull(BitmapBridge.decodeToRgba("/x.jpg") { null })
        assertNull(
            BitmapBridge.decodeToRgba("/x.jpg") {
                throw RuntimeException("synthetic corrupt file")
            },
        )
        // Malformed: size does not match width*height.
        assertNull(
            BitmapBridge.decodeToRgba("/x.jpg") { intArrayOf(2, 2, 0) },
        )
        assertNull(
            BitmapBridge.decodeToRgba("/x.jpg") { intArrayOf(0, 1) },
        )
    }
}
