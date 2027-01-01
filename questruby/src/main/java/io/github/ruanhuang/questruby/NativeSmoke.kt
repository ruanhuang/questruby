package io.github.ruanhuang.questruby

/**
 * Phase 1 spike bridge to `native/questruby_jni_smoke.c`.
 *
 * The JNI entry `Java_io_github_ruanhuang_questruby_NativeSmoke_evalLong`
 * already links against the pinned CRuby build for both ABIs in CI, and
 * the equivalent host smoke passes eval/GC/Marshal/zlib/encoding checks.
 * Packaging is proven in CI: `libquestruby.so` and `libruby.so`
 * (SONAME/DT_NEEDED patched to `libruby.so`) ship for arm64-v8a and
 * x86_64 in the AAR/APK, so touching this object loads the native
 * library. Builds without the staged native libs (plain `ci.yml`)
 * still compile; touching this object there throws
 * [UnsatisfiedLinkError]. Emulator execution is proven in CI
 * (instrumented tests on an x86_64 emulator); arm64 runtime and
 * real-device execution are not yet proven.
 *
 * Threading: the native side pins the interpreter to the thread that
 * first starts it, so callers must use one dedicated thread.
 */
internal object NativeSmoke {
    init {
        System.loadLibrary("questruby")
    }

    // @JvmName pins the JVM name so internal-visibility mangling cannot
    // break the JNI symbol lookup.
    @JvmName("evalLong")
    external fun evalLong(script: String): Long

    /**
     * Records the extracted runtime root (containing `lib/ruby/3.4.0/`
     * stdlib) so native init can put it on Ruby's loadpath. Must be
     * called before the first [evalLong]; returns false if Ruby already
     * started or [runtimeRoot] is not an absolute path.
     */
    @JvmName("configure")
    external fun configure(runtimeRoot: String): Boolean

    /**
     * Changes the process working directory to [dir] (the game
     * directory) so the compat shim's `.` load-path entry resolves
     * game-relative requires. Call on the Ruby thread before loading
     * game scripts; returns false for a non-absolute or missing path.
     */
    @JvmName("chdir")
    external fun chdir(dir: String): Boolean

    /** Last native start/eval failure text, empty if none recorded. */
    @JvmName("lastError")
    external fun lastError(): String

    /**
     * Structured last-error record from the shim (kind, script name,
     * error class, message) joined with unit separators, empty when
     * none. Call on the Ruby thread; see [EngineResult].
     */
    @JvmName("lastErrorRecord")
    external fun lastErrorRecord(): String
}
