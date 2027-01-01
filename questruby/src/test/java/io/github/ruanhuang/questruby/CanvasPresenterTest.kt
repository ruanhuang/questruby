package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Test

class CanvasPresenterTest {

    @Test
    fun fitRectLetterboxesAndCenters() {
        // 640x480 into 800x480: height-limited, side bars of 80.
        assertEquals(
            ClipRect(80, 0, 640, 480),
            PresenterMath.fitRect(640, 480, 800, 480),
        )
        // 640x480 into 640x960: width-limited, bars of 240 top/bottom.
        assertEquals(
            ClipRect(0, 240, 640, 480),
            PresenterMath.fitRect(640, 480, 640, 960),
        )
        // Exact fit and integer upscale.
        assertEquals(
            ClipRect(0, 0, 4, 4),
            PresenterMath.fitRect(2, 2, 4, 4),
        )
        // Odd remainder: integer centering puts the extra pixel far side.
        assertEquals(
            ClipRect(0, 0, 4, 3),
            PresenterMath.fitRect(4, 3, 5, 3),
        )
    }

    @Test
    fun fitRectRejectsInvalidSizes() {
        val empty = ClipRect(0, 0, 0, 0)
        assertEquals(empty, PresenterMath.fitRect(0, 480, 800, 480))
        assertEquals(empty, PresenterMath.fitRect(640, 480, 0, 480))
        assertEquals(empty, PresenterMath.fitRect(640, -1, 800, 480))
    }
}
