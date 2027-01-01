/* QuestRuby Phase 1 spike, step 3 slice A: JNI smoke module.
 *
 * Proves the pinned CRuby build can be linked into a JNI shared library
 * for both target ABIs. Runtime execution (emulator/device) is a later
 * slice; this file only needs to compile, link, and export the JNI entry.
 *
 * CRuby entry points are declared directly instead of including ruby.h,
 * whose generated config headers live in the per-ABI build tree. The
 * declarations match the public CRuby C API (VALUE is a pointer-sized
 * integer). Apache-2.0, like the rest of QuestRuby; CRuby itself is
 * BSD-2-Clause (see NOTICE and docs/LICENSE-POLICY.md).
 */
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

#include "questruby_compat_shim.h"

typedef uintptr_t questruby_value;

extern void ruby_sysinit(int *argc, char ***argv);
extern void ruby_init_stack(volatile questruby_value *addr);
extern void ruby_init(void);
extern void *ruby_options(int argc, char **argv);
extern int ruby_executable_node(void *node, int *status);
extern questruby_value rb_eval_string_protect(const char *str, int *state);
extern questruby_value rb_errinfo(void);
extern questruby_value rb_inspect(questruby_value value);
extern char *rb_string_value_cstr(volatile questruby_value *value);
extern long rb_num2long(questruby_value value);

static int questruby_ruby_started = 0;
/* Last start/eval failure, for NativeSmoke.lastError() diagnostics.
 * Written on the Ruby thread (or before start); read after a failed
 * evalLong returns Long.MIN_VALUE. */
static char questruby_last_error[1024] = "";

static void questruby_record_error(const char *stage, int state) {
    questruby_value inspected = rb_inspect(rb_errinfo());
    const char *text = rb_string_value_cstr(&inspected);
    snprintf(questruby_last_error, sizeof questruby_last_error,
             "%s state=%d errinfo=%s", stage, state,
             text != 0 ? text : "(null)");
}
static pthread_t questruby_ruby_thread;
/* Packaged runtime layout (docs/ARCHITECTURE.md): the host extracts the
 * AAR assets to <runtimeRoot>/lib/ruby/3.4.0/ (stdlib .rb files) and
 * passes <runtimeRoot> via NativeSmoke.configure before the first eval.
 * Extensions are to be static-linked into libruby (next slice verifies),
 * so no extension .so loadpath/dlopen from the data dir is needed; the
 * arch dir is still added for any .rb arch files CRuby installs there. */
static char questruby_runtime_root[1024];

/* Proven init sequence (host smoke, CI run 52687510352):
 * sysinit -> ruby_init_stack -> ruby_init -> ruby_options.
 * ruby_init alone loses Marshal.load/GC.start/RUBY_DESCRIPTION;
 * ruby_options without ruby_init segfaults (no execution context).
 * Writable argv buffers: ruby_options may write into argv strings.
 * argv[0] is the plain program name, NOT the host smoke's mimicked
 * "./host-prefix/bin/ruby": on Android there is no installed prefix,
 * so stdlib/extension loadpath must be set explicitly when the
 * runtime files are packaged (later slice); this smoke only proves
 * compile/link of the sequence, not runtime execution.
 * Thread ownership: ruby_init_stack records THIS thread's stack, so
 * the interpreter is pinned to the starting thread; evalLong from
 * any other thread fails instead of corrupting GC stack scans.
 * A dedicated Ruby thread is the likely final design. */
static int questruby_start_ruby(volatile questruby_value *stack_anchor) {
    if (questruby_ruby_started) {
        if (pthread_equal(pthread_self(), questruby_ruby_thread)) {
            return 0;
        }
        snprintf(questruby_last_error, sizeof questruby_last_error,
                 "start: wrong thread");
        return -1;
    }
    static char arg0[] = "questruby";
    /* No gems in the packaged runtime: with the extracted stdlib on
     * the loadpath, RubyGems/default-gem activation made
     * ruby_executable_node fail (status=1, errinfo=nil; CI run
     * 52730894808). RGSS games need no gems, so disable them. */
    static char arg_disable_gems[] = "--disable-gems";
    static char arg_e[] = "-e";
    static char arg_empty[] = "";
    static char inc_stdlib[1200];
    static char inc_arch[1200];
#if defined(__aarch64__)
    static const char arch[] = "aarch64-linux-android";
#elif defined(__x86_64__)
    static const char arch[] = "x86_64-linux-android";
#else
    static const char arch[] = "unknown-linux-android";
#endif
    char *argv[7];
    int argc = 0;
    argv[argc++] = arg0;
    argv[argc++] = arg_disable_gems;
    if (questruby_runtime_root[0] != '\0') {
        /* -I entries put the extracted stdlib on $LOAD_PATH; writable
         * static buffers because ruby_options may write into argv. */
        snprintf(inc_stdlib, sizeof inc_stdlib, "-I%s/lib/ruby/3.4.0",
                 questruby_runtime_root);
        snprintf(inc_arch, sizeof inc_arch, "-I%s/lib/ruby/3.4.0/%s",
                 questruby_runtime_root, arch);
        argv[argc++] = inc_stdlib;
        argv[argc++] = inc_arch;
    }
    argv[argc++] = arg_e;
    argv[argc++] = arg_empty;
    argv[argc] = 0;
    char **argv_ptr = argv;
    ruby_sysinit(&argc, &argv_ptr);
    ruby_init_stack(stack_anchor);
    ruby_init();
    void *node = ruby_options(argc, argv);
    int status = 0;
    if (!ruby_executable_node(node, &status)) {
        questruby_record_error("ruby_executable_node", status);
        return -1;
    }
    /* Phase 2 compat shim slice A: install Fixnum/Bignum aliases and
     * File.exists?/Dir.exists? before any game script runs. */
    int shim_state = 0;
    rb_eval_string_protect(questruby_compat_shim, &shim_state);
    if (shim_state != 0) {
        questruby_record_error("compat_shim", shim_state);
        return -1;
    }
    questruby_ruby_thread = pthread_self();
    questruby_ruby_started = 1;
    return 0;
}

