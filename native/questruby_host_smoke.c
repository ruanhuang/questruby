/* QuestRuby Phase 1 spike, step 3 slice B + step 4 slice A (host-side).
 *
 * Runs the same CRuby start/eval sequence as the JNI smoke module on the
 * CI host, proving the pinned interpreter actually executes a synthetic
 * expression and returns the expected Integer. Android emulator/device
 * execution remains a later slice. Apache-2.0; CRuby is BSD-2-Clause
 * (see NOTICE and docs/LICENSE-POLICY.md).
 */
#include <stdint.h>
#include <stdio.h>

typedef uintptr_t questruby_value;

extern void ruby_sysinit(int *argc, char ***argv);
extern void ruby_init_stack(volatile questruby_value *addr);
extern void ruby_init(void);
extern void ruby_init_loadpath(void);
extern void ruby_script(const char *name);
extern void *ruby_options(int argc, char **argv);
extern int ruby_process_options(void *node);
extern questruby_value rb_gc_disable(void);
extern questruby_value rb_gc_enable(void);
extern questruby_value rb_eval_string_protect(const char *str, int *state);
extern questruby_value rb_errinfo(void);
extern questruby_value rb_inspect(questruby_value value);
extern long rb_num2long(questruby_value value);
extern char *rb_string_value_cstr(volatile questruby_value *value);

int main(int argc, char **argv) {
    /* Line-buffered so a crash cannot swallow probe output when
     * stdout is redirected to smoke.log (run 52674015460 log was
     * empty past the header). */
    setvbuf(stdout, NULL, _IOLBF, 0);
    ruby_sysinit(&argc, &argv);
    /* RUBY_INIT_STACK equivalent: without telling CRuby where this
     * thread's stack bottom is, its GC stack scan is wrong and live
     * objects get collected/corrupted (observed: Marshal check raised
     * NoMethodError naming a garbled Symbol object). */
    volatile questruby_value stack_anchor = 0;
    ruby_init_stack(&stack_anchor);
    /* No rb_gc_disable() before ruby_init: run 52674015460 produced
     * no host-smoke output at all, consistent with touching GC state
     * before it exists. The double-libruby link (build-host vs
     * host-prefix) is fixed in cruby-spike.yml instead. */
    ruby_init();
    /* Diagnostic (2026-12-30): GC-disable after ruby_script did NOT
     * restore Marshal.load/RUBY_DESCRIPTION (run 52669762905), so the
     * loss happens during init itself. Probe Marshal immediately
     * after ruby_init, disable GC at the earliest possible point,
     * then probe again after loadpath/script: this pinpoints whether
     * ruby_init or ruby_init_loadpath loses the entries. */
    {
        int state = 0;
        questruby_value r = rb_eval_string_protect(
            "Marshal.methods(false).sort.inspect", &state);
        questruby_value inspected =
            rb_inspect(state != 0 ? rb_errinfo() : r);
        printf("early probe after ruby_init state=%d: %s\n", state,
               rb_string_value_cstr(&inspected));
    }
    /* Canonical options sequence (2026-12-30): ruby_init alone loses
     * Marshal.load/GC.start/RUBY_DESCRIPTION during init (runs
     * 52671922509, 52675949026) and single-libruby was not the cause.
     * ruby_options/ruby_process_options is the sequence the ruby
     * binary itself uses after ruby_init; it also sets loadpath and
     * script name, replacing ruby_init_loadpath/ruby_script here. */
    {
        char *options_argv[] = {(char *)"questruby-host-smoke",
                                (char *)"-e", (char *)"", NULL};
        void *node = ruby_options(3, options_argv);
        int status = ruby_process_options(node);
        printf("ruby_process_options status=%d\n", status);
    }

    /* Diagnostics (2026-12-30): Marshal check raises NoMethodError
     * naming a garbled Symbol even after ruby_init_stack, while the
     * installed ruby passes. Print Marshal's method tables and try
     * send/visibility probes so the next CI log shows the real state
     * instead of another guessed fix. Probes never fail the run. */
    static const char *probes[] = {
        "Marshal.methods(false).sort.inspect",
        "Marshal.private_methods(false).sort.inspect",
        "Marshal.respond_to?(:dump).inspect",
        "Marshal.singleton_methods(false).sort.inspect",
        "Marshal.send(:dump, [1, 2, 3]).bytesize.inspect",
        ":dump.inspect",
        "RUBY_DESCRIPTION",
        ":load.inspect",
        "Marshal.private_instance_methods(false).sort.inspect",
        "defined?(RUBY_DESCRIPTION).inspect",
        "GC.methods(false).sort.inspect",
        "RUBY_VERSION",
        "Marshal.respond_to?(:load).inspect",
        "Object.constants.grep(/RUBY/).sort.inspect",
    };
    for (size_t i = 0; i < sizeof(probes) / sizeof(probes[0]); i++) {
        int state = 0;
        questruby_value result =
            rb_eval_string_protect(probes[i], &state);
        if (state != 0) {
            questruby_value inspected = rb_inspect(rb_errinfo());
            printf("probe %s raised (state=%d): %s\n", probes[i], state,
                   rb_string_value_cstr(&inspected));
        } else {
            questruby_value inspected = rb_inspect(result);
            printf("probe %s = %s\n", probes[i],
                   rb_string_value_cstr(&inspected));
        }
    }

    /* Synthetic checks only: no game/RTP/proprietary data. Marshal is
     * core CRuby; encoding conversion covers the Shift_JIS -> UTF-8 path
     * RGSS-era text needs. zlib (an extension) is a later slice. */
    static const struct { const char *expr; long expected; } checks[] = {
        {"40 + 2", 42},
        {"GC.start; 7", 7},
        {"a = Marshal.load(Marshal.dump([1, 2, 3])); a[0] + a[1] + a[2]", 6},
        {"Marshal.load(Marshal.dump({'k' => 'v'}))['k'].length", 1},
        {"'abc'.encode('UTF-8').bytesize", 3},
        {"\"\\x82\\xa0\".dup.force_encoding('Shift_JIS')"
         ".encode('UTF-8').length", 1},
    };
    for (size_t i = 0; i < sizeof(checks) / sizeof(checks[0]); i++) {
        int state = 0;
        questruby_value result =
            rb_eval_string_protect(checks[i].expr, &state);
        if (state != 0) {
            /* $! is cleared by the next eval, so read the exception
             * directly: rb_errinfo + rb_inspect (previous diagnostic
             * printed "(no message)" for exactly that reason). */
            questruby_value inspected = rb_inspect(rb_errinfo());
            printf("FAIL: %s raised (state=%d): %s\n", checks[i].expr,
                   state, rb_string_value_cstr(&inspected));
            return 1;
        }
        long value = rb_num2long(result);
        printf("evalLong(%s) = %ld (expected %ld)\n",
               checks[i].expr, value, checks[i].expected);
        if (value != checks[i].expected) {
            printf("FAIL: expected %ld\n", checks[i].expected);
            return 1;
        }
    }
    printf("PASS: host CRuby smoke (eval + Marshal + encoding)\n");
    return 0;
}
