package io.github.ruanhuang.questruby

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator/device proof for the Phase 1 spike: the packaged native
 * libraries load, CRuby starts on the dedicated thread, and a synthetic
 * expression evaluates. Requires the staged native libs in the tested
 * APK (see cruby-spike.yml packaging step); plain CI only compiles this
 * test, it does not run it.
 */
@RunWith(AndroidJUnit4::class)
class NativeSmokeInstrumentedTest {

    @Test
    fun evalLongEvaluatesSyntheticExpression() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtimeRoot = File(context.filesDir, "questruby-runtime")
        val stdlibDir = StdlibExtractor.extractIfNeeded(context, runtimeRoot)
        assertTrue(File(stdlibDir, "set.rb").isFile)

        RubyEngineThread().use { engine ->
            assertTrue(
                engine.configure(runtimeRoot.absolutePath)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            )
            assertEquals(
                42L,
                engine.evalLong("40 + 2").get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
            )
            // Stdlib .rb from extracted assets + static-linked zlib ext.
            assertEquals(
                2L,
                engine.evalLong("require 'set'; Set[1, 2, 2].size")
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
            )
            assertEquals(
                9L,
                engine.evalLong(
                    "require 'zlib'; " +
                        "Zlib::Inflate.inflate(Zlib::Deflate.deflate('questruby')).bytesize"
                ).get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
            )
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 30L
    }
}
