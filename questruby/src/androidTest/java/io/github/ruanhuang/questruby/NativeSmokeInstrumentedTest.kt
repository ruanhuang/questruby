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
            assertEval(engine, "40 + 2", 42L)
            // Stdlib .rb from extracted assets + static-linked zlib ext.
            assertEval(engine, "require 'set'; Set[1, 2, 2].size", 2L)
            assertEval(
                engine,
                "require 'zlib'; " +
                    "Zlib::Inflate.inflate(Zlib::Deflate.deflate('questruby')).bytesize",
                9L,
            )
            // Phase 2 compat shim slice A, installed at interpreter start.
            assertEval(engine, "Fixnum == Integer && Bignum == Integer ? 1 : 0", 1L)
            assertEval(engine, "File.exists?('/') && Dir.exists?('/') ? 1 : 0", 1L)
            assertEval(engine, "\$KCODE == 'u' ? 1 : 0", 1L)
            assertEval(engine, "Encoding.default_external == Encoding::UTF_8 ? 1 : 0", 1L)
            assertEval(engine, "\$LOAD_PATH.include?('.') ? 1 : 0", 1L)
        }
    }

    private fun assertEval(engine: RubyEngineThread, script: String, expected: Long) {
        val actual = engine.evalLong(script).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        assertEquals(
            "eval failed: $script lastError=" + NativeSmoke.lastError(),
            expected,
            actual,
        )
    }

    private companion object {
        const val TIMEOUT_SECONDS = 30L
    }
}
