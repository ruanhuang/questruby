package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RgssGameDetectorTest {

    @Test
    fun detectsXpFromScriptsFile() {
        val detected = RgssGameDetector.detect(listOf("Data/Scripts.rxdata", "Game.ini"))
        assertEquals(RgssVersion.RGSS1, detected?.version)
    }

    @Test
    fun detectsVxFromDataFileCaseInsensitively() {
        val detected = RgssGameDetector.detect(listOf("DATA\\MAP001.RVDATA"))
        assertEquals(RgssVersion.RGSS2, detected?.version)
    }

    @Test
    fun detectsVxAceFromArchive() {
        val detected = RgssGameDetector.detect(listOf("Game.rgss3a", "Game.exe"))
        assertEquals(RgssVersion.RGSS3, detected?.version)
    }

    @Test
    fun scriptsFileWinsOverArchive() {
        val detected = RgssGameDetector.detect(listOf("Game.rgssad", "Data/Scripts.rvdata2"))
        assertEquals(RgssVersion.RGSS3, detected?.version)
    }

    @Test
    fun unknownFilesDetectNothing() {
        assertNull(RgssGameDetector.detect(listOf("readme.txt", "Game.exe")))
    }

    @Test
    fun detectsFromGameIniLibrary() {
        assertEquals(
            RgssVersion.RGSS1,
            RgssGameDetector.detectFromGameIni("[Game]\nLibrary=RGSS104E.dll\n")
        )
        assertEquals(
            RgssVersion.RGSS2,
            RgssGameDetector.detectFromGameIni("Library=RGSS202E.dll")
        )
        assertEquals(
            RgssVersion.RGSS3,
            RgssGameDetector.detectFromGameIni("Library=System/RGSS301.dll")
        )
        assertEquals(
            RgssVersion.RGSS1,
            RgssGameDetector.detectFromGameIni("Library=System\\RGSS104E.dll")
        )
        assertNull(RgssGameDetector.detectFromGameIni("Title=My Game"))
    }
}
