/* QuestRuby Phase 1 spike, step 3 slice B (host-side equivalent).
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
extern void ruby_init(void);
extern void ruby_init_loadpath(void);
extern questruby_value rb_eval_string_protect(const char *str, int *state);
extern long rb_num2long(questruby_value value);

int main(int argc, char **argv) {
    ruby_sysinit(&argc, &argv);
    ruby_init();
    ruby_init_loadpath();

    int state = 0;
    questruby_value result = rb_eval_string_protect("40 + 2", &state);
    if (state != 0) {
        printf("FAIL: Ruby exception state=%d\n", state);
        return 1;
    }
    long value = rb_num2long(result);
    printf("evalLong(\"40 + 2\") = %ld\n", value);
    if (value != 42) {
        printf("FAIL: expected 42\n");
        return 1;
    }
    printf("PASS: host CRuby smoke\n");
    return 0;
}
