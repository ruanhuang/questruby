package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineResultTest {

    private fun record(kind: String, script: String, klass: String, msg: String) =
        listOf(kind, script, klass, msg).joinToString("\u001F")

    @Test
    fun successIgnoresRecord() {
        assertEquals(
            EngineResult.Success(42L),
            parseEngineResult(42L, record("failure", "S", "E", "m"), "diag"),
        )
    }

    @Test
    fun failureCarriesScriptClassMessage() {
        assertEquals(
            EngineResult.Failure("Broken", "RuntimeError", "synthetic boom"),
            parseEngineResult(
                Long.MIN_VALUE,
                record("failure", "Broken", "RuntimeError", "synthetic boom"),
                "diag",
            ),
        )
    }

    @Test
    fun resetAndExitAreControlFlow() {
        assertEquals(
            EngineResult.Reset("Main"),
            parseEngineResult(
                Long.MIN_VALUE, record("reset", "Main", "RGSSReset", ""), "d",
            ),
        )
        assertEquals(
            EngineResult.Exit("Main", 3),
            parseEngineResult(
                Long.MIN_VALUE, record("exit", "Main", "SystemExit", "3"), "d",
            ),
        )
    }

    @Test
    fun missingOrMalformedRecordIsUnknown() {
        assertEquals(
            EngineResult.Unknown("diag"),
            parseEngineResult(Long.MIN_VALUE, "", "diag"),
        )
        assertEquals(
            EngineResult.Unknown("diag"),
            parseEngineResult(Long.MIN_VALUE, "failure\u001FOnly", "diag"),
        )
    }
}