/* Evaluates a Ruby expression expected to return an Integer.
 * Returns the value, or Long.MIN_VALUE on Ruby exception / start failure.
 * Intended host: io.github.ruanhuang.questruby.NativeSmoke.evalLong(String)
 */
JNIEXPORT jlong JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_evalLong(
        JNIEnv *env, jclass clazz, jstring expression) {
    (void) clazz;
    volatile questruby_value stack_anchor = 0;
    if (expression == 0 || questruby_start_ruby(&stack_anchor) != 0) {
        return (jlong) INT64_MIN;
    }
    const char *utf = (*env)->GetStringUTFChars(env, expression, 0);
    if (utf == 0) {
        return (jlong) INT64_MIN;
    }
    int state = 0;
    questruby_value result = rb_eval_string_protect(utf, &state);
    (*env)->ReleaseStringUTFChars(env, expression, utf);
    if (state != 0) {
        questruby_record_error("eval", state);
        return (jlong) INT64_MIN;
    }
    return (jlong) rb_num2long(result);
}

/* Records the extracted runtime root; must be called before the first
 * evalLong (loadpath is fixed at ruby_options time). Returns JNI_FALSE
 * if Ruby already started, the path is not absolute, or it is too long.
 * Intended host: NativeSmoke.configure(String) */
JNIEXPORT jboolean JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_configure(
        JNIEnv *env, jclass clazz, jstring runtime_root) {
    (void) clazz;
    if (questruby_ruby_started || runtime_root == 0) {
        return JNI_FALSE;
    }
    const char *utf = (*env)->GetStringUTFChars(env, runtime_root, 0);
    if (utf == 0) {
        return JNI_FALSE;
    }
    size_t len = strlen(utf);
    int ok = len > 1 && len < sizeof questruby_runtime_root && utf[0] == '/';
    if (ok) {
        memcpy(questruby_runtime_root, utf, len + 1);
    }
    (*env)->ReleaseStringUTFChars(env, runtime_root, utf);
    return ok ? JNI_TRUE : JNI_FALSE;
}

/* Returns the last recorded start/eval failure (empty if none).
 * Intended host: NativeSmoke.lastError() */
JNIEXPORT jstring JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_lastError(
        JNIEnv *env, jclass clazz) {
    (void) clazz;
    return (*env)->NewStringUTF(env, questruby_last_error);
}

/* Returns the structured last-error record the shim filled in
 * (QuestRuby.last_error: kind, script, class, message), joined with
 * unit separators; empty when none or Ruby not started. Must run on
 * the Ruby thread. Intended host: NativeSmoke.lastErrorRecord() */
JNIEXPORT jstring JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_lastErrorRecord(
        JNIEnv *env, jclass clazz) {
    (void) clazz;
    if (!questruby_ruby_started ||
        !pthread_equal(pthread_self(), questruby_ruby_thread)) {
        return (*env)->NewStringUTF(env, "");
    }
    int state = 0;
    questruby_value joined = rb_eval_string_protect(
        "(QuestRuby.last_error || []).join(\"\\x1f\")", &state);
    if (state != 0) {
        return (*env)->NewStringUTF(env, "");
    }
    const char *text = rb_string_value_cstr(&joined);
    return (*env)->NewStringUTF(env, text != 0 ? text : "");
}

/* Changes the process working directory to the game directory so the
 * shim's '.' $LOAD_PATH entry (slice C) resolves game-relative
 * requires the way RGSS-era scripts expect. Process-wide, so call it
 * on the Ruby thread before loading game scripts. Returns JNI_FALSE
 * for a null/non-absolute path or a failed chdir.
 * Intended host: NativeSmoke.chdir(String) */
JNIEXPORT jboolean JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_chdir(
        JNIEnv *env, jclass clazz, jstring dir) {
    (void) clazz;
    if (dir == 0) {
        return JNI_FALSE;
    }
    const char *utf = (*env)->GetStringUTFChars(env, dir, 0);
    if (utf == 0) {
        return JNI_FALSE;
    }
    int ok = utf[0] == '/' && chdir(utf) == 0;
    (*env)->ReleaseStringUTFChars(env, dir, utf);
    return ok ? JNI_TRUE : JNI_FALSE;
}
