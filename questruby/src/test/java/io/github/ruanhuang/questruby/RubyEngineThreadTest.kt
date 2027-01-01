package io.github.ruanhuang.questruby

import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RubyEngineThreadTest {

    private class RecordingBackend : RubyEngineThread.Backend {
        val calls: MutableList<String> =
            Collections.synchronizedList(mutableListOf())
        val threadNames: MutableList<String> =
            Collections.synchronizedList(mutableListOf())

        override fun configure(runtimeRoot: String): Boolean {
            calls.add("configure:$runtimeRoot")
            threadNames.add(Thread.currentThread().name)
            return true
        }

        override fun chdir(dir: String): Boolean {
            calls.add("chdir:$dir")
            threadNames.add(Thread.currentThread().name)
            return true
        }

        override fun lastErrorRecord(): String = ""

        override fun lastError(): String = ""

        override fun evalLong(script: String): Long {
            calls.add("eval:$script")
            threadNames.add(Thread.currentThread().name)
            return 42L
        }
    }

    @Test
    fun configureAndEvalRunInOrderOnOneDedicatedThread() {
        val backend = RecordingBackend()
        RubyEngineThread(backend).use { engine ->
            assertTrue(engine.configure("/data/runtime").get())
            assertTrue(engine.chdir("/data/game").get())
            assertEquals(42L, engine.evalLong("40 + 2").get())
            assertEquals(42L, engine.evalLong("6 * 7").get())
        }
        assertEquals(
            listOf("configure:/data/runtime", "chdir:/data/game", "eval:40 + 2", "eval:6 * 7"),
            backend.calls,
        )
        assertEquals(
            listOf(
                RubyEngineThread.THREAD_NAME,
                RubyEngineThread.THREAD_NAME,
                RubyEngineThread.THREAD_NAME,
                RubyEngineThread.THREAD_NAME,
            ),
            backend.threadNames,
        )
        assertNotEquals(
            Thread.currentThread().name,
            backend.threadNames.first(),
        )
    }
}
