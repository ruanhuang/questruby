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

typedef uintptr_t questruby_value;

extern void ruby_sysinit(int *argc, char ***argv);
extern void ruby_init_stack(volatile questruby_value *addr);
extern void ruby_init(void);
extern void *ruby_options(int argc, char **argv);
extern int ruby_executable_node(void *node, int *status);
extern questruby_value rb_eval_string_protect(const char *str, int *state);
extern long rb_num2long(questruby_value value);

static int questruby_ruby_started = 0;
static pthread_t questruby_ruby_thread;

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
        return pthread_equal(pthread_self(), questruby_ruby_thread) ? 0 : -1;
    }
    static char arg0[] = "questruby";
    static char arg1[] = "-e";
    static char arg2[] = "";
    char *argv[] = {arg0, arg1, arg2, 0};
    int argc = 3;
    char **argv_ptr = argv;
    ruby_sysinit(&argc, &argv_ptr);
    ruby_init_stack(stack_anchor);
    ruby_init();
    void *node = ruby_options(3, argv);
    int status = 0;
    if (!ruby_executable_node(node, &status)) {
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
        return (jlong) INT64_MIN;
    }
    return (jlong) rb_num2long(result);
}
