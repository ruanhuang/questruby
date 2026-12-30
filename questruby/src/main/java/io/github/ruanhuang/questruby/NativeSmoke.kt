package io.github.ruanhuang.questruby

/**
 * Phase 1 spike bridge to `native/questruby_jni_smoke.c`.
 *
 * The JNI entry `Java_io_github_ruanhuang_questruby_NativeSmoke_evalLong`
 * already links against the pinned CRuby build for both ABIs in CI, and
 * the equivalent host smoke passes eval/GC/Marshal/zlib/encoding checks.
 * This declaration is the Kotlin side of that entry; it deliberately
 * does not call [System.loadLibrary] yet, because packaging the native
 * library (and its explicit stdlib/extension loadpath) into the AAR is
 * the emulator-runtime slice that follows. Calling [evalLong] before
 * that packaging lands will throw [UnsatisfiedLinkError].
 *
 * Threading: the native side pins the interpreter to the thread that
 * first starts it, so callers must use one dedicated thread.
 */
internal object NativeSmoke {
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
}
