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
        assertTrue(runtimeRoot.mkdirs() || runtimeRoot.isDirectory)

        RubyEngineThread().use { engine ->
            assertTrue(
                engine.configure(runtimeRoot.absolutePath)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            )
            assertEquals(
                42L,
                engine.evalLong("40 + 2").get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
            )
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 30L
    }
}
