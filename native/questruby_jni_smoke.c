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
#include <stdint.h>

typedef uintptr_t questruby_value;

extern void ruby_sysinit(int *argc, char ***argv);
extern void ruby_init(void);
extern void ruby_init_loadpath(void);
extern questruby_value rb_eval_string_protect(const char *str, int *state);
extern long rb_num2long(questruby_value value);

static int questruby_ruby_started = 0;

static int questruby_start_ruby(void) {
    if (questruby_ruby_started) {
        return 0;
    }
    int argc = 0;
    char **argv = 0;
    ruby_sysinit(&argc, &argv);
    ruby_init();
    ruby_init_loadpath();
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
    if (expression == 0 || questruby_start_ruby() != 0) {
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
