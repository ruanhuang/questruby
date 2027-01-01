package io.github.ruanhuang.questruby

import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Owns the single dedicated thread the native interpreter is pinned to.
 *
 * The JNI side records the thread that first starts CRuby and rejects
 * evals from any other thread, so every [NativeSmoke.configure] and
 * [NativeSmoke.evalLong] call must run on one long-lived thread, in
 * submission order. This class is that owner: callers on any thread
 * submit work and receive a [Future]; the backend only ever runs on
 * the dedicated "questruby-ruby" thread.
 *
 * The backend is injectable so the threading contract is unit-testable
 * on the host JVM without loading native code.
 */
internal class RubyEngineThread(
    injectedBackend: Backend? = null,
) : Closeable {

    private val backend: Backend = injectedBackend ?: NativeBackend

    internal interface Backend {
        fun configure(runtimeRoot: String): Boolean
        fun evalLong(script: String): Long
        fun chdir(dir: String): Boolean
        fun lastErrorRecord(): String
        fun lastError(): String
    }

    private object NativeBackend : Backend {
        override fun configure(runtimeRoot: String): Boolean =
            NativeSmoke.configure(runtimeRoot)

        override fun evalLong(script: String): Long =
            NativeSmoke.evalLong(script)

        override fun chdir(dir: String): Boolean =
            NativeSmoke.chdir(dir)

        override fun lastErrorRecord(): String =
            NativeSmoke.lastErrorRecord()

        override fun lastError(): String = NativeSmoke.lastError()
    }

    // The native interpreter is pinned process-wide to the thread that
    // first starts it, so every default (native) engine must submit to
    // ONE shared executor; a fresh thread per engine would be rejected
    // by the JNI side (or worse, alias a recycled pthread id). Injected
    // backends (unit tests) keep an isolated executor.
    private val ownsExecutor = injectedBackend != null
    private val executor = if (ownsExecutor) {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, THREAD_NAME).apply { isDaemon = true }
        }
    } else {
        sharedExecutor
    }

    /** Queues [Backend.configure] on the dedicated thread. */
    fun configure(runtimeRoot: String): Future<Boolean> =
        executor.submit<Boolean> { backend.configure(runtimeRoot) }

    /** Queues [Backend.chdir] on the dedicated thread. */
    fun chdir(dir: String): Future<Boolean> =
        executor.submit<Boolean> { backend.chdir(dir) }

    /** Queues [Backend.evalLong] on the dedicated thread. */
    fun evalLong(script: String): Future<Long> =
        executor.submit<Long> { backend.evalLong(script) }

    /**
     * Queues an eval and maps the outcome to [EngineResult] using the
     * structured last-error record read on the same thread, so a
     * script failure surfaces its name/class instead of a sentinel.
     */
    fun evalResult(script: String): Future<EngineResult> =
        executor.submit<EngineResult> {
            val value = backend.evalLong(script)
            if (value != Long.MIN_VALUE) {
                EngineResult.Success(value)
            } else {
                parseEngineResult(
                    value,
                    backend.lastErrorRecord(),
                    backend.lastError(),
                )
            }
        }

    /** Queues reading the structured last-error record. */
    fun lastErrorRecord(): Future<String> =
        executor.submit<String> { backend.lastErrorRecord() }

    override fun close() {
        if (ownsExecutor) executor.shutdown()
    }

    companion object {
        const val THREAD_NAME = "questruby-ruby"

        private val sharedExecutor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, THREAD_NAME).apply { isDaemon = true }
            }
    }
}
