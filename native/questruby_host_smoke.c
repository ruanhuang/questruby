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
extern long rb_num2long(questruby_value value);
extern char *rb_string_value_cstr(volatile questruby_value *value);

int main(int argc, char **argv) {
    /* Line-buffered so a crash cannot swallow output when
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
    /* Canonical options sequence (2026-12-30): ruby_init alone loses
     * Marshal.load/GC.start/RUBY_DESCRIPTION during init (runs
     * 52671922509, 52675949026) and single-libruby was not the cause.
     * ruby_options is what the ruby binary itself calls; it runs
     * ruby_init internally, sets loadpath/script name, and compiles
     * the -e source. Earlier attempts declared
     * ruby_process_options(void*) and called it on the node, but its
     * real signature is void* ruby_process_options(int, char**) --
     * identical to ruby_options (include/ruby/internal/interpreter.h)
     * -- so the node pointer was read as argc with a garbage argv:
     * run 52678139156 segfaulted in rb_call_builtin_inits and run
     * 52679266275 died with no output at all. Do not call
     * ruby_run_node here: it runs the node and exits the process;
     * this smoke only needs the initialized interpreter.
     * gdb run 52686349509 (commit 6fc471e) proved ruby_options does
     * NOT call ruby_init itself: it segfaulted at eval.c:115
     * EC_PUSH_TAG(ec) with no execution context. The ruby binary's
     * own sequence is sysinit -> RUBY_INIT_STACK -> ruby_init ->
     * ruby_options, so ruby_init must run first here too; the
     * earlier "double init" segfault was the wrong
     * ruby_process_options signature, not double initialization. */
    ruby_init();
    printf("host smoke: calling ruby_options\n");
    {
        /* argv[0] mimics the installed ruby invocation that passes
         * the same checks in smoke.log: ruby_options derives the
         * interpreter prefix/loadpath from argv[0], and run
         * 52680592162 died silently inside ruby_options with a bare
         * "questruby-host-smoke" argv[0] (no slash, not on PATH).
         * Discriminating test: if this goes green, prefix
         * resolution from argv[0] was the cause and the real fix is
         * explicit prefix/loadpath setup for embedding. */
        /* Writable buffers, not string literals: run 52682403886
         * segfaulted (exit 139) inside ruby_options even with the
         * mimicked argv[0], so argv0 content was not the cause.
         * ruby_options/setproctitle may write into argv strings in
         * place; literals live in read-only memory. The real ruby
         * binary passes its writable main() argv. */
        char arg0[] = "./host-prefix/bin/ruby";
        char arg1[] = "-e";
        char arg2[] = "";
        char *options_argv[] = {arg0, arg1, arg2, NULL};
        void *node = ruby_options(3, options_argv);
        int status = 0;
        int executable = ruby_executable_node(node, &status);
        printf("ruby_options node=%p executable=%d status=%d\n",
               node, executable, status);
        if (!executable) {
            printf("FAIL: ruby_options asked for immediate exit\n");
            return 1;
        }
    }

    /* Synthetic checks only: no game/RTP/proprietary data. Marshal is
     * core CRuby; encoding conversion covers the Shift_JIS -> UTF-8 path
     * RGSS-era text needs. zlib is a CRuby extension (not vendored
     * here); the require proves the installed extension loadpath works
     * and the synthetic round-trip matches RGSS script-data handling. */
    static const struct { const char *expr; long expected; } checks[] = {
        {"40 + 2", 42},
        {"GC.start; 7", 7},
        {"a = Marshal.load(Marshal.dump([1, 2, 3])); a[0] + a[1] + a[2]", 6},
        {"Marshal.load(Marshal.dump({'k' => 'v'}))['k'].length", 1},
        {"'abc'.encode('UTF-8').bytesize", 3},
        {"\"\\x82\\xa0\".dup.force_encoding('Shift_JIS')"
         ".encode('UTF-8').length", 1},
        {"require 'zlib'; s = 'questruby-synthetic'; "
         "Zlib::Inflate.inflate(Zlib::Deflate.deflate(s)) == s ? 1 : 0", 1},
        /* Phase 2 compat shim slice A (installed below before checks). */
        {"Fixnum == Integer && Bignum == Integer ? 1 : 0", 1},
        {"File.exists?('/') && Dir.exists?('/') ? 1 : 0", 1},
        {"42.is_a?(Fixnum) ? 1 : 0", 1},
        {"$KCODE == 'u' ? 1 : 0", 1},
        {"Encoding.default_external == Encoding::UTF_8 ? 1 : 0", 1},
        {"$LOAD_PATH.include?('.') ? 1 : 0", 1},
        {"$KCODE = 's'; Encoding.default_external == "
         "Encoding::Shift_JIS ? 1 : 0", 1},
        {"$KCODE = 'u'; Encoding.default_external == "
         "Encoding::UTF_8 ? 1 : 0", 1},
        {"c = Color.new(300, -5, 128); "
         "c.red == 255 && c.green == 0 && c.blue == 128 && "
         "c.alpha == 255 ? 1 : 0", 1},
        {"c = Color.new(1, 2, 3, 4); c.set(9, 8, 7); "
         "c == Color.new(9, 8, 7, 255) ? 1 : 0", 1},
        {"t = Tone.new(300, -300, 128, 999); "
         "t.red == 255 && t.green == -255 && t.blue == 128 && "
         "t.gray == 255 ? 1 : 0", 1},
        {"t = Tone.new(1, 2, 3, 4); t.set(-9, 8, -7); "
         "t == Tone.new(-9, 8, -7, 0) ? 1 : 0", 1},
        {"r = Rect.new(1, 2, 30, 40); "
         "r.x == 1 && r.y == 2 && r.width == 30 && "
         "r.height == 40 && !r.empty? ? 1 : 0", 1},
        {"r = Rect.new; r.empty? && r == Rect.new(0, 0, 0, 0) ? 1 : 0", 1},
        {"r = Rect.new(1, 2, 3, 4); r.set(-5, 6, 0, 7); "
         "r.empty? && r == Rect.new(-5, 6, 0, 7) ? 1 : 0", 1},
        {"t = Table.new(2, 3); t[1, 2] = 7; "
         "t.xsize == 2 && t.ysize == 3 && t.zsize == 1 && "
         "t[1, 2] == 7 && t[0, 0] == 0 ? 1 : 0", 1},
        {"t = Table.new(2, 2, 2); t[1, 1, 1] = 9; t.resize(3, 2, 2); "
         "t.xsize == 3 && t[1, 1, 1] == 9 && t[2, 0, 0] == 0 ? 1 : 0", 1},
        {"t = Table.new(4); t[3] = 5; t[3] == 5 && t[9].nil? ? 1 : 0", 1},
        {"b = Bitmap.new(2, 2); b.width == 2 && b.height == 2 && "
         "b.rect == Rect.new(0, 0, 2, 2) && "
         "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) ? 1 : 0", 1},
        {"b = Bitmap.new(2, 2); "
         "b.set_pixel(1, 1, Color.new(10, 20, 30, 40)); "
         "b.get_pixel(1, 1) == Color.new(10, 20, 30, 40) && "
         "b.get_pixel(9, 9) == Color.new(0, 0, 0, 0) ? 1 : 0", 1},
        {"b = Bitmap.new(3, 3); "
         "b.fill_rect(1, 0, 2, 2, Color.new(255, 0, 0, 255)); "
         "b.fill_rect(Rect.new(0, 2, 1, 1), Color.new(0, 255, 0, 255)); "
         "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) && "
         "b.get_pixel(2, 1) == Color.new(255, 0, 0, 255) && "
         "b.get_pixel(0, 2) == Color.new(0, 255, 0, 255) ? 1 : 0", 1},
        {"b = Bitmap.new(3, 2); "
         "b.gradient_fill_rect(0, 0, 3, 1, Color.new(0, 0, 0, 255), "
         "Color.new(100, 200, 50, 255)); "
         "b.gradient_fill_rect(Rect.new(0, 1, 1, 1), "
         "Color.new(10, 20, 30, 40), Color.new(200, 0, 0, 255), true); "
         "b.get_pixel(0, 0) == Color.new(0, 0, 0, 255) && "
         "b.get_pixel(1, 0) == Color.new(50, 100, 25, 255) && "
         "b.get_pixel(2, 0) == Color.new(100, 200, 50, 255) && "
         "b.get_pixel(0, 1) == Color.new(10, 20, 30, 40) ? 1 : 0", 1},
        {"b = Bitmap.new(3, 3); "
         "b.set_pixel(1, 1, Color.new(255, 255, 255, 255)); "
         "b.blur.equal?(b) && "
         "b.get_pixel(1, 1) == Color.new(28, 28, 28, 28) && "
         "b.get_pixel(0, 0) == Color.new(64, 64, 64, 64) ? 1 : 0", 1},
        {"b = Bitmap.new(3, 3); "
         "b.fill_rect(0, 0, 3, 3, Color.new(9, 9, 9, 255)); "
         "b.clear_rect(1, 1, 1, 1); "
         "b.clear_rect(Rect.new(0, 0, 1, 1)); "
         "b.get_pixel(1, 1) == Color.new(0, 0, 0, 0) && "
         "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) && "
         "b.get_pixel(2, 2) == Color.new(9, 9, 9, 255) ? 1 : 0", 1},
        {"s = Bitmap.new(2, 1); s.fill_rect(0, 0, 2, 1, "
         "Color.new(100, 0, 0, 255)); b = Bitmap.new(3, 2); "
         "b.blt(1, 1, s, Rect.new(0, 0, 2, 1)).equal?(b) && "
         "b.get_pixel(1, 1) == Color.new(100, 0, 0, 255) && "
         "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) && "
         "b.blt(0, 0, s, Rect.new(0, 0, 1, 1), 0) && "
         "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) ? 1 : 0", 1},
        {"s = Bitmap.new(1, 1); s.set_pixel(0, 0, "
         "Color.new(100, 0, 0, 255)); b = Bitmap.new(2, 2); "
         "b.stretch_blt(Rect.new(0, 0, 2, 2), s, "
         "Rect.new(0, 0, 1, 1)).equal?(b) && "
         "b.get_pixel(1, 1) == Color.new(100, 0, 0, 255) && "
         "b.get_pixel(0, 1) == Color.new(100, 0, 0, 255) ? 1 : 0", 1},
        {"b = Bitmap.new(2, 1); b.set_pixel(0, 0, "
         "Color.new(255, 0, 0, 255)); b.set_pixel(1, 0, "
         "Color.new(128, 128, 128, 200)); "
         "b.hue_change(120).equal?(b) && "
         "b.get_pixel(0, 0) == Color.new(0, 255, 0, 255) && "
         "b.get_pixel(1, 0) == Color.new(128, 128, 128, 200) ? 1 : 0", 1},
        {"b = Bitmap.new(3, 3); b.fill_rect(0, 0, 3, 3, "
         "Color.new(10, 20, 30, 255)); "
         "b.radial_blur(120, 16).equal?(b) && "
         "b.get_pixel(1, 1) == Color.new(10, 20, 30, 255) && "
         "b.get_pixel(0, 0) == Color.new(10, 20, 30, 255) ? 1 : 0", 1},
        {"b = Bitmap.new(64, 32); b.font.size == 24 && "
         "b.text_size('AB') == Rect.new(0, 0, 24, 24) && "
         "b.text_size('').width == 0 && "
         "b.draw_text(0, 0, 64, 32, 'AB').equal?(b) && "
         "b.draw_text(Rect.new(0, 0, 64, 32), 'AB', 1).equal?(b) "
         "? 1 : 0", 1},
        {"def QuestRuby.render_text(str, size, bold, italic, argb, w, h, align); ([255, 0, 0, 255] + [0, 0, 0, 0] * (w * h - 1)).join(','); end; def QuestRuby.measure_text(str, size, bold, italic); str.length * 7; end; b = Bitmap.new(4, 2); b.draw_text(1, 1, 2, 1, 'AB'); ok = b.get_pixel(1, 1) == Color.new(255, 0, 0, 255) && b.get_pixel(2, 1) == Color.new(0, 0, 0, 0) && b.text_size('ABC') == Rect.new(0, 0, 21, 24); class << QuestRuby; remove_method :render_text; remove_method :measure_text; end; ok && b.text_size('AB') == Rect.new(0, 0, 24, 24) ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; ts = Bitmap.new(256, 64); ts.fill_rect(0, 0, 32, 32, Color.new(255, 0, 0, 255)); ts.fill_rect(32, 0, 32, 32, Color.new(0, 255, 0, 255)); md = Table.new(2, 1, 3); md[0, 0, 0] = 384; md[1, 0, 0] = 385; md[0, 0, 1] = 100; pr = Table.new(400); pr[385] = 1; tm = Tilemap.new; tm.tileset = ts; tm.map_data = md; tm.priorities = pr; layers = tm.composed_layers(64, 32); ok = layers.size == 2 && layers[0][1].get_pixel(32, 32) == Color.new(255, 0, 0, 255) && layers[0][1].get_pixel(64, 32) == Color.new(0, 0, 0, 0) && layers[1][1].get_pixel(64, 32) == Color.new(0, 255, 0, 255) && layers[0][2] == -32; ground_id = layers[0][1].object_id; tm.ox = 16; sub = tm.composed_layers(64, 32); ok = ok && sub[0][1].object_id == ground_id && sub[0][2] == -48; tm.ox = 0; ok = ok && QuestRuby.scene_snapshot.size == 2; tm.dispose; ok = ok && QuestRuby.scene_snapshot.empty?; Tilemap.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; a5 = Bitmap.new(256, 64); a5.fill_rect(0, 32, 32, 32, Color.new(255, 0, 0, 255)); bs = Bitmap.new(288, 64); bs.fill_rect(256, 32, 32, 32, Color.new(0, 255, 0, 255)); md = Table.new(2, 1, 3); md[0, 0, 0] = 1544; md[1, 0, 2] = 136; md[0, 0, 1] = 2816; tm = Tilemap.new; tm.bitmaps[4] = a5; tm.bitmaps[5] = bs; tm.map_data = md; layers = tm.composed_layers(64, 32); ok = layers.size == 2 && layers[0][1].get_pixel(32, 32) == Color.new(255, 0, 0, 255) && layers[0][1].get_pixel(64, 32) == Color.new(0, 255, 0, 255) && QuestRuby.scene_snapshot.size == 2; tm.dispose; ok = ok && QuestRuby.scene_snapshot.empty?; Tilemap.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; a2 = Bitmap.new(512, 384); a2.fill_rect(32, 64, 16, 16, Color.new(255, 0, 0, 255)); a2.fill_rect(16, 64, 16, 16, Color.new(0, 255, 0, 255)); a2.fill_rect(32, 48, 16, 16, Color.new(0, 0, 255, 255)); a2.fill_rect(16, 48, 16, 16, Color.new(255, 255, 0, 255)); a2.fill_rect(32, 0, 16, 16, Color.new(255, 0, 255, 255)); a2.fill_rect(0, 32, 16, 16, Color.new(255, 255, 255, 255)); a2.fill_rect(48, 32, 16, 16, Color.new(0, 255, 255, 255)); a2.fill_rect(0, 80, 16, 16, Color.new(255, 128, 0, 255)); a2.fill_rect(48, 80, 16, 16, Color.new(128, 0, 255, 255)); a2.fill_rect(16, 32, 16, 16, Color.new(128, 128, 128, 255)); a2.fill_rect(0, 48, 16, 16, Color.new(128, 64, 0, 255)); a2.fill_rect(0, 0, 32, 32, Color.new(0, 128, 128, 255)); check = lambda do |id| md = Table.new(1, 1, 3); md[0, 0, 0] = id; tm = Tilemap.new; tm.bitmaps[1] = a2; tm.map_data = md; g = tm.composed_layers(32, 32)[0][1]; px = [g.get_pixel(40, 40), g.get_pixel(56, 40), g.get_pixel(40, 56), g.get_pixel(56, 56)]; tm.dispose; px end; red = Color.new(255, 0, 0, 255); green = Color.new(0, 255, 0, 255); blue = Color.new(0, 0, 255, 255); yellow = Color.new(255, 255, 0, 255); ok = check.call(2816) == [red, green, blue, yellow]; ok = ok && check.call(2817) == [Color.new(255, 0, 255, 255), green, blue, yellow]; ok = ok && check.call(2862) == [Color.new(255, 255, 255, 255), Color.new(0, 255, 255, 255), Color.new(255, 128, 0, 255), Color.new(128, 0, 255, 255)]; ok = ok && check.call(2850) == [Color.new(255, 255, 255, 255), Color.new(128, 128, 128, 255), Color.new(128, 64, 0, 255), yellow]; teal = Color.new(0, 128, 128, 255); ok = ok && check.call(2863) == [teal, teal, teal, teal]; Tilemap.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; a3 = Bitmap.new(512, 256); a3.fill_rect(32, 32, 16, 16, Color.new(255, 0, 0, 255)); a3.fill_rect(16, 32, 16, 16, Color.new(0, 255, 0, 255)); a3.fill_rect(32, 16, 16, 16, Color.new(0, 0, 255, 255)); a3.fill_rect(16, 16, 16, 16, Color.new(255, 255, 0, 255)); a3.fill_rect(0, 0, 16, 16, Color.new(255, 255, 255, 255)); a3.fill_rect(48, 0, 16, 16, Color.new(0, 255, 255, 255)); a3.fill_rect(0, 48, 16, 16, Color.new(255, 128, 0, 255)); a3.fill_rect(48, 48, 16, 16, Color.new(128, 0, 255, 255)); a3.fill_rect(0, 32, 16, 16, Color.new(255, 0, 255, 255)); a3.fill_rect(0, 16, 16, 16, Color.new(128, 128, 128, 255)); a4 = Bitmap.new(512, 480); a4.fill_rect(32, 64, 16, 16, Color.new(255, 0, 0, 255)); a4.fill_rect(16, 64, 16, 16, Color.new(0, 255, 0, 255)); a4.fill_rect(32, 48, 16, 16, Color.new(0, 0, 255, 255)); a4.fill_rect(16, 48, 16, 16, Color.new(255, 255, 0, 255)); a4.fill_rect(0, 96, 16, 16, Color.new(255, 255, 255, 255)); a4.fill_rect(48, 96, 16, 16, Color.new(0, 255, 255, 255)); a4.fill_rect(0, 144, 16, 16, Color.new(255, 128, 0, 255)); a4.fill_rect(48, 144, 16, 16, Color.new(128, 0, 255, 255)); a4.fill_rect(0, 160, 32, 32, Color.new(0, 128, 128, 255)); check = lambda do |id| md = Table.new(1, 1, 3); md[0, 0, 0] = id; tm = Tilemap.new; tm.bitmaps[2] = a3; tm.bitmaps[3] = a4; tm.map_data = md; g = tm.composed_layers(32, 32)[0][1]; px = [g.get_pixel(40, 40), g.get_pixel(56, 40), g.get_pixel(40, 56), g.get_pixel(56, 56)]; tm.dispose; px end; red = Color.new(255, 0, 0, 255); green = Color.new(0, 255, 0, 255); blue = Color.new(0, 0, 255, 255); yellow = Color.new(255, 255, 0, 255); white = Color.new(255, 255, 255, 255); cyan = Color.new(0, 255, 255, 255); orange = Color.new(255, 128, 0, 255); purple = Color.new(128, 0, 255, 255); ok = check.call(4352) == [red, green, blue, yellow]; ok = ok && check.call(4367) == [white, cyan, orange, purple]; ok = ok && check.call(4353) == [Color.new(255, 0, 255, 255), green, Color.new(128, 128, 128, 255), yellow]; ok = ok && check.call(5888) == [red, green, blue, yellow]; ok = ok && check.call(6287) == [white, cyan, orange, purple]; teal = Color.new(0, 128, 128, 255); ok = ok && check.call(6703) == [teal, teal, teal, teal]; ok = ok && check.call(4368).all? { |c| c.alpha == 0 }; Tilemap.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; b = Bitmap.new(2, 2); s = Sprite.new; s.bitmap = b; s.blend_type = 1; s.tone = Tone.new(10, -20, 30, 40); s.color = Color.new(1, 2, 3, 4); r = QuestRuby.scene_snapshot[0]; s.angle = 90; r = QuestRuby.scene_snapshot[0]; ok = r.size == 31 && r[19] == 1 && r[28] == 90000 && r[29] == 0 && r[30] == 0 && r[20] == 10 && r[21] == -20 && r[22] == 30 && r[23] == 40 && r[24] == 1 && r[27] == 4; s.dispose; pl = Plane.new; pl.bitmap = Bitmap.new(10, 10); pl.zoom_x = 2.0; pl.zoom_y = 3.0; rows = QuestRuby.scene_snapshot; ok = ok && !rows.empty? && rows[0][16] == 20 && rows[0][17] == 30; pl.dispose; Sprite.clear_registry; Plane.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Viewport.clear_registry; vp = Viewport.new(0, 0, 100, 100); vp.tone = Tone.new(1, 2, 3, 4); vp.color = Color.new(0, 0, 255, 128); s = Sprite.new(vp); s.bitmap = Bitmap.new(2, 2); s.tone = Tone.new(10, 0, 0, 0); s.flash(Color.new(255, 0, 0, 200), 4); rows = QuestRuby.scene_snapshot; r = rows[0]; ok = rows.size == 2 && r[20] == 11 && r[23] == 4 && r[24] == 255 && r[25] == 0 && r[26] == 0 && r[27] == 200 && rows[1][0] == 4999 && rows[1][8] == 128 && rows[1][16] == 100 && rows[1][17] == 100 && QuestRuby.bitmap_rows(rows[1][13])[2] == [0, 0, 255, 255]; s.update; s.update; vp.flash(Color.new(0, 255, 0, 255), 2); rows = QuestRuby.scene_snapshot; ok = ok && rows[0][24] == 255 && rows[0][27] == 100 && rows[1][8] == 255 && QuestRuby.bitmap_rows(rows[1][13])[2] == [0, 255, 0, 255]; vp.update; vp.update; s.update; s.update; rows = QuestRuby.scene_snapshot; ok = ok && rows.size == 2 && rows[0][27] == 0 && rows[1][8] == 128 && QuestRuby.bitmap_rows(rows[1][13])[2] == [0, 0, 255, 255] && s.flash_rgba.nil? && vp.flash_rgba.nil?; s.flash(Color.new(255, 0, 0, 255), 5); s.flash(nil, 5); ok = ok && s.flash_rgba.nil?; s.dispose; ok = ok && QuestRuby.scene_snapshot.size == 1; pl = Plane.new; pl.bitmap = Bitmap.new(4, 4); pl.flash(Color.new(10, 20, 30, 90), 3); pl.update; r = QuestRuby.scene_snapshot[0]; ok = ok && r[24] == 10 && r[25] == 20 && r[26] == 30 && r[27] == 60; pl.dispose; vp.dispose; ok = ok && QuestRuby.scene_snapshot.empty?; Sprite.clear_registry; Plane.clear_registry; Viewport.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; w = Window.new(0, 0, 64, 64); w.windowskin = Bitmap.new(128, 128); w.openness = 128; r = QuestRuby.scene_snapshot[0]; ok = r[3] == 16 && r[17] == 32 && r[10] == 16 && r[12] == 32 && r[8] == 128; w.openness = 255; r = QuestRuby.scene_snapshot[0]; ok = ok && r[3] == 0 && r[17] == 64; w.dispose; Window.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; s = Sprite.new; s.bitmap = Bitmap.new(10, 40); s.bush_depth = 12; rows = QuestRuby.scene_snapshot; ok = rows.size == 2 && rows[0][7] == 28 && rows[0][17] == 28 && rows[0][8] == 255 && rows[1][3] == 28 && rows[1][5] == 28 && rows[1][7] == 12 && rows[1][17] == 12 && rows[1][8] == 128; s.bush_depth = 99; rows = QuestRuby.scene_snapshot; ok = ok && rows.size == 1 && rows[0][8] == 128 && rows[0][7] == 40; s.bush_depth = 0; ok = ok && QuestRuby.scene_snapshot.size == 1; s.dispose; Sprite.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; s = Sprite.new; s.bitmap = Bitmap.new(4, 8); s.wave_amp = 4; s.wave_length = 8; rows = QuestRuby.scene_snapshot; ok = rows.size == 8 && rows.map { |r| r[2] } == [0, 3, 4, 3, 0, -3, -4, -3] && rows[2][3] == 2 && rows[2][7] == 1; s.wave_phase = 90; rows = QuestRuby.scene_snapshot; ok = ok && rows[0][2] == 4 && rows[2][2] == 0; s.wave_amp = 0; ok = ok && QuestRuby.scene_snapshot.size == 1; s.wave_phase = 90; s.wave_speed = 360; s.update; ok = ok && s.wave_phase == 96; s.wave_speed = 120; s.update; ok = ok && s.wave_phase == 98; s.wave_phase = 359; s.wave_speed = 360; s.update; ok = ok && s.wave_phase == 5; s.wave_speed = 0; s.update; ok = ok && s.wave_phase == 5; s.dispose; Sprite.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; $pub = []; $had_hps = QuestRuby.respond_to?(:host_publish_scene); class << QuestRuby; alias_method :orig_hps, :host_publish_scene if QuestRuby.respond_to?(:host_publish_scene); end; def QuestRuby.host_publish_scene(payload); $pub << payload; nil; end; s = Sprite.new; s.bitmap = Bitmap.new(2, 2); QuestRuby.publish_scene; Graphics.freeze; s.x = 50; QuestRuby.publish_scene; ok = QuestRuby.frozen? && $pub.size == 2 && $pub[0] == $pub[1]; fc = Graphics.frame_count; Graphics.transition(2); blended = $pub[2].split(',').map(&:to_i); ok = ok && !QuestRuby.frozen? && $pub.size == 4 && Graphics.frame_count == fc + 2 && blended.size == 62 && blended[2] == 50 && blended[31] == 20000000 && blended[33] == 0 && blended[39] == 128 && $pub[3].split(',').size == 31; QuestRuby.publish_scene; ok = ok && $pub.size == 5 && $pub[4] == $pub[3] && $pub[4] != $pub[1]; class << QuestRuby; if $had_hps; alias_method :host_publish_scene, :orig_hps; remove_method :orig_hps; else; remove_method :host_publish_scene; end; end; s.dispose; Sprite.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Viewport.clear_registry; Graphics.resize_screen(4, 2); Graphics.brightness = 255; $pub = []; $had_hps = QuestRuby.respond_to?(:host_publish_scene); class << QuestRuby; alias_method :orig_hps, :host_publish_scene if QuestRuby.respond_to?(:host_publish_scene); end; def QuestRuby.host_publish_scene(payload); $pub << payload; nil; end; s = Sprite.new; s.bitmap = Bitmap.new(4, 2); s.bitmap.fill_rect(0, 0, 4, 2, Color.new(255, 0, 0, 255)); Graphics.freeze; s.dispose; Sprite.clear_registry; mask = Bitmap.new(4, 2); mask.fill_rect(2, 0, 2, 2, Color.new(255, 255, 255, 255)); QuestRuby.transition_scene(2, mask, 0) {}; row = $pub[0].split(',').map(&:to_i); px = QuestRuby.bitmap_rows(row[13])[2]; ok = !QuestRuby.frozen? && $pub.size == 2 && row.size == 31 && row[0] == 20000000 && row[16] == 4 && row[17] == 2 && px[3] == 0 && px[8] == 255 && px[11] == 255 && $pub[1] == ''; s2 = Sprite.new; s2.bitmap = Bitmap.new(4, 2); s2.bitmap.fill_rect(0, 0, 4, 2, Color.new(255, 0, 0, 255)); Graphics.freeze; s2.dispose; Sprite.clear_registry; $pub.clear; QuestRuby.transition_scene(4, mask, 255) {}; row = $pub[2].split(',').map(&:to_i); px = QuestRuby.bitmap_rows(row[13])[2]; ok = ok && $pub.size == 4 && px[3] == 0 && px[11] == 128; s3 = Sprite.new; s3.bitmap = Bitmap.new(2, 2); Graphics.freeze; $pub.clear; Graphics.transition(2, 'no-such-mask', 40); ok = ok && !QuestRuby.frozen? && $pub.size == 2 && $pub[0].split(',').size == 62 && $pub[1].split(',').size == 31; s3.dispose; Sprite.clear_registry; Graphics.resize_screen(640, 480); class << QuestRuby; if $had_hps; alias_method :host_publish_scene, :orig_hps; remove_method :orig_hps; else; remove_method :host_publish_scene; end; end; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Viewport.clear_registry; w = Window.new(0, 0, 64, 64); w.windowskin = Bitmap.new(128, 128); w.contents = Bitmap.new(10, 10); w.tone = Tone.new(10, 20, 30, 40); rows = QuestRuby.scene_snapshot; ok = rows.size == 2 && rows[0][20, 4] == [10, 20, 30, 40] && rows[1][20, 4] == [0, 0, 0, 0]; w.dispose; Window.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Graphics.resize_screen(64, 48); ok = QuestRuby.scene_snapshot.empty?; Graphics.brightness = 128; rows = QuestRuby.scene_snapshot; r = rows[0]; fetched = QuestRuby.bitmap_rows(r[13]); ok = ok && rows.size == 1 && r.size == 31 && r[8] == 127 && r[16] == 64 && r[17] == 48 && r[11] == 64 && r[12] == 48 && fetched[2] == [0, 0, 0, 255]; Graphics.fadeout(1); ok = ok && QuestRuby.scene_snapshot[0][8] == 255; Graphics.fadein(1); ok = ok && QuestRuby.scene_snapshot.empty?; Graphics.resize_screen(640, 480); ok ? 1 : 0", 1},
        {"Graphics.brightness = 255; seen = []; QuestRuby.frame_pump = ->(n) { seen << Graphics.brightness }; Graphics.fadeout(4); ok = seen == [191, 128, 64, 0] && Graphics.brightness == 0; seen = []; Graphics.fadein(2); QuestRuby.frame_pump = nil; ok = ok && seen == [128, 255] && Graphics.brightness == 255; Graphics.fadeout(0); ok = ok && Graphics.brightness == 0; Graphics.fadein(0); ok = ok && Graphics.brightness == 255; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; vp = Viewport.new(0, 0, 100, 100); vp.z = 2; s = Sprite.new(vp); s.bitmap = Bitmap.new(2, 2); s.z = 5; t = Sprite.new; t.bitmap = Bitmap.new(2, 2); t.z = 9999; rows = QuestRuby.scene_snapshot; ok = rows.size == 2 && rows[0][0] == 9999 && rows[1][0] == 20005; vp.z = 0; rows = QuestRuby.scene_snapshot; ok = ok && rows[0][0] == 5 && rows[1][0] == 9999; s.dispose; t.dispose; vp.dispose; Sprite.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Graphics.resize_screen(8, 6); Graphics.brightness = 255; s = Sprite.new; s.bitmap = Bitmap.new(2, 2); s.bitmap.fill_rect(0, 0, 2, 2, Color.new(255, 0, 0, 255)); s.x = 1; s.y = 1; snap = Graphics.snap_to_bitmap; ok = snap.width == 8 && snap.height == 6 && snap.get_pixel(1, 1) == Color.new(255, 0, 0, 255) && snap.get_pixel(0, 0).alpha == 0; Graphics.brightness = 128; snap2 = Graphics.snap_to_bitmap; ok = ok && snap2.get_pixel(1, 1) == Color.new(128, 0, 0, 255); Graphics.brightness = 255; Graphics.resize_screen(640, 480); s.dispose; Sprite.clear_registry; ok ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Graphics.resize_screen(4, 2); Graphics.brightness = 255; m = Sprite.new; m.bitmap = Bitmap.new(2, 1); m.bitmap.set_pixel(0, 0, Color.new(255, 0, 0, 255)); m.bitmap.set_pixel(1, 0, Color.new(0, 255, 0, 255)); m.mirror = true; snap = Graphics.snap_to_bitmap; ok = snap.get_pixel(0, 0) == Color.new(0, 255, 0, 255) && snap.get_pixel(1, 0) == Color.new(255, 0, 0, 255); Sprite.clear_registry; t = Sprite.new; t.bitmap = Bitmap.new(1, 1); t.bitmap.fill_rect(0, 0, 1, 1, Color.new(100, 100, 100, 255)); t.tone = Tone.new(50, 0, 0, 0); ok = ok && Graphics.snap_to_bitmap.get_pixel(0, 0) == Color.new(150, 100, 100, 255); t.tone = Tone.new(0, 0, 0, 0); t.color = Color.new(0, 0, 255, 255); ok = ok && Graphics.snap_to_bitmap.get_pixel(0, 0) == Color.new(0, 0, 255, 255); Sprite.clear_registry; bg = Sprite.new; bg.bitmap = Bitmap.new(1, 1); bg.bitmap.fill_rect(0, 0, 1, 1, Color.new(0, 0, 255, 255)); fg = Sprite.new; fg.z = 1; fg.bitmap = Bitmap.new(1, 1); fg.bitmap.fill_rect(0, 0, 1, 1, Color.new(255, 0, 0, 255)); fg.blend_type = 1; ok = ok && Graphics.snap_to_bitmap.get_pixel(0, 0) == Color.new(255, 0, 255, 255); bg.bitmap.fill_rect(0, 0, 1, 1, Color.new(255, 255, 255, 255)); fg.bitmap.fill_rect(0, 0, 1, 1, Color.new(100, 0, 0, 255)); fg.blend_type = 2; ok = ok && Graphics.snap_to_bitmap.get_pixel(0, 0) == Color.new(155, 255, 255, 255); Graphics.resize_screen(6, 6); Sprite.clear_registry; a = Sprite.new; a.x = 3; a.y = 4; a.bitmap = Bitmap.new(2, 1); a.bitmap.set_pixel(0, 0, Color.new(255, 0, 0, 255)); a.bitmap.set_pixel(1, 0, Color.new(0, 255, 0, 255)); a.angle = 90; snap = Graphics.snap_to_bitmap; ok = ok && snap.get_pixel(3, 3) == Color.new(255, 0, 0, 255) && snap.get_pixel(3, 2) == Color.new(0, 255, 0, 255) && snap.get_pixel(3, 4).alpha == 0; Graphics.resize_screen(640, 480); Sprite.clear_registry; ok ? 1 : 0", 1},
        {"b = Bitmap.new(1, 1); b.dispose; b.disposed? ? 1 : 0", 1},
        {"f = Font.new('Synthetic', 20); f.name == 'Synthetic' && "
         "f.size == 20 && !f.bold && !f.italic && "
         "f.color == Color.new(255, 255, 255, 255) ? 1 : 0", 1},
        {"Font.default_size = 18; f = Font.new; f.size == 18 && "
         "f.name.nil? ? 1 : 0", 1},
        {"f = Font.new; ok = f.outline && !f.shadow && f.out_color == Color.new(0, 0, 0, 128); f.outline = false; f.shadow = true; f.out_color = Color.new(1, 2, 3, 4); ok && !f.outline && f.shadow && f.out_color == Color.new(1, 2, 3, 4) && Font.default_outline && !Font.default_shadow ? 1 : 0", 1},
        {"v = Viewport.new(1, 2, 30, 40); "
         "v.rect == Rect.new(1, 2, 30, 40) && v.visible && "
         "v.z == 0 && v.ox == 0 && v.oy == 0 ? 1 : 0", 1},
        {"v = Viewport.new(Rect.new(5, 6, 7, 8)); v.z = 10; "
         "v.color = Color.new(1, 2, 3, 4); v.dispose; "
         "v.rect == Rect.new(5, 6, 7, 8) && v.z == 10 && "
         "v.color == Color.new(1, 2, 3, 4) && v.disposed? ? 1 : 0", 1},
        {"s = Sprite.new; s.visible && s.bitmap.nil? && "
         "s.opacity == 255 && s.zoom_x == 1.0 && s.width == 0 ? 1 : 0", 1},
        {"s = Sprite.new(Viewport.new(0, 0, 10, 10)); "
         "s.bitmap = Bitmap.new(4, 3); s.opacity = 999; s.dispose; "
         "s.src_rect == Rect.new(0, 0, 4, 3) && s.width == 4 && "
         "s.height == 3 && s.opacity == 255 && s.disposed? ? 1 : 0", 1},
        {"s = Sprite.new; ok = s.wave_amp == 0 && s.wave_length == 180 && s.wave_speed == 360 && s.wave_phase == 0; s.wave_amp = 5; s.wave_length = 90; s.wave_speed = 120; s.wave_phase = 45; ok && s.wave_amp == 5 && s.wave_length == 90 && s.wave_speed == 120 && s.wave_phase == 45 ? 1 : 0", 1},
        {"p = Plane.new; p.visible && p.bitmap.nil? && "
         "p.opacity == 255 && p.zoom_x == 1.0 && p.z == 0 ? 1 : 0", 1},
        {"p = Plane.new(Viewport.new(0, 0, 10, 10)); "
         "p.bitmap = Bitmap.new(4, 3); p.opacity = -5; p.ox = 7; "
         "p.dispose; p.bitmap.width == 4 && p.opacity == 0 && "
         "p.ox == 7 && p.disposed? ? 1 : 0", 1},
        {"w = Window.new; w.padding == 12 && w.padding_bottom == 12 && (w.padding_bottom = 18) == 18 && (w.padding = 20) == 20 && "
         "w.visible && w.active && w.opacity == 255 && "
         "w.openness == 255 && w.open? && w.contents.nil? ? 1 : 0", 1},
        {"w = Window.new(1, 2, 100, 50); w.contents = Bitmap.new(68, 18); "
         "w.opacity = 999; w.openness = 0; w.move(3, 4, 120, 60); "
         "w.dispose; w.x == 3 && w.width == 120 && w.opacity == 255 && "
         "w.close? && w.contents.width == 68 && w.disposed? ? 1 : 0", 1},
        {"Graphics.frame_rate == 60 && Graphics.width == 640 && "
         "Graphics.height == 480 && Graphics.brightness == 255 ? 1 : 0", 1},
        {"c = Graphics.frame_count; Graphics.update; Graphics.freeze; "
         "Graphics.transition; Graphics.fadeout(1); "
         "b = Graphics.brightness; Graphics.fadein(1); "
         "Graphics.resize_screen(544, 416); "
         "Graphics.frame_count == c + 11 && b == 0 && "
         "Graphics.brightness == 255 && Graphics.width == 544 && "
         "Graphics.height == 416 ? 1 : 0", 1},
        {"Graphics.play_movie('synthetic.ogv').nil? ? 1 : 0", 1},
        {"b = Graphics.snap_to_bitmap; b.is_a?(Bitmap) && b.width == Graphics.width && b.height == Graphics.height ? 1 : 0", 1},
        {"Graphics.brightness = 999; a = Graphics.brightness; "
         "Graphics.brightness = -5; b = Graphics.brightness; "
         "Graphics.brightness = 255; a == 255 && b == 0 && "
         "Graphics.brightness == 255 ? 1 : 0", 1},
        {"Graphics.frame_rate = 999; a = Graphics.frame_rate; "
         "Graphics.frame_rate = 1; b = Graphics.frame_rate; "
         "Graphics.frame_rate = 60; a == 120 && b == 10 && "
         "Graphics.frame_rate == 60 ? 1 : 0", 1},
        {"t = Tilemap.new; t.bitmaps[0] = Bitmap.new(32, 32); "
         "t.flags = Table.new(4); t.bitmaps.size == 9 && "
         "t.bitmaps[0].width == 32 && t.bitmaps[8].nil? && "
         "t.flags.xsize == 4 && t.visible && !t.disposed? ? 1 : 0", 1},
        {"Audio.bgm_play('synthetic', 80, 90, 12345); Audio.bgs_play('amb', 70, 100, 678); "
         "a = Audio.bgm_pos; b = Audio.bgs_pos; Audio.bgm_stop; Audio.bgs_stop; "
         "a == 12345 && b == 678 && Audio.bgm_pos == 0 && Audio.bgs_pos == 0 ? 1 : 0", 1},
        {"Audio.drain_commands; Audio.bgm_play('a,b', 80, 90, 123); "
         "Audio.se_play('hit', 70, 110); Audio.bgm_fade(500); "
         "Audio.bgs_stop; c = Audio.drain_commands; "
         "c == [[:play, :bgm, 'a,b', 80, 90, 123], "
         "[:play, :se, 'hit', 70, 110, 0], [:fade, :bgm, 500], "
         "[:stop, :bgs]] && Audio.drain_commands.empty? && "
         "Audio.state(:bgm).nil? ? 1 : 0", 1},
        {"s = Sprite.new; d = s.bush_opacity; s.bush_opacity = 999; "
         "a = s.bush_opacity; s.bush_opacity = -5; "
         "d == 128 && a == 255 && s.bush_opacity == 0 ? 1 : 0", 1},
        {"s = Sprite.new; p = Plane.new; s.blend_type = 99; "
         "p.blend_type = -1; a = s.blend_type; b = p.blend_type; "
         "s.blend_type = 1; a == 2 && b == 0 && s.blend_type == 1 ? 1 : 0", 1},
        {"RPG::BGM.new('synthetic', 80, 90).play(4321); "
         "RPG::BGS.new('amb', 70, 100).play(876); "
         "a = Audio.bgm_pos; b = Audio.bgs_pos; RPG::BGM.stop; RPG::BGS.stop; "
         "a == 4321 && b == 876 && Audio.bgm_pos == 0 && Audio.bgs_pos == 0 ? 1 : 0", 1},
        {"f = RPG::AudioFile.new('synthetic', 999, 999); a = [f.volume, f.pitch]; f.volume = -5; f.pitch = 1; a == [100, 150] && f.volume == 0 && f.pitch == 50 ? 1 : 0", 1},
        {"w = Window.new; w.padding = -5; w.padding_bottom = -1; a = [w.padding, w.padding_bottom]; w.padding = 20; a == [0, 0] && w.padding == 20 && w.padding_bottom == 0 ? 1 : 0", 1},
        {"s = Sprite.new; s.bush_depth = -8; a = s.bush_depth; s.bush_depth = 16; a == 0 && s.bush_depth == 16 ? 1 : 0", 1},
        {"s = Sprite.new; s.wave_amp = -4; a = s.wave_amp; s.wave_amp = 6; a == 0 && s.wave_amp == 6 ? 1 : 0", 1},
        {"s = Sprite.new; s.wave_length = 0; a = s.wave_length; s.wave_length = -10; b = s.wave_length; s.wave_length = 90; a == 1 && b == 1 && s.wave_length == 90 ? 1 : 0", 1},
        {"Graphics.resize_screen(0, -5); a = [Graphics.width, Graphics.height]; Graphics.resize_screen(544, 416); b = [Graphics.width, Graphics.height]; Graphics.resize_screen(640, 480); a == [1, 1] && b == [544, 416] && Graphics.width == 640 && Graphics.height == 480 ? 1 : 0", 1},
        {"old = Graphics.frame_count; Graphics.frame_count = -5; a = Graphics.frame_count; Graphics.frame_count = 123; b = Graphics.frame_count; Graphics.frame_count = old; a == 0 && b == 123 && Graphics.frame_count == old ? 1 : 0", 1},
        {"Audio.bgm_play('synthetic', 100, 100, -99); a = Audio.bgm_pos; Audio.bgs_play('synthetic', 100, 100, -1); b = Audio.bgs_pos; Audio.bgm_play('synthetic', 100, 100, 42); c = Audio.bgm_pos; Audio.bgm_stop; Audio.bgs_stop; a == 0 && b == 0 && c == 42 && Audio.bgm_pos == 0 && Audio.bgs_pos == 0 ? 1 : 0", 1},
        {"old = Font.default_size; Font.default_size = 0; a = Font.default_size; Font.default_size = 99999; b = Font.default_size; Font.default_size = 32; c = Font.new.size; Font.default_size = old; a == 1 && b == 1000 && c == 32 && Font.default_size == old ? 1 : 0", 1},
        {"w = Window.new(0, 0, -10, -20); a = [w.width, w.height]; w.width = 320; w.height = -1; b = [w.width, w.height]; w.move(5, 6, -3, 240); a == [0, 0] && b == [320, 0] && w.x == 5 && w.y == 6 && w.width == 0 && w.height == 240 ? 1 : 0", 1},
        {"v = Viewport.new(1, 2, -10, -20); a = [v.rect.x, v.rect.y, v.rect.width, v.rect.height]; v.rect = Rect.new(3, 4, 320, -1); b = [v.rect.width, v.rect.height]; v2 = Viewport.new(Rect.new(5, 6, -7, 240)); a == [1, 2, 0, 0] && b == [320, 0] && v2.rect.width == 0 && v2.rect.height == 240 ? 1 : 0", 1},
        {"w = Window.new(0, 0, 100, 100); w.cursor_rect = Rect.new(1, 2, -10, 30); a = [w.cursor_rect.x, w.cursor_rect.y, w.cursor_rect.width, w.cursor_rect.height]; w.cursor_rect = Rect.new(3, 4, 50, -1); a == [1, 2, 0, 30] && w.cursor_rect.width == 50 && w.cursor_rect.height == 0 ? 1 : 0", 1},
        {"s = Sprite.new; s.src_rect = Rect.new(1, 2, -10, 30); a = [s.src_rect.x, s.src_rect.y, s.src_rect.width, s.src_rect.height, s.width, s.height]; s.src_rect = Rect.new(3, 4, 50, -1); a == [1, 2, 0, 30, 0, 30] && s.src_rect.width == 50 && s.src_rect.height == 0 ? 1 : 0", 1},
        {"s = Sprite.new; d = s.wave_speed; s.wave_speed = -90; a = s.wave_speed; s.wave_speed = 720; d == 360 && a == 0 && s.wave_speed == 720 ? 1 : 0", 1},
        {"s = Sprite.new; d = s.wave_phase; s.wave_phase = -45; a = s.wave_phase; s.wave_phase = 90; d == 0 && a == 0 && s.wave_phase == 90 ? 1 : 0", 1},
        {"w = Window.new; d = w.viewport; v = Viewport.new(0, 0, 64, 64); w.viewport = v; d.nil? && w.viewport.equal?(v) ? 1 : 0", 1},
        {"Font.default_name = ['QuestTestFont']; ok = Font.exist?('QuestTestFont') && Font.exist?(['Nope', 'QuestTestFont']) && !Font.exist?('Nope') && !Font.exist?(nil); Font.default_name = nil; ok && !Font.exist?('QuestTestFont') ? 1 : 0", 1},
        {"t = Table.new(2, 2); t[0, 0] = 99999; t[1, 0] = -99999; t[0, 1] = 123; t[0, 0] == 32767 && t[1, 0] == -32768 && t[0, 1] == 123 ? 1 : 0", 1},
        {"c = Color.new(0, 0, 0, 0); c.set(Color.new(10, 20, 30, 40)); tn = Tone.new(0, 0, 0, 0); tn.set(Tone.new(-5, 6, 7, 8)); r = Rect.new; r.set(Rect.new(1, 2, 3, 4)); c == Color.new(10, 20, 30, 40) && tn == Tone.new(-5, 6, 7, 8) && r == Rect.new(1, 2, 3, 4) ? 1 : 0", 1},
        {"respond_to?(:rgss_stop) && respond_to?(:rgss_main) ? 1 : 0", 1},
        {"Input::DOWN == 2 && Input::LEFT == 4 && Input::RIGHT == 6 && "
         "Input::UP == 8 && Input.dir4 == 0 && Input.dir8 == 0 && "
         "!Input.press?(Input::C) && !Input.trigger?(Input::C) && "
         "!Input.repeat?(Input::C) ? 1 : 0", 1},
        {"Audio.bgm_play('synthetic', 999, 999); Audio.se_play('s'); "
         "a = Audio.state(:bgm); Audio.bgm_stop; "
         "a == ['synthetic', 100, 150] && Audio.state(:bgm).nil? && "
         "Audio.state(:se) == ['s', 100, 100] && Audio.bgm_pos == 0 ? 1 : 0", 1},
        {"save_data([1, 'x', {:a => true}], 'questruby_synthetic.rxdata'); "
         "d = load_data('questruby_synthetic.rxdata'); File.delete('questruby_synthetic.rxdata'); d == [1, 'x', {:a => true}] && !File.exist?('questruby_synthetic.rxdata') ? 1 : 0", 1},
        {"f = RPG::AudioFile.new; b = RPG::BGM.new('synthetic', 80, 90); "
         "b.play; s = Audio.state(:bgm); RPG::BGM.stop; "
         "f.name == '' && f.volume == 100 && f.pitch == 100 && "
         "b.is_a?(RPG::AudioFile) && b == RPG::BGM.new('synthetic', 80, 90) && "
         "s == ['synthetic', 80, 90] && Audio.state(:bgm).nil? && "
         "RPG::SE.new('x').pitch == 100 ? 1 : 0", 1},
        {"t = Tilemap.new; t.map_data = Table.new(2, 3); t.ox = 16; "
         "t.visible && t.oy == 0 && t.autotiles.size == 7 && "
         "t.map_data.xsize == 2 && t.map_data.ysize == 3 && "
         "t.tileset.nil? && !t.disposed? && (t.dispose; t.disposed?) ? 1 : 0", 1},
        {"r = RPG::MoveRoute.new; c = RPG::MoveCommand.new(14, [1, 2]); r.repeat && !r.skippable && r.list.size == 1 && r.list[0].code == 0 && r.list[0].parameters == [] && c.code == 14 && c.parameters == [1, 2] ? 1 : 0", 1},
        {"e = RPG::EventCommand.new; f = RPG::EventCommand.new(101, 2, ['x']); e.code == 0 && e.indent == 0 && e.parameters == [] && f.code == 101 && f.indent == 2 && f.parameters == ['x'] ? 1 : 0", 1},
        {"c = RPG::CommonEvent.new; c.name = 'synthetic'; c.trigger = 2; c.id == 0 && c.name == 'synthetic' && c.trigger == 2 && c.switch_id == 1 && c.list.size == 1 && c.list[0].is_a?(RPG::EventCommand) && c.list[0].code == 0 ? 1 : 0", 1},
        {"m = RPG::MapInfo.new; m.name = 'synthetic'; m.parent_id = 3; m.name == 'synthetic' && m.parent_id == 3 && m.order == 0 && !m.expanded && m.scroll_x == 0 && m.scroll_y == 0 ? 1 : 0", 1},
        {"c = RPG::Event::Page::Condition.new; c.switch1_valid = true; c.self_switch_ch = 'B'; c.switch1_valid && !c.switch2_valid && !c.variable_valid && !c.self_switch_valid && c.switch1_id == 1 && c.switch2_id == 1 && c.variable_id == 1 && c.variable_value == 0 && c.self_switch_ch == 'B' ? 1 : 0", 1},
        {"p = RPG::Event::Page.new; p.trigger = 1; p.condition.is_a?(RPG::Event::Page::Condition) && p.graphic.is_a?(RPG::Event::Page::Graphic) && p.move_type == 0 && p.move_speed == 3 && p.move_frequency == 3 && p.move_route.is_a?(RPG::MoveRoute) && p.walk_anime && !p.step_anime && !p.direction_fix && !p.through && !p.always_on_top && p.trigger == 1 && p.list.size == 1 && p.list[0].is_a?(RPG::EventCommand) ? 1 : 0", 1},
        {"g = RPG::Event::Page::Graphic.new; g.character_name = 'synthetic'; g.tile_id == 0 && g.character_name == 'synthetic' && g.character_hue == 0 && g.direction == 2 && g.pattern == 0 && g.opacity == 255 && g.blend_type == 0 ? 1 : 0", 1},
        {"e = RPG::Event.new(3, 4); e.name = 'synthetic'; e.id == 0 && e.name == 'synthetic' && e.x == 3 && e.y == 4 && e.pages.size == 1 && e.pages[0].is_a?(RPG::Event::Page) && RPG::Event.new.x == 0 ? 1 : 0", 1},
        {"m = RPG::Map.new(10, 8); m.tileset_id = 2; m.tileset_id == 2 && m.width == 10 && m.height == 8 && !m.autoplay_bgm && m.bgm.is_a?(RPG::AudioFile) && !m.autoplay_bgs && m.bgs.is_a?(RPG::AudioFile) && m.encounter_list == [] && m.encounter_step == 30 && m.data.is_a?(Table) && m.data.xsize == 10 && m.data.ysize == 8 && m.data.zsize == 3 && m.events == {} && RPG::Map.new.width == 20 ? 1 : 0", 1},
        {"t = RPG::Tileset.new; t.name = 'synthetic'; t.id == 0 && t.name == 'synthetic' && t.tileset_name == '' && t.autotile_names == Array.new(7, '') && t.panorama_name == '' && t.panorama_hue == 0 && t.fog_name == '' && t.fog_hue == 0 && t.fog_opacity == 64 && t.fog_blend_type == 0 && t.fog_zoom == 200 && t.fog_sx == 0 && t.fog_sy == 0 && t.battleback_name == '' && t.passages.is_a?(Table) && t.passages.xsize == 384 && t.priorities.xsize == 384 && t.terrain_tags.xsize == 384 ? 1 : 0", 1},
        {"a = RPG::Actor.new; a.name = 'synthetic'; a.id == 0 && a.name == 'synthetic' && a.class_id == 1 && a.initial_level == 1 && a.final_level == 99 && a.exp_basis == 30 && a.exp_inflation == 30 && a.character_name == '' && a.character_hue == 0 && a.battler_name == '' && a.battler_hue == 0 && a.parameters.is_a?(Table) && a.parameters.xsize == 6 && a.parameters.ysize == 100 && a.weapon_id == 0 && a.armor1_id == 0 && a.armor2_id == 0 && a.armor3_id == 0 && a.armor4_id == 0 && !a.weapon_fix && !a.armor1_fix && !a.armor2_fix && !a.armor3_fix && !a.armor4_fix ? 1 : 0", 1},
        {"k = RPG::Class.new; k.name = 'synthetic'; k.learnings << RPG::Class::Learning.new; k.id == 0 && k.name == 'synthetic' && k.position == 0 && k.weapon_set == [] && k.armor_set == [] && k.element_ranks.is_a?(Table) && k.element_ranks.xsize == 1 && k.state_ranks.is_a?(Table) && k.state_ranks.xsize == 1 && k.learnings.size == 1 && k.learnings[0].level == 1 && k.learnings[0].skill_id == 1 ? 1 : 0", 1},
        {"s = RPG::Skill.new; s.name = 'synthetic'; s.id == 0 && s.name == 'synthetic' && s.icon_name == '' && s.description == '' && s.scope == 1 && s.occasion == 1 && s.animation1_id == 0 && s.animation2_id == 0 && s.menu_se.is_a?(RPG::AudioFile) && s.common_event_id == 0 && s.sp_cost == 0 && s.power == 0 && s.atk_f == 0 && s.eva_f == 0 && s.str_f == 0 && s.dex_f == 0 && s.agi_f == 0 && s.int_f == 0 && s.hit == 100 && s.pdef_f == 0 && s.mdef_f == 0 && s.variance == 15 && s.element_set == [] && s.plus_state_set == [] && s.minus_state_set == [] ? 1 : 0", 1},
        {"i = RPG::Item.new; i.name = 'synthetic'; i.id == 0 && i.name == 'synthetic' && i.icon_name == '' && i.description == '' && i.scope == 0 && i.occasion == 0 && i.animation1_id == 0 && i.animation2_id == 0 && i.menu_se.is_a?(RPG::AudioFile) && i.common_event_id == 0 && i.price == 0 && i.consumable && i.parameter_type == 0 && i.parameter_points == 0 && i.recover_hp_rate == 0 && i.recover_hp == 0 && i.recover_sp_rate == 0 && i.recover_sp == 0 && i.hit == 100 && i.pdef_f == 0 && i.mdef_f == 0 && i.variance == 15 && i.element_set == [] && i.plus_state_set == [] && i.minus_state_set == [] ? 1 : 0", 1},
        {"w = RPG::Weapon.new; w.name = 'synthetic'; w.id == 0 && w.name == 'synthetic' && w.icon_name == '' && w.description == '' && w.animation1_id == 0 && w.animation2_id == 0 && w.price == 0 && w.atk == 0 && w.pdef == 0 && w.mdef == 0 && w.str_plus == 0 && w.dex_plus == 0 && w.agi_plus == 0 && w.int_plus == 0 && w.element_set == [] && w.plus_state_set == [] && w.minus_state_set == [] ? 1 : 0", 1},
        {"a = RPG::Armor.new; a.name = 'synthetic'; a.kind = 2; a.id == 0 && a.name == 'synthetic' && a.icon_name == '' && a.description == '' && a.kind == 2 && a.auto_state_id == 0 && a.price == 0 && a.pdef == 0 && a.mdef == 0 && a.eva == 0 && a.str_plus == 0 && a.dex_plus == 0 && a.agi_plus == 0 && a.int_plus == 0 && a.guard_element_set == [] && a.plus_state_set == [] && a.minus_state_set == [] ? 1 : 0", 1},
        {"e = RPG::Enemy.new; e.name = 'synthetic'; e.actions << RPG::Enemy::Action.new; e.id == 0 && e.name == 'synthetic' && e.battler_name == '' && e.battler_hue == 0 && e.maxhp == 0 && e.maxsp == 0 && e.str == 0 && e.dex == 0 && e.agi == 0 && e.int == 0 && e.atk == 0 && e.pdef == 0 && e.mdef == 0 && e.eva == 0 && e.animation1_id == 0 && e.animation2_id == 0 && e.element_ranks.is_a?(Table) && e.element_ranks.xsize == 1 && e.state_ranks.is_a?(Table) && e.state_ranks.xsize == 1 && e.actions.size == 1 && e.actions[0].kind == 0 && e.actions[0].basic == 0 && e.actions[0].skill_id == 1 && e.actions[0].condition_turn_a == 0 && e.actions[0].condition_turn_b == 1 && e.actions[0].condition_hp == 100 && e.actions[0].condition_level == 1 && e.actions[0].condition_switch_id == 0 && e.actions[0].rating == 5 && e.exp == 0 && e.gold == 0 && e.item_id == 0 && e.weapon_id == 0 && e.armor_id == 0 && e.treasure_prob == 0 ? 1 : 0", 1},
        {"st = RPG::State.new; st.name = 'synthetic'; st.id == 0 && st.name == 'synthetic' && st.animation_id == 0 && st.restriction == 0 && !st.nonresistance && !st.zero_hp && !st.cant_get_exp && !st.cant_evade && !st.slip_damage && st.rating == 5 && st.hit_rate == 100 && st.maxhp_rate == 100 && st.maxsp_rate == 100 && st.str_rate == 100 && st.dex_rate == 100 && st.agi_rate == 100 && st.int_rate == 100 && st.atk_rate == 100 && st.pdef_rate == 100 && st.mdef_rate == 100 && st.eva == 0 && st.battle_only && st.hold_turn == 0 && st.auto_release_prob == 0 && st.shock_release_prob == 0 && st.guard_element_set == [] && st.plus_state_set == [] && st.minus_state_set == [] ? 1 : 0", 1},
        {"tr = RPG::Troop.new; tr.name = 'synthetic'; tr.members << RPG::Troop::Member.new; tr.id == 0 && tr.name == 'synthetic' && tr.members.size == 1 && tr.members[0].enemy_id == 1 && tr.members[0].x == 0 && tr.members[0].y == 0 && !tr.members[0].hidden && !tr.members[0].immortal && tr.pages.size == 1 && tr.pages[0].span == 0 && tr.pages[0].list.size == 1 && tr.pages[0].list[0].is_a?(RPG::EventCommand) && !tr.pages[0].condition.turn_valid && !tr.pages[0].condition.enemy_valid && !tr.pages[0].condition.actor_valid && !tr.pages[0].condition.switch_valid && tr.pages[0].condition.turn_a == 0 && tr.pages[0].condition.turn_b == 1 && tr.pages[0].condition.enemy_index == 0 && tr.pages[0].condition.enemy_hp == 50 && tr.pages[0].condition.actor_id == 1 && tr.pages[0].condition.actor_hp == 50 && tr.pages[0].condition.switch_id == 1 ? 1 : 0", 1},
        {"an = RPG::Animation.new; an.name = 'synthetic'; an.timings << RPG::Animation::Timing.new; an.id == 0 && an.name == 'synthetic' && an.animation_name == '' && an.animation_hue == 0 && an.position == 1 && an.frame_max == 1 && an.frames.size == 1 && an.frames[0].cell_max == 0 && an.frames[0].cell_data.is_a?(Table) && an.frames[0].cell_data.xsize == 0 && an.frames[0].cell_data.ysize == 0 && an.timings.size == 1 && an.timings[0].frame == 0 && an.timings[0].se.name == '' && an.timings[0].se.volume == 80 && an.timings[0].flash_scope == 0 && an.timings[0].flash_color == Color.new(255, 255, 255, 255) && an.timings[0].flash_duration == 5 && an.timings[0].condition == 0 ? 1 : 0", 1},
        {"sy = RPG::System.new; sy.words.gold = 'G'; sy.test_battlers << RPG::System::TestBattler.new; sy.magic_number == 0 && sy.party_members == [1] && sy.elements == [nil, ''] && sy.switches == [nil, ''] && sy.variables == [nil, ''] && sy.windowskin_name == '' && sy.title_name == '' && sy.gameover_name == '' && sy.battle_transition == '' && sy.title_bgm.volume == 100 && sy.battle_bgm.volume == 100 && sy.battle_end_me.volume == 100 && sy.gameover_me.volume == 100 && sy.cursor_se.volume == 80 && sy.decision_se.volume == 80 && sy.enemy_collapse_se.volume == 80 && sy.words.gold == 'G' && sy.words.hp == '' && sy.words.equip == '' && sy.test_battlers.size == 1 && sy.test_battlers[0].actor_id == 1 && sy.test_battlers[0].level == 1 && sy.test_battlers[0].weapon_id == 0 && sy.test_battlers[0].armor4_id == 0 && sy.test_troop_id == 1 && sy.start_map_id == 1 && sy.start_x == 0 && sy.start_y == 0 && sy.battleback_name == '' && sy.battler_name == '' && sy.battler_hue == 0 && sy.edit_map_id == 1 ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.character(''); b = RPG::Cache.character(''); c = RPG::Cache.icon('synthetic', 0); d = RPG::Cache.icon('synthetic', 0); e = RPG::Cache.icon('synthetic', 10); RPG::Cache.clear; f = RPG::Cache.icon('synthetic', 0); t = RPG::Cache.tile('', 0); a.width == 32 && a.height == 32 && a.equal?(b) && c.equal?(d) && !c.equal?(e) && !c.equal?(f) && t.width == 32 && t.height == 32 && RPG::Cache.respond_to?(:animation) && RPG::Cache.respond_to?(:windowskin) && RPG::Cache.respond_to?(:clear) ? 1 : 0", 1},
        {"sp = RPG::Sprite.new; ok0 = sp.is_a?(::Sprite) && !sp.effect? && !sp.blink?; sp.whiten; ok1 = sp.effect?; 16.times { sp.update }; ok2 = !sp.effect?; sp.damage(10, false); ok3 = sp.effect?; sp2 = RPG::Sprite.new; sp2.loop_animation(RPG::Animation.new); sp2.blink_on; ok4 = sp2.blink? && !sp2.effect?; sp2.animation(RPG::Animation.new, true); ok5 = sp2.effect?; sp2.animation(nil, false); ok6 = !sp2.effect?; sp.dispose; sp2.dispose; ok0 && ok1 && ok2 && ok3 && ok4 && ok5 && ok6 && sp.disposed? && sp2.disposed? ? 1 : 0", 1},
        {"w = RPG::Weather.new; ok0 = w.type == 0 && w.max == 0 && w.ox == 0 && w.oy == 0 && w.viewport.nil?; w.type = 99; w.max = 99; ok1 = w.type == 3 && w.max == 40; w.type = -1; w.max = -1; ok2 = w.type == 0 && w.max == 0; vp = Viewport.new(0, 0, 10, 10); w2 = RPG::Weather.new(vp); w2.type = 1; w2.max = 20; w2.ox = 5; w2.oy = -3; w2.update; ok3 = w2.viewport.equal?(vp) && w2.type == 1 && w2.max == 20 && w2.ox == 5 && w2.oy == -3; w.dispose; w2.dispose; ok0 && ok1 && ok2 && ok3 && w.disposed? && w2.disposed? ? 1 : 0", 1},
        {"n = 0; r = rgss_main { n += 1; raise RGSSReset if n == 1; 7 }; ok0 = n == 2 && r == 7; ok1 = msgbox('hi').nil? && msgbox_p('hi').nil?; ok0 && ok1 ? 1 : 0", 1},
        {"old = Graphics.frame_count; Graphics.wait(3); a = Graphics.frame_count; Graphics.wait(-2); b = Graphics.frame_count; Graphics.frame_reset; c = Graphics.frame_count; Graphics.frame_count = old; a == old + 3 && b == a && c == 0 && Graphics.frame_count == old ? 1 : 0", 1},
        {"old = Graphics.frame_count; seen = []; QuestRuby.frame_pump = ->(n) { seen << n }; Graphics.update; Graphics.wait(3); QuestRuby.frame_pump = nil; Graphics.update; ok = seen.size == 4 && seen.last == old + 4 && Graphics.frame_count == old + 5; Graphics.frame_count = old; ok ? 1 : 0", 1},
        {"c = 1 << Input::C; seq = [0, c] + [c] * 29 + [(1 << Input::LEFT) | (1 << Input::DOWN), 0]; QuestRuby.input_source = -> { seq.shift || 0 }; Input.update; ok0 = !Input.press?(Input::C) && Input.dir4 == 0; Input.update; ok1 = Input.press?(Input::C) && Input.trigger?(Input::C) && Input.repeat?(Input::C); Input.update; ok2 = Input.press?(Input::C) && !Input.trigger?(Input::C) && !Input.repeat?(Input::C); 28.times { Input.update }; ok3 = Input.repeat?(Input::C); Input.update; ok4 = Input.dir8 == 1 && Input.dir4 == 2 && !Input.press?(Input::C); Input.update; ok5 = Input.dir4 == 0 && Input.dir8 == 0; QuestRuby.input_source = nil; Input.update; ok0 && ok1 && ok2 && ok3 && ok4 && ok5 && !Input.press?(Input::C) ? 1 : 0", 1},
        {"QuestRuby.input_source = nil; Input.update; !QuestRuby.respond_to?(:host_input_mask) && !QuestRuby.respond_to?(:host_await_frame) && !Input.press?(Input::C) ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; b = Bitmap.new(2, 1); b.set_pixel(0, 0, Color.new(255, 0, 0, 255)); v0 = b.version; s1 = Sprite.new; s1.bitmap = b; s1.x = 10; s1.y = 20; s1.z = 5; s1.ox = 1; s2 = Sprite.new; s2.bitmap = b; s2.visible = false; s3 = Sprite.new; s3.bitmap = b; s3.dispose; rows = QuestRuby.scene_snapshot; r = rows[0]; ok0 = rows.size == 1 && r[0] == 5 && r[2] == 9 && r[3] == 20 && r[6] == 2 && r[7] == 1 && r[8] == 255 && r[13] == b.object_id && r[14] == v0 && r[15] == 2; b.set_pixel(1, 0, Color.new(0, 255, 0, 255)); ok1 = QuestRuby.scene_snapshot[0][14] == v0 + 1; fetched = QuestRuby.bitmap_rows(b.object_id); ok2 = fetched[0] == 2 && fetched[1] == 1 && fetched[2] == [255, 0, 0, 255, 0, 255, 0, 255] && QuestRuby.bitmap_rows(-1).nil?; s1.zoom_x = 2.0; s1.zoom_y = 3.0; s1.mirror = true; zr = QuestRuby.scene_snapshot[0]; okz = zr[2] == 8 && zr[3] == 20 && zr[16] == 4 && zr[17] == 3 && zr[18] == 1; s1.zoom_x = 0; okz = okz && QuestRuby.scene_snapshot.empty?; s1.dispose; s2.dispose; Sprite.clear_registry; ok0 && ok1 && ok2 && okz && QuestRuby.scene_snapshot.empty? ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; b = Bitmap.new(2, 1); b.set_pixel(0, 0, Color.new(255, 0, 0, 255)); s1 = Sprite.new; s1.bitmap = b; s1.x = 3; s1.y = 4; $need_id = b.object_id; $scene_csv = nil; $bitmap_args = nil; def QuestRuby.host_publish_scene(csv); $scene_csv = csv; $need_id.to_s; end; def QuestRuby.host_publish_bitmap(id, version, w, h, rgba); $bitmap_args = [id, version, w, h, rgba]; 1; end; Graphics.update; fields = $scene_csv.split(',').map(&:to_i); ok0 = fields.size == 31 && fields[2] == 3 && fields[3] == 4 && fields[13] == b.object_id; ok1 = $bitmap_args == [b.object_id, b.version, 2, 1, '255,0,0,255,0,0,0,0']; class << QuestRuby; remove_method :host_publish_scene; remove_method :host_publish_bitmap; end; ok2 = QuestRuby.publish_scene.nil?; s1.dispose; Sprite.clear_registry; ok0 && ok1 && ok2 ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; s = Sprite.new; s.bitmap = Bitmap.new(1, 1); s.z = 10; w = Window.new(10, 20, 100, 80); w.z = 5; c = Bitmap.new(2, 1); c.set_pixel(0, 0, Color.new(255, 0, 0, 255)); w.contents = c; w.ox = 2; w.oy = 3; rows = QuestRuby.scene_snapshot; r = rows[0]; ok0 = rows.size == 2 && r[0] == 5 && r[2] == 20 && r[3] == 29 && r[6] == 2 && r[8] == 255 && r[9] == 22 && r[10] == 32 && r[11] == 76 && r[12] == 56 && r[13] == c.object_id && rows[1][0] == 10; w.contents_opacity = 128; w.openness = 128; ok1 = QuestRuby.scene_snapshot[0][8] == 64; w.visible = false; ok2 = QuestRuby.scene_snapshot.size == 1; w.visible = true; fetched = QuestRuby.bitmap_rows(c.object_id); ok3 = fetched[0] == 2 && fetched[2][0] == 255; w.dispose; ok4 = QuestRuby.scene_snapshot.size == 1 && QuestRuby.bitmap_rows(c.object_id).nil?; s.dispose; Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; ok0 && ok1 && ok2 && ok3 && ok4 && QuestRuby.scene_snapshot.empty? ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; skin = Bitmap.new(128, 128); skin.fill_rect(0, 0, 64, 64, Color.new(255, 0, 0, 255)); skin.set_pixel(20, 84, Color.new(0, 0, 255, 255)); skin.fill_rect(64, 0, 64, 64, Color.new(255, 255, 0, 255)); skin.fill_rect(64, 0, 16, 16, Color.new(255, 0, 255, 255)); skin.fill_rect(64, 64, 32, 32, Color.new(0, 255, 255, 255)); skin.fill_rect(72, 96, 8, 8, Color.new(255, 255, 255, 255)); w = Window.new(10, 20, 100, 80); w.windowskin = skin; c = Bitmap.new(2, 1); w.contents = c; w.cursor_rect = Rect.new(0, 0, 20, 10); rows = QuestRuby.scene_snapshot; frame = w.frame_bitmap; ok0 = rows.size == 2 && rows[0][2] == 10 && rows[0][3] == 20 && rows[0][6] == 100 && rows[0][7] == 80 && rows[0][13] == frame.object_id && rows[1][2] == 22 && rows[1][13] == c.object_id; px = ->(x, y) { p = frame.get_pixel(x, y); [p.red, p.green, p.blue, p.alpha] }; ok1 = px.(0, 0) == [255, 0, 255, 255] && px.(50, 8) == [255, 255, 0, 255] && px.(50, 40) == [255, 0, 0, 255] && px.(2, 2) == [255, 0, 255, 255] && px.(22, 22) == [0, 0, 255, 255] && px.(15, 15) == [0, 255, 255, 255] && px.(99, 79) == [255, 255, 0, 255]; ok2 = w.frame_bitmap.equal?(frame) && w.text_color(1) == Color.new(255, 255, 255, 255); w.width = 120; ok3 = w.frame_bitmap.width == 120 && !w.frame_bitmap.equal?(frame); fetched = QuestRuby.bitmap_rows(w.frame_bitmap.object_id); ok4 = fetched[0] == 120 && fetched[1] == 80; w.dispose; ok5 = QuestRuby.scene_snapshot.empty? && QuestRuby.bitmap_rows(w.cached_frame_bitmap.object_id).nil?; Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; ok0 && ok1 && ok2 && ok3 && ok4 && ok5 ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; skin = Bitmap.new(128, 128); skin.fill_rect(0, 0, 64, 64, Color.new(255, 0, 0, 255)); skin.fill_rect(64, 0, 64, 64, Color.new(255, 255, 0, 255)); skin.fill_rect(88, 16, 16, 8, Color.new(0, 255, 0, 255)); skin.fill_rect(88, 40, 16, 8, Color.new(0, 0, 255, 255)); skin.fill_rect(96, 64, 16, 16, Color.new(255, 255, 255, 255)); skin.fill_rect(112, 64, 16, 16, Color.new(0, 0, 0, 255)); skin.fill_rect(96, 80, 16, 16, Color.new(128, 128, 128, 255)); skin.fill_rect(112, 80, 16, 16, Color.new(255, 128, 0, 255)); w = Window.new(0, 0, 100, 80); w.windowskin = skin; w.contents = Bitmap.new(10, 200); px = ->(f, x, y) { p = f.get_pixel(x, y); [p.red.to_i, p.green.to_i, p.blue.to_i, p.alpha.to_i] }; f = w.frame_bitmap; ok0 = px.(f, 50, 7) == [255, 255, 0, 255] && px.(f, 50, 71) == [0, 0, 255, 255]; w.oy = 10; f = w.frame_bitmap; ok1 = px.(f, 50, 7) == [0, 255, 0, 255] && px.(f, 50, 71) == [0, 0, 255, 255]; w.oy = 200; f = w.frame_bitmap; ok2 = px.(f, 50, 7) == [0, 255, 0, 255] && px.(f, 50, 71) == [255, 255, 0, 255]; w.arrows_visible = false; f = w.frame_bitmap; ok3 = px.(f, 50, 7) == [255, 255, 0, 255]; Graphics.frame_count = 0; w.pause = true; f = w.frame_bitmap; ok4 = px.(f, 50, 72) == [255, 255, 255, 255] && w.frame_bitmap.equal?(f); Graphics.frame_count = 16; ok5 = px.(w.frame_bitmap, 50, 72) == [0, 0, 0, 255]; Graphics.frame_count = 32; ok6 = px.(w.frame_bitmap, 50, 72) == [128, 128, 128, 255]; Graphics.frame_count = 48; ok7 = px.(w.frame_bitmap, 50, 72) == [255, 128, 0, 255]; Graphics.frame_count = 64; ok8 = px.(w.frame_bitmap, 50, 72) == [255, 255, 255, 255]; w.pause = false; Graphics.frame_count = 0; w.dispose; Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; ok0 && ok1 && ok2 && ok3 && ok4 && ok5 && ok6 && ok7 && ok8 ? 1 : 0", 1},
        {"Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; vp = Viewport.new(0, 0, 5, 2); plane = Plane.new(vp); b = Bitmap.new(2, 1); b.set_pixel(0, 0, Color.new(255, 0, 0, 255)); plane.bitmap = b; plane.z = 3; plane.ox = 1; rows = QuestRuby.scene_snapshot; ok0 = rows.size == 6 && rows[0][0] == 3 && rows[0][2] == -1 && rows[0][3] == 0 && rows[1][2] == 1 && rows[3][3] == 1 && rows[0][9] == 0 && rows[0][11] == 5 && rows[0][12] == 2 && rows[0][13] == b.object_id; fetched = QuestRuby.bitmap_rows(b.object_id); ok1 = fetched[0] == 2 && fetched[2][0] == 255; plane.visible = false; ok2 = QuestRuby.scene_snapshot.empty?; plane.visible = true; plane.dispose; ok3 = QuestRuby.scene_snapshot.empty? && QuestRuby.bitmap_rows(b.object_id).nil?; vp.dispose; Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; ok0 && ok1 && ok2 && ok3 ? 1 : 0", 1},
        {"w = Win32API.new('synthetic', 'Func', 'i', 'i'); w.dll_name == 'synthetic' && w.function_name == 'Func' && w.import_types == 'i' && w.export_type == 'i' && w.call(1) == 0 && w.call == 0 ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.system('synthetic'); b = RPG::Cache.system('synthetic'); c = RPG::Cache.face('synthetic'); ok = a.equal?(b) && !a.equal?(c) && a.width == 32 && [:title1, :title2, :battleback1, :battleback2, :parallax].all? { |m| RPG::Cache.respond_to?(m) && RPG::Cache.send(m, 'synthetic').width == 32 }; RPG::Cache.clear; ok ? 1 : 0", 1},
        {"b = RPG::BGM.new('synthetic', 80, 110); b.play; l = RPG::BGM.last; g = RPG::BGS.new('synthetic2', 70, 90); g.play; gl = RPG::BGS.last; ok = l.is_a?(RPG::BGM) && l.name == 'synthetic' && l.volume == 80 && l.pitch == 110 && !l.equal?(b) && gl.is_a?(RPG::BGS) && gl.name == 'synthetic2' && gl.volume == 70 && gl.pitch == 90; RPG::BGM.stop; RPG::BGS.stop; ok ? 1 : 0", 1},
        {"w = Window.new(0, 0, 100, 50); w.openness = 0; ok0 = w.close? && !w.open?; w.open; w.update; ok1 = w.openness > 0 && w.openness < 255; 10.times { w.update }; ok2 = w.open? && w.openness == 255; w.close; w.update; ok3 = w.openness < 255 && w.openness > 0; 10.times { w.update }; ok4 = w.close? && w.openness == 0; w.dispose; ok0 && ok1 && ok2 && ok3 && ok4 && w.disposed? ? 1 : 0", 1},
        {"w = Window.new(0, 0, 100, 50); w.openness = 0; ok0 = !w.opening? && !w.closing?; w.open; ok1 = w.opening? && !w.closing?; 10.times { w.update }; ok2 = w.open? && !w.opening? && !w.closing?; w.close; ok3 = w.closing? && !w.opening?; 10.times { w.update }; ok4 = w.close? && !w.closing? && !w.opening?; w.dispose; ok0 && ok1 && ok2 && ok3 && ok4 && w.disposed? ? 1 : 0", 1},
        {"w = Window.new(0, 0, 100, 50); ok0 = w.contents_width == 76 && w.contents_height == 26; w.padding = 10; w.padding_bottom = 5; ok1 = w.contents_width == 80 && w.contents_height == 35; w.move(0, 0, 10, 10); ok2 = w.contents_width == 0 && w.contents_height == 0; w.dispose; ok0 && ok1 && ok2 && w.disposed? ? 1 : 0", 1},
        {"m = RPG::ME.new('synthetic', 80, 110); m.play; l = RPG::ME.last; e = RPG::SE.new('synthetic2', 70, 90); e.play; el = RPG::SE.last; ok = l.is_a?(RPG::ME) && l.name == 'synthetic' && l.volume == 80 && l.pitch == 110 && !l.equal?(m) && el.is_a?(RPG::SE) && el.name == 'synthetic2' && el.volume == 70 && el.pitch == 90 && !el.equal?(e); RPG::ME.stop; RPG::SE.stop; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.empty_bitmap; b = RPG::Cache.empty_bitmap; ok0 = a.is_a?(Bitmap) && a.width == 32 && a.height == 32 && a.equal?(b); RPG::Cache.clear; c = RPG::Cache.empty_bitmap; ok1 = !c.equal?(a) && c.width == 32; RPG::Cache.clear; ok0 && ok1 ? 1 : 0", 1},
        {"t = Table.new(2, 2); t[0, 0] = 7; u = t.dup; u[0, 0] = 9; ok0 = t[0, 0] == 7 && u[0, 0] == 9 && u.xsize == 2 && u.ysize == 2; v = t.clone; v[1, 1] = 5; ok1 = t[1, 1] == 0 && v[1, 1] == 5; ok0 && ok1 ? 1 : 0", 1},
        {"b = Bitmap.new(2, 2); b.set_pixel(0, 0, Color.new(10, 20, 30, 255)); u = b.dup; u.set_pixel(0, 0, Color.new(99, 0, 0, 255)); ok0 = b.get_pixel(0, 0).red == 10 && u.get_pixel(0, 0).red == 99 && u.width == 2; v = b.clone; v.dispose; ok1 = v.disposed? && !b.disposed? && b.get_pixel(0, 0).green == 20; ok0 && ok1 ? 1 : 0", 1},
        {"f = Font.new('Synthetic', 20); f.color = Color.new(10, 20, 30, 255); f.out_color = Color.new(1, 2, 3, 4); u = f.dup; u.color.red = 99; u.out_color.alpha = 200; u.name << 'X'; ok0 = f.color.red == 10 && f.out_color.alpha == 4 && f.name == 'Synthetic' && u.color.red == 99 && u.size == 20; v = f.clone; v.color.green = 77; ok1 = f.color.green == 20 && v.color.green == 77; ok0 && ok1 ? 1 : 0", 1},
        {"vp = Viewport.new(1, 2, 100, 50); vp.color = Color.new(10, 20, 30, 40); vp.tone = Tone.new(1, 2, 3, 4); u = vp.dup; u.rect.x = 99; u.color.red = 88; u.tone.gray = 77; ok0 = vp.rect.x == 1 && vp.color.red == 10 && vp.tone.gray == 4 && u.rect.width == 100; v = vp.clone; v.dispose; ok1 = v.disposed? && !vp.disposed? && vp.rect.y == 2; vp.dispose; ok0 && ok1 && vp.disposed? ? 1 : 0", 1},
        {"s = Sprite.new; s.bitmap = Bitmap.new(40, 30); s.color = Color.new(10, 20, 30, 40); s.tone = Tone.new(1, 2, 3, 4); u = s.dup; u.src_rect.x = 99; u.color.red = 88; u.tone.gray = 77; ok0 = s.src_rect.x == 0 && s.color.red == 10 && s.tone.gray == 4 && u.src_rect.width == 40 && u.bitmap.equal?(s.bitmap); v = s.clone; v.dispose; ok1 = v.disposed? && !s.disposed? && s.src_rect.y == 0; s.dispose; ok0 && ok1 && s.disposed? ? 1 : 0", 1},
        {"p = Plane.new; p.bitmap = Bitmap.new(40, 30); p.color = Color.new(10, 20, 30, 40); p.tone = Tone.new(1, 2, 3, 4); p.ox = 5; q = p.dup; q.color.red = 88; q.tone.gray = 77; q.ox = 99; ok0 = p.color.red == 10 && p.tone.gray == 4 && p.ox == 5 && q.bitmap.equal?(p.bitmap); r = p.clone; r.dispose; ok1 = r.disposed? && !p.disposed?; p.dispose; ok0 && ok1 && p.disposed? ? 1 : 0", 1},
        {"w = Window.new(1, 2, 100, 80); w.contents = Bitmap.new(10, 10); w.cursor_rect = Rect.new(3, 4, 5, 6); w.tone = Tone.new(1, 2, 3, 4); w.x = 7; q = w.dup; q.cursor_rect.x = 88; q.tone.gray = 77; q.x = 99; ok0 = w.cursor_rect.x == 3 && w.tone.gray == 4 && w.x == 7 && q.contents.equal?(w.contents); r = w.clone; r.dispose; ok1 = r.disposed? && !w.disposed?; w.dispose; ok0 && ok1 && w.disposed? ? 1 : 0", 1},
        {"t = Tilemap.new; t.bitmaps[0] = Bitmap.new(32, 32); t.autotiles[0] = Bitmap.new(16, 16); t.ox = 5; q = t.dup; q.bitmaps[0] = nil; q.autotiles[0] = nil; q.ox = 99; ok0 = !t.bitmaps[0].nil? && !t.autotiles[0].nil? && t.ox == 5 && q.bitmaps.size == 9 && q.autotiles.size == 7; r = t.clone; r.dispose; ok1 = r.disposed? && !t.disposed? && r.bitmaps[0].equal?(t.bitmaps[0]); t.dispose; ok0 && ok1 && t.disposed? ? 1 : 0", 1},
        {"c = Color.new(10, 20, 30, 40); q = c.dup; q.red = 99; ok0 = c.red == 10 && q.green == 20 && q == Color.new(99, 20, 30, 40); t = Tone.new(1, 2, 3, 4); r = t.clone; r.gray = 77; ok1 = t.gray == 4 && r.red == 1; x = Rect.new(1, 2, 100, 50); y = x.dup; y.x = 99; ok2 = x.x == 1 && y.width == 100 && !y.empty?; ok0 && ok1 && ok2 ? 1 : 0", 1},
        {"a = RPG::BGM.new('Synthetic', 80, 90); q = a.dup; q.name << 'X'; q.volume = 10; ok0 = a.name == 'Synthetic' && a.volume == 80 && q.name == 'SyntheticX' && q.pitch == 90 && q.is_a?(RPG::BGM); r = a.clone; r.name.replace('Other'); ok1 = a.name == 'Synthetic' && r.name == 'Other' && r.volume == 80; ok0 && ok1 ? 1 : 0", 1},
        {"m = RPG::MoveCommand.new(5, [1, 'a']); q = m.dup; q.parameters << 9; q.code = 7; ok0 = m.parameters == [1, 'a'] && m.code == 5 && q.parameters == [1, 'a', 9]; e = RPG::EventCommand.new(101, 2, ['x']); r = e.clone; r.parameters[0] = 'y'; r.indent = 3; ok1 = e.parameters == ['x'] && e.indent == 2 && r.parameters == ['y'] && r.code == 101; ok0 && ok1 ? 1 : 0", 1},
        {"r = RPG::MoveRoute.new; r.list = [RPG::MoveCommand.new(5, [1])]; q = r.dup; q.list << RPG::MoveCommand.new; q.list[0].parameters << 9; q.repeat = false; ok0 = r.list.size == 1 && r.list[0].parameters == [1] && r.repeat && q.list.size == 2 && q.list[0].code == 5; e = RPG::CommonEvent.new; e.name = 'Synthetic'; e.list = [RPG::EventCommand.new(101, 0, ['x'])]; f = e.clone; f.name << 'X'; f.list[0].parameters[0] = 'y'; f.list.clear; ok1 = e.name == 'Synthetic' && e.list.size == 1 && e.list[0].parameters == ['x'] && f.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0", 1},
        {"e = RPG::Event.new(3, 4); e.name = 'Synthetic'; e.pages[0].graphic.character_name = 'hero'; e.pages[0].list = [RPG::EventCommand.new(101, 0, ['x'])]; q = e.dup; q.name << 'X'; q.pages[0].graphic.character_name << 'X'; q.pages[0].condition.self_switch_ch.replace('B'); q.pages[0].move_route.list.clear; q.pages[0].list[0].parameters[0] = 'y'; q.pages << RPG::Event::Page.new; ok0 = e.name == 'Synthetic' && e.pages.size == 1 && e.pages[0].graphic.character_name == 'hero' && e.pages[0].condition.self_switch_ch == 'A' && e.pages[0].move_route.list.size == 1 && e.pages[0].list[0].parameters == ['x'] && q.x == 3 && q.y == 4; r = e.clone; r.pages.clear; ok1 = e.pages.size == 1 && r.pages.empty?; ok0 && ok1 ? 1 : 0", 1},
        {"i = RPG::MapInfo.new; i.name = 'Synthetic'; q = i.dup; q.name << 'X'; q.parent_id = 9; ok0 = i.name == 'Synthetic' && i.parent_id == 0 && q.name == 'SyntheticX'; m = RPG::Map.new(4, 3); m.bgm.name = 'bgm'; m.encounter_list = [1]; m.data[0, 0, 0] = 7; m.events = {1 => RPG::Event.new(1, 2)}; r = m.clone; r.bgm.name << 'X'; r.encounter_list << 2; r.data[0, 0, 0] = 9; r.events[1].name = 'changed'; r.events[2] = RPG::Event.new; ok1 = m.bgm.name == 'bgm' && m.encounter_list == [1] && m.data[0, 0, 0] == 7 && m.events.size == 1 && m.events[1].name == '' && r.width == 4 && r.events.size == 2; ok0 && ok1 ? 1 : 0", 1},
        {"t = RPG::Tileset.new; t.name = 'Synthetic'; t.autotile_names[0] = 'auto'; t.passages[0] = 5; q = t.clone; q.name << 'X'; q.autotile_names[0] << 'X'; q.autotile_names[1] = 'new'; q.passages[0] = 9; t.name == 'Synthetic' && t.autotile_names[0] == 'auto' && t.autotile_names[1] == '' && t.passages[0] == 5 && q.name == 'SyntheticX' && q.autotile_names.size == 7 ? 1 : 0", 1},
        {"a = RPG::Actor.new; a.name = 'Synthetic'; a.character_name = 'hero'; a.parameters[0, 0] = 5; q = a.dup; q.name << 'X'; q.character_name << 'X'; q.parameters[0, 0] = 9; ok0 = a.name == 'Synthetic' && a.character_name == 'hero' && a.parameters[0, 0] == 5 && q.name == 'SyntheticX'; c = RPG::Class.new; c.name = 'Synthetic'; c.weapon_set = [1]; c.element_ranks[0] = 3; c.learnings = [RPG::Class::Learning.new]; r = c.clone; r.name << 'X'; r.weapon_set << 2; r.element_ranks[0] = 9; r.learnings[0].level = 9; r.learnings.clear; ok1 = c.name == 'Synthetic' && c.weapon_set == [1] && c.element_ranks[0] == 3 && c.learnings.size == 1 && c.learnings[0].level == 1 && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0", 1},
        {"s = RPG::Skill.new; s.name = 'Synthetic'; s.description = 'desc'; s.menu_se.name = 'se'; s.element_set = [1]; q = s.dup; q.name << 'X'; q.description << 'X'; q.menu_se.name << 'X'; q.element_set << 2; q.plus_state_set << 3; ok0 = s.name == 'Synthetic' && s.description == 'desc' && s.menu_se.name == 'se' && s.element_set == [1] && s.plus_state_set == [] && q.name == 'SyntheticX'; i = RPG::Item.new; i.name = 'Synthetic'; i.icon_name = 'icon'; i.menu_se.name = 'se'; i.minus_state_set = [4]; r = i.clone; r.name << 'X'; r.icon_name << 'X'; r.menu_se.name << 'X'; r.minus_state_set.clear; r.element_set << 1; ok1 = i.name == 'Synthetic' && i.icon_name == 'icon' && i.menu_se.name == 'se' && i.minus_state_set == [4] && i.element_set == [] && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0", 1},
        {"w = RPG::Weapon.new; w.name = 'Synthetic'; w.icon_name = 'icon'; w.description = 'desc'; w.element_set = [1]; q = w.dup; q.name << 'X'; q.icon_name << 'X'; q.description << 'X'; q.element_set << 2; q.plus_state_set << 3; ok0 = w.name == 'Synthetic' && w.icon_name == 'icon' && w.description == 'desc' && w.element_set == [1] && w.plus_state_set == [] && q.name == 'SyntheticX'; a = RPG::Armor.new; a.name = 'Synthetic'; a.icon_name = 'icon'; a.guard_element_set = [4]; r = a.clone; r.name << 'X'; r.icon_name << 'X'; r.guard_element_set.clear; r.minus_state_set << 1; ok1 = a.name == 'Synthetic' && a.icon_name == 'icon' && a.guard_element_set == [4] && a.minus_state_set == [] && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0", 1},
        {"e = RPG::Enemy.new; e.name = 'Synthetic'; e.battler_name = 'bat'; e.element_ranks[0] = 3; e.actions = [RPG::Enemy::Action.new]; q = e.dup; q.name << 'X'; q.battler_name << 'X'; q.element_ranks[0] = 9; q.state_ranks[0] = 9; q.actions[0].rating = 9; q.actions.clear; ok0 = e.name == 'Synthetic' && e.battler_name == 'bat' && e.element_ranks[0] == 3 && e.state_ranks[0] == 0 && e.actions.size == 1 && e.actions[0].rating == 5 && q.name == 'SyntheticX'; s = RPG::State.new; s.name = 'Synthetic'; s.guard_element_set = [4]; r = s.clone; r.name << 'X'; r.guard_element_set.clear; r.plus_state_set << 1; r.minus_state_set << 2; ok1 = s.name == 'Synthetic' && s.guard_element_set == [4] && s.plus_state_set == [] && s.minus_state_set == [] && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0", 1},
        {"t = RPG::Troop.new; t.name = 'Synthetic'; t.members = [RPG::Troop::Member.new]; t.pages[0].condition.turn_a = 3; q = t.dup; q.name << 'X'; q.members[0].x = 9; q.members.clear; q.pages[0].condition.turn_a = 9; q.pages[0].list[0].code = 9; q.pages.clear; ok0 = t.name == 'Synthetic' && t.members.size == 1 && t.members[0].x == 0 && t.pages.size == 1 && t.pages[0].condition.turn_a == 3 && t.pages[0].list[0].code == 0 && q.name == 'SyntheticX'; a = RPG::Animation.new; a.name = 'Synthetic'; a.animation_name = 'anim'; a.frames[0].cell_data = Table.new(2, 1); a.frames[0].cell_data[0] = 5; a.timings = [RPG::Animation::Timing.new]; a.timings[0].se.name = 'se'; r = a.clone; r.name << 'X'; r.animation_name << 'X'; r.frames[0].cell_data[0] = 9; r.frames.clear; r.timings[0].se.name << 'X'; r.timings[0].flash_color.set(1, 2, 3, 4); r.timings.clear; ok1 = a.name == 'Synthetic' && a.animation_name == 'anim' && a.frames.size == 1 && a.frames[0].cell_data[0] == 5 && a.timings.size == 1 && a.timings[0].se.name == 'se' && a.timings[0].flash_color.red == 255 && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0", 1},
        {"y = RPG::System.new; y.party_members = [1, 2]; y.elements = [nil, 'fire']; y.switches = [nil, 'sw']; y.variables = [nil, 'var']; y.title_name = 'Title'; y.title_bgm.name = 'bgm'; y.cursor_se.name = 'cur'; y.words.gold = 'G'; y.test_battlers = [RPG::System::TestBattler.new]; q = y.dup; q.party_members << 3; q.elements[1] << 'X'; q.elements << 'ice'; q.switches[1] << 'X'; q.variables[1] << 'X'; q.title_name << 'X'; q.title_bgm.name << 'X'; q.cursor_se.name << 'X'; q.words.gold << 'X'; q.test_battlers[0].level = 9; q.test_battlers.clear; y.party_members == [1, 2] && y.elements == [nil, 'fire'] && y.switches == [nil, 'sw'] && y.variables == [nil, 'var'] && y.title_name == 'Title' && y.title_bgm.name == 'bgm' && y.cursor_se.name == 'cur' && y.words.gold == 'G' && y.test_battlers.size == 1 && y.test_battlers[0].level == 1 && q.title_name == 'TitleX' ? 1 : 0", 1},
        {"w = Win32API.new('user32', 'MessageBox', 'ipp', 'i'); c = w.dup; c.dll_name << 'X'; c.function_name << 'X'; c.import_types << 'X'; c.export_type << 'X'; r = RPG::Sprite.new; r.damage(10, false); r.animation(RPG::Animation.new, true); d = r.dup; d.dispose; w.dll_name == 'user32' && w.function_name == 'MessageBox' && w.import_types == 'ipp' && w.export_type == 'i' && c.dll_name == 'user32X' && !r.disposed? && !r.instance_variable_get(:@damage_sprite).disposed? && !r.instance_variable_get(:@animation_sprite).disposed? && d.disposed? ? 1 : 0", 1},
        {"vp = Viewport.new(0, 0, 10, 10); w = RPG::Weather.new(vp); w.type = 1; w.max = 20; w.ox = 5; q = w.dup; q.type = 2; q.max = 9; q.ox = 99; q.dispose; ok0 = w.type == 1 && w.max == 20 && w.ox == 5 && !w.disposed? && q.viewport.equal?(vp) && q.disposed?; r = w.clone; r.oy = 7; ok1 = w.oy == 0 && r.oy == 7 && !r.disposed?; w.dispose; ok0 && ok1 && w.disposed? ? 1 : 0", 1},
        {"c = Color.new(10, 20, 30, 40); q = c.dup; q.red = 99; q.alpha = 1; ok0 = c.red == 10 && c.alpha == 40 && q.green == 20 && q.blue == 30; t = Tone.new(-5, 6, 7, 8); u = t.clone; u.gray = 99; u.red = 50; ok1 = t.gray == 8 && t.red == -5 && u.green == 6; r = Rect.new(1, 2, 3, 4); v = r.dup; v.x = 99; v.width = 88; ok2 = r.x == 1 && r.width == 3 && v.y == 2 && v.height == 4; ok0 && ok1 && ok2 ? 1 : 0", 1},
        {"b = Bitmap.new('Graphics/Pictures/synthetic'); q = b.dup; q.filename << 'X'; ok0 = b.width == 32 && b.height == 32 && b.filename == 'Graphics/Pictures/synthetic' && q.filename == 'Graphics/Pictures/synthetic' && !b.disposed?; c = Bitmap.new(4, 3); ok1 = c.width == 4 && c.height == 3 && c.filename.nil?; begin; Bitmap.new(4); ok2 = false; rescue ArgumentError; ok2 = true; end; b.dispose; c.dispose; ok0 && ok1 && ok2 && b.disposed? ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.picture('synthetic'); b = RPG::Cache.picture('synthetic'); c = RPG::Cache.picture('synthetic', 90); e = RPG::Cache.picture(''); ok = a.equal?(b) && !a.equal?(c) && a.filename == 'synthetic' && c.filename == 'synthetic' && e.equal?(RPG::Cache.empty_bitmap) && e.filename.nil?; RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.picture('synthetic'); a.dispose; b = RPG::Cache.picture('synthetic'); ok0 = !b.equal?(a) && !b.disposed? && b.filename == 'synthetic'; e = RPG::Cache.empty_bitmap; e.dispose; f = RPG::Cache.picture(''); ok1 = !f.equal?(e) && !f.disposed? && f.equal?(RPG::Cache.empty_bitmap); RPG::Cache.clear; ok0 && ok1 ? 1 : 0", 1},
        {"RPG::Cache.clear; s = 'synthetic'; a = RPG::Cache.picture(s); s << 'X'; b = RPG::Cache.picture('synthetic'); ok = a.equal?(b) && a.filename == 'synthetic' && s == 'syntheticX'; RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.picture('synthetic'); a.filename << 'X'; b = RPG::Cache.picture('synthetic'); ok = a.equal?(b) && a.filename == 'synthetic' && b.filename == 'synthetic'; RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.picture('synthetic'); c = RPG::Cache.picture('synthetic', 90); e = RPG::Cache.empty_bitmap; RPG::Cache.clear; ok0 = a.disposed? && c.disposed? && e.disposed?; b = RPG::Cache.picture('synthetic'); f = RPG::Cache.empty_bitmap; ok1 = !b.equal?(a) && !b.disposed? && !f.equal?(e) && !f.disposed?; RPG::Cache.clear; ok0 && ok1 ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); b = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); c = RPG::Cache.load_bitmap('Graphics/System/', 'synthetic'); d = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic', 90); e = RPG::Cache.load_bitmap('Graphics/Pictures/', ''); ok = a.equal?(b) && !a.equal?(c) && !a.equal?(d) && a.filename == 'Graphics/Pictures/synthetic' && c.filename == 'Graphics/System/synthetic' && e.equal?(RPG::Cache.empty_bitmap); RPG::Cache.clear; ok0 = a.disposed?; f = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); ok1 = !f.equal?(a) && !f.disposed?; RPG::Cache.clear; ok && ok0 && ok1 ? 1 : 0", 1},
        {"RPG::Cache.clear; folder = 'Graphics/Pictures/'; name = 'synthetic'; a = RPG::Cache.load_bitmap(folder, name); folder << 'X'; name << 'X'; b = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); ok = a.equal?(b) && a.filename == 'Graphics/Pictures/synthetic'; RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; p1 = RPG::Cache.picture('synthetic'); i1 = RPG::Cache.icon('synthetic'); t1 = RPG::Cache.tile('synthetic', 1); t2 = RPG::Cache.tile('synthetic', 2); t1b = RPG::Cache.tile('synthetic', 1); e = RPG::Cache.tile('', 1); ok = !p1.equal?(i1) && !t1.equal?(t2) && t1.equal?(t1b) && !p1.equal?(t1) && e.equal?(RPG::Cache.empty_bitmap); RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; s = 'synthetic'.freeze; a = RPG::Cache.picture(s); b = RPG::Cache.picture('synthetic'); n1 = RPG::Cache.picture(nil); n2 = RPG::Cache.load_bitmap('Graphics/Pictures/', nil); ok = a.equal?(b) && a.filename == 'synthetic' && !a.filename.frozen? && n1.equal?(RPG::Cache.empty_bitmap) && n2.equal?(RPG::Cache.empty_bitmap); RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.picture(:synthetic); b = RPG::Cache.picture('synthetic'); c = RPG::Cache.load_bitmap(nil, 'synthetic'); d = RPG::Cache.load_bitmap('', :synthetic); ok = a.equal?(b) && a.filename == 'synthetic' && c.equal?(d) && c.filename == 'synthetic' && !a.equal?(c); RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.picture('synthetic', 90); b = RPG::Cache.picture('synthetic', 90.0); c = RPG::Cache.tile('synthetic', 1); d = RPG::Cache.tile('synthetic', 1.0); e = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic', '90'); f = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic', 90); ok = a.equal?(b) && c.equal?(d) && e.equal?(f) && !a.equal?(e); RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.picture('synthetic', nil); b = RPG::Cache.picture('synthetic', 0); c = RPG::Cache.tile('synthetic', nil); d = RPG::Cache.tile('synthetic', 0); e = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic', nil); f = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); ok = a.equal?(b) && c.equal?(d) && e.equal?(f) && !a.equal?(c); RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.tile('synthetic', 1, 90); b = RPG::Cache.tile('synthetic', 1, 90.0); c = RPG::Cache.tile('synthetic', 1); d = RPG::Cache.tile('synthetic', 2, 90); e = RPG::Cache.tile('synthetic', 1, nil); ok = a.equal?(b) && !a.equal?(c) && !a.equal?(d) && e.equal?(c); RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; s = 'synthetic'; a = RPG::Cache.picture(s); s << 'X'; b = RPG::Cache.picture('synthetic'); c = RPG::Cache.picture(s); a.dispose; d = RPG::Cache.picture('synthetic'); ok = a.equal?(b) && !a.equal?(c) && !d.equal?(a) && !d.disposed? && d.equal?(RPG::Cache.picture('synthetic')); RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.picture('synthetic', 90.9); b = RPG::Cache.picture('synthetic', 90); c = RPG::Cache.picture('synthetic', -90); d = RPG::Cache.tile('synthetic', '1', '90'); e = RPG::Cache.tile('synthetic', 1, 90); ok = a.equal?(b) && !a.equal?(c) && d.equal?(e); RPG::Cache.clear; ok ? 1 : 0", 1},
        {"RPG::Cache.clear; a = RPG::Cache.animation('synthetic'); b = RPG::Cache.character('synthetic'); c = RPG::Cache.animation('synthetic', 90); d = RPG::Cache.animation('synthetic', 90.0); e = RPG::Cache.picture('', 90); f = RPG::Cache.tile(nil, 1, 90); ok = !a.equal?(b) && !a.equal?(c) && c.equal?(d) && e.equal?(RPG::Cache.empty_bitmap) && f.equal?(e); r1 = RPG::Cache.clear; r2 = RPG::Cache.clear; ok && r1.nil? && r2.nil? && a.disposed? ? 1 : 0", 1},
        {"require 'zlib'; entries = [[1, 'First', Zlib::Deflate.deflate('$qr_bundle_value = 40; module QuestRubyBundleSynthetic; VALUE = 2; end')], [2, 'Second', Zlib::Deflate.deflate('$qr_bundle_value += QuestRubyBundleSynthetic::VALUE')]]; n = QuestRuby::ScriptBundle.load_entries(entries); n == 2 && $qr_bundle_value == 42 ? 1 : 0", 1},
        {"require 'zlib'; begin; QuestRuby::ScriptBundle.load_entries([[3, 'Broken', Zlib::Deflate.deflate(\"raise 'synthetic boom'\")]]); ok0 = false; rescue RGSSError => e; ok0 = e.message.include?('Broken') && e.cause.message == 'synthetic boom'; end; begin; QuestRuby::ScriptBundle.load_entries([[4, 'SyntaxBroken', Zlib::Deflate.deflate('def broken(')]]); ok1 = false; rescue RGSSError => e; ok1 = e.message.include?('SyntaxBroken') && e.cause.is_a?(SyntaxError); end; ok0 && ok1 ? 1 : 0", 1},
        {"require 'zlib'; entries = [[5, 'FromFile', Zlib::Deflate.deflate('$qr_bundle_value = 7')]]; save_data(entries, 'questruby_scripts.synthetic'); n = QuestRuby::ScriptBundle.load_file('questruby_scripts.synthetic'); File.delete('questruby_scripts.synthetic'); n == 1 && $qr_bundle_value == 7 ? 1 : 0", 1},
        {"require 'fileutils'; root = 'questruby_gamefiles_synthetic'; FileUtils.rm_rf(root); FileUtils.mkdir_p(root + '/Data'); File.write(root + '/Data/Scripts.rxdata', 'x'); a = QuestRuby::GameFiles.resolve(root, 'data/scripts.rxdata'); b = QuestRuby::GameFiles.resolve(root, 'DATA\\\\SCRIPTS.RXDATA'); c = QuestRuby::GameFiles.resolve(root, 'Data/Missing.rxdata'); d = QuestRuby::GameFiles.resolve(root, '../outside'); e = QuestRuby::GameFiles.resolve(root, ''); f = QuestRuby::GameFiles.resolve(root, 'Data/'); g = QuestRuby::GameFiles.resolve(root + '/nope', 'Data'); FileUtils.rm_rf(root); a == root + '/Data/Scripts.rxdata' && b == a && c.nil? && d.nil? && e.nil? && f == root + '/Data' && g.nil? ? 1 : 0", 1},
        {"require 'zlib'; u = \"$qr_utf8 = '\\xc3\\xa9'; $qr_utf8_enc = $qr_utf8.encoding.name\"; j = \"$qr_sjis = '\\x82\\xa0'; $qr_sjis_enc = $qr_sjis.encoding.name\"; m = \"# encoding: ascii-8bit\\n$qr_magic = '\\xc3\\xa9'; $qr_magic_enc = $qr_magic.encoding.name\"; entries = [[6, 'Utf8', Zlib::Deflate.deflate(u)], [7, 'Sjis', Zlib::Deflate.deflate(j)], [8, 'Magic', Zlib::Deflate.deflate(m)]]; n = QuestRuby::ScriptBundle.load_entries(entries); n == 3 && $qr_utf8.bytes == [0xC3, 0xA9] && $qr_utf8.length == 1 && $qr_utf8_enc == 'UTF-8' && $qr_sjis.bytes == [0x82, 0xA0] && $qr_sjis_enc == 'Shift_JIS' && $qr_magic.bytes == [0xC3, 0xA9] && $qr_magic_enc == 'ASCII-8BIT' ? 1 : 0", 1},
        {"require 'fileutils'; require 'zlib'; root = 'questruby_boot_synthetic'; FileUtils.rm_rf(root); FileUtils.mkdir_p(root + '/data'); entries = [[9, 'Boot', Zlib::Deflate.deflate('$qr_boot_value = 42')]]; save_data(entries, root + '/data/scripts.rvdata2'); n = QuestRuby::Boot.load_game_scripts(root); begin; QuestRuby::Boot.load_game_scripts(root + '/empty'); ok0 = false; rescue RGSSError; ok0 = true; end; FileUtils.rm_rf(root); n == 1 && $qr_boot_value == 42 && ok0 ? 1 : 0", 1},
        {"require 'fileutils'; base = 'questruby_rtp_synthetic'; FileUtils.rm_rf(base); FileUtils.mkdir_p(base + '/game/Graphics'); FileUtils.mkdir_p(base + '/rtp/Graphics/Pictures'); File.write(base + '/rtp/Graphics/Pictures/Title.png', 'x'); a = QuestRuby::GameFiles.resolve_any('graphics/pictures/title.png', [base + '/game', base + '/rtp']); FileUtils.mkdir_p(base + '/game/Graphics/Pictures'); File.write(base + '/game/Graphics/Pictures/Title.png', 'y'); b = QuestRuby::GameFiles.resolve_any('Graphics/Pictures/Title.png', [base + '/game', base + '/rtp']); c = QuestRuby::GameFiles.resolve_any('../outside', [base + '/game', base + '/rtp']); QuestRuby.rtp_roots = [base + '/rtp']; d = QuestRuby.rtp_roots; QuestRuby.rtp_roots = []; FileUtils.rm_rf(base); a == base + '/rtp/Graphics/Pictures/Title.png' && b == base + '/game/Graphics/Pictures/Title.png' && c.nil? && d == [base + '/rtp'] ? 1 : 0", 1},
        {"x = RPG::FutureThing.new; x.name = 'synthetic'; x.count = 3; y = Marshal.load(Marshal.dump(x)); z = RPG::FutureThing::Part.new; z.size = 9; w = Marshal.load(Marshal.dump(z)); y.name == 'synthetic' && y.count == 3 && y.respond_to?(:name) && w.size == 9 ? 1 : 0", 1},
        {"require 'zlib'; def qr_png_chunk(t, d); [d.bytesize].pack('N') + t + d + [Zlib.crc32(t + d)].pack('N'); end; sig = [137, 80, 78, 71, 13, 10, 26, 10].pack('C*'); ihdr = [2, 4].pack('NN') + [8, 6, 0, 0, 0].pack('C*'); raw = [1, 255, 0, 0, 255, 1, 255, 0, 129, 2, 1, 0, 255, 0, 10, 21, 30, 168, 4, 100, 100, 101, 0, 100, 206, 226, 215, 3, 0, 10, 20, 209, 221, 45, 75, 209].pack('C*'); png = sig + qr_png_chunk('IHDR', ihdr) + qr_png_chunk('IDAT', Zlib::Deflate.deflate(raw)) + qr_png_chunk('IEND', ''); w, h, rows = QuestRuby::PngDecoder.decode(png); ok0 = w == 2 && h == 4 && rows == [[[255, 0, 0, 255], [0, 255, 0, 128]], [[0, 0, 255, 255], [10, 20, 30, 40]], [[100, 100, 100, 255], [200, 50, 0, 255]], [[50, 60, 70, 80], [90, 100, 110, 120]]]; ihdr2 = [1, 1].pack('NN') + [8, 3, 0, 0, 0].pack('C*'); png2 = sig + qr_png_chunk('IHDR', ihdr2) + qr_png_chunk('PLTE', [9, 8, 7].pack('C*')) + qr_png_chunk('tRNS', [128].pack('C*')) + qr_png_chunk('IDAT', Zlib::Deflate.deflate([0, 0].pack('C*'))) + qr_png_chunk('IEND', ''); ok1 = QuestRuby::PngDecoder.decode(png2) == [1, 1, [[[9, 8, 7, 128]]]]; begin; QuestRuby::PngDecoder.decode(png.byteslice(0, 20)); ok2 = false; rescue RGSSError; ok2 = true; end; ok0 && ok1 && ok2 ? 1 : 0", 1},
        {"require 'fileutils'; require 'zlib'; def qr_png_chunk(t, d); [d.bytesize].pack('N') + t + d + [Zlib.crc32(t + d)].pack('N'); end; sig = [137, 80, 78, 71, 13, 10, 26, 10].pack('C*'); ihdr = [2, 1].pack('NN') + [8, 6, 0, 0, 0].pack('C*'); raw = [0, 255, 0, 0, 255, 0, 255, 0, 128].pack('C*'); png = sig + qr_png_chunk('IHDR', ihdr) + qr_png_chunk('IDAT', Zlib::Deflate.deflate(raw)) + qr_png_chunk('IEND', ''); root = 'questruby_bitmap_synthetic'; FileUtils.rm_rf(root); FileUtils.mkdir_p(root + '/Graphics/Pictures'); File.binwrite(root + '/Graphics/Pictures/Title.PNG', png); QuestRuby.game_root = root; b = Bitmap.new('graphics/pictures/title'); c0 = b.get_pixel(0, 0); c1 = b.get_pixel(1, 0); ok0 = b.width == 2 && b.height == 1 && c0.red == 255 && c0.alpha == 255 && c1.green == 255 && c1.alpha == 128; m = Bitmap.new('Graphics/Pictures/Missing'); ok1 = m.width == 32 && m.height == 32 && m.get_pixel(0, 0).alpha == 0; RPG::Cache.clear; cb = RPG::Cache.load_bitmap('Graphics/Pictures/', 'title'); ok2 = cb.width == 2 && cb.height == 1; RPG::Cache.clear; File.binwrite(root + '/Graphics/Pictures/Photo.jpg', 'notajpeg'); begin; Bitmap.new('Graphics/Pictures/Photo.jpg'); ok3 = false; rescue RGSSError; ok3 = true; end; QuestRuby.game_root = nil; FileUtils.rm_rf(root); ok0 && ok1 && ok2 && ok3 ? 1 : 0", 1},
        {"require 'zlib'; begin; QuestRuby::ScriptBundle.load_entries([[10, 'BrokenRec', Zlib::Deflate.deflate(\"raise 'rec boom'\")]]); ok0 = false; rescue RGSSError; ok0 = QuestRuby.last_error == ['failure', 'BrokenRec', 'RuntimeError', 'rec boom']; end; begin; QuestRuby::ScriptBundle.load_entries([[11, 'ResetRec', Zlib::Deflate.deflate('raise RGSSReset')]]); ok1 = false; rescue RGSSReset; ok1 = QuestRuby.last_error == ['reset', 'ResetRec', 'RGSSReset', '']; end; begin; QuestRuby::ScriptBundle.load_entries([[12, 'ExitRec', Zlib::Deflate.deflate('exit 3')]]); ok2 = false; rescue SystemExit; ok2 = QuestRuby.last_error == ['exit', 'ExitRec', 'SystemExit', '3']; end; ok0 && ok1 && ok2 ? 1 : 0", 1},
        {"api = Win32API.new('kernel32', 'GetTickCount', '', 'i'); api.call == 0 && api.call(1, 'x') == 0 ? 1 : 0", 1},
        {"begin; raise RGSSError, 'x'; rescue RGSSError => e; e.message == 'x' && RGSSError < StandardError && RGSSReset < StandardError ? 1 : 0; end", 1},
    };
    {
        int shim_state = 0;
        rb_eval_string_protect(questruby_compat_shim, &shim_state);
        if (shim_state != 0) {
            questruby_value inspected = rb_inspect(rb_errinfo());
            printf("FAIL: compat shim raised (state=%d): %s\n", shim_state,
                   rb_string_value_cstr(&inspected));
            return 1;
        }
    }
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
    printf("PASS: host CRuby smoke (eval + Marshal + encoding + zlib)\n");
    return 0;
}
