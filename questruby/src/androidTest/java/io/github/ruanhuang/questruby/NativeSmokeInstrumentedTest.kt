package io.github.ruanhuang.questruby

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator/device proof for the Phase 1 spike: the packaged native
 * libraries load, CRuby starts on the dedicated thread, and a synthetic
 * expression evaluates. Requires the staged native libs in the tested
 * APK (see cruby-spike.yml packaging step); plain CI only compiles this
 * test, it does not run it.
 */
@RunWith(AndroidJUnit4::class)
class NativeSmokeInstrumentedTest {

    @Test
    fun evalLongEvaluatesSyntheticExpression() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtimeRoot = File(context.filesDir, "questruby-runtime")
        val stdlibDir = StdlibExtractor.extractIfNeeded(context, runtimeRoot)
        assertTrue(File(stdlibDir, "set.rb").isFile)

        sharedEngine().let { engine ->
            assertEval(engine, "40 + 2", 42L)
            // Stdlib .rb from extracted assets + static-linked zlib ext.
            assertEval(engine, "require 'set'; Set[1, 2, 2].size", 2L)
            assertEval(
                engine,
                "require 'zlib'; " +
                    "Zlib::Inflate.inflate(Zlib::Deflate.deflate('questruby')).bytesize",
                9L,
            )
            // Phase 2 compat shim slice A, installed at interpreter start.
            assertEval(engine, "Fixnum == Integer && Bignum == Integer ? 1 : 0", 1L)
            assertEval(engine, "File.exists?('/') && Dir.exists?('/') ? 1 : 0", 1L)
            assertEval(engine, "\$KCODE == 'u' ? 1 : 0", 1L)
            assertEval(engine, "Encoding.default_external == Encoding::UTF_8 ? 1 : 0", 1L)
            assertEval(engine, "\$LOAD_PATH.include?('.') ? 1 : 0", 1L)
            assertEval(
                engine,
                "\$KCODE = 's'; Encoding.default_external == Encoding::Shift_JIS ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "\$KCODE = 'u'; Encoding.default_external == Encoding::UTF_8 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "c = Color.new(300, -5, 128); " +
                    "c.red == 255 && c.green == 0 && c.blue == 128 && " +
                    "c.alpha == 255 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "c = Color.new(1, 2, 3, 4); c.set(9, 8, 7); " +
                    "c == Color.new(9, 8, 7, 255) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "tb = Table.new(2, 2, 2); tb[1, 1, 1] = -1; " +
                    "u = Marshal.load(Marshal.dump(tb)); " +
                    "c = Marshal.load(Marshal.dump(Color.new(1, 2, 3, 4))); " +
                    "u[1, 1, 1] == -1 && tb._dump.bytesize == 36 && " +
                    "c == Color.new(1, 2, 3, 4) && " +
                    "Marshal.load(Marshal.dump(Rect.new(-3, 4, 5, 6))) == " +
                    "Rect.new(-3, 4, 5, 6) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'fileutils'; root = '" + runtimeRoot.absolutePath + "'; " +
                    "FileUtils.mkdir_p(root + '/Fonts'); " +
                    "File.binwrite(root + '/Fonts/QuestFileFont.TTF', 'synthetic'); " +
                    "QuestRuby.game_root = root; " +
                    "ok = Font.exist?('questfilefont') && !Font.exist?('OtherFont'); " +
                    "QuestRuby.game_root = nil; " +
                    "FileUtils.rm_rf(root + '/Fonts'); ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Tone.new(300, -300, 128, 999); " +
                    "t.red == 255 && t.green == -255 && t.blue == 128 && " +
                    "t.gray == 255 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Tone.new(1, 2, 3, 4); t.set(-9, 8, -7); " +
                    "t == Tone.new(-9, 8, -7, 0) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "r = Rect.new(1, 2, 30, 40); " +
                    "r.x == 1 && r.y == 2 && r.width == 30 && " +
                    "r.height == 40 && !r.empty? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "r = Rect.new; r.empty? && r == Rect.new(0, 0, 0, 0) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "r = Rect.new(1, 2, 3, 4); r.set(-5, 6, 0, 7); " +
                    "r.empty? && r == Rect.new(-5, 6, 0, 7) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Table.new(2, 3); t[1, 2] = 7; " +
                    "t.xsize == 2 && t.ysize == 3 && t.zsize == 1 && " +
                    "t[1, 2] == 7 && t[0, 0] == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Table.new(2, 2, 2); t[1, 1, 1] = 9; " +
                    "t.resize(3, 2, 2); t.xsize == 3 && " +
                    "t[1, 1, 1] == 9 && t[2, 0, 0] == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Table.new(4); t[3] = 5; " +
                    "t[3] == 5 && t[9].nil? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(2, 2); b.width == 2 && " +
                    "b.rect == Rect.new(0, 0, 2, 2) && " +
                    "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(2, 2); " +
                    "b.set_pixel(1, 1, Color.new(10, 20, 30, 40)); " +
                    "b.get_pixel(1, 1) == Color.new(10, 20, 30, 40) && " +
                    "b.get_pixel(9, 9) == Color.new(0, 0, 0, 0) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(3, 3); " +
                    "b.fill_rect(1, 0, 2, 2, Color.new(255, 0, 0, 255)); " +
                    "b.fill_rect(Rect.new(0, 2, 1, 1), Color.new(0, 255, 0, 255)); " +
                    "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) && " +
                    "b.get_pixel(2, 1) == Color.new(255, 0, 0, 255) && " +
                    "b.get_pixel(0, 2) == Color.new(0, 255, 0, 255) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(3, 2); " +
                    "b.gradient_fill_rect(0, 0, 3, 1, Color.new(0, 0, 0, 255), " +
                    "Color.new(100, 200, 50, 255)); " +
                    "b.gradient_fill_rect(Rect.new(0, 1, 1, 1), " +
                    "Color.new(10, 20, 30, 40), Color.new(200, 0, 0, 255), true); " +
                    "b.get_pixel(0, 0) == Color.new(0, 0, 0, 255) && " +
                    "b.get_pixel(1, 0) == Color.new(50, 100, 25, 255) && " +
                    "b.get_pixel(2, 0) == Color.new(100, 200, 50, 255) && " +
                    "b.get_pixel(0, 1) == Color.new(10, 20, 30, 40) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(3, 3); " +
                    "b.set_pixel(1, 1, Color.new(255, 255, 255, 255)); " +
                    "b.blur.equal?(b) && " +
                    "b.get_pixel(1, 1) == Color.new(28, 28, 28, 28) && " +
                    "b.get_pixel(0, 0) == Color.new(64, 64, 64, 64) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(3, 3); " +
                    "b.fill_rect(0, 0, 3, 3, Color.new(9, 9, 9, 255)); " +
                    "b.clear_rect(1, 1, 1, 1); " +
                    "b.clear_rect(Rect.new(0, 0, 1, 1)); " +
                    "b.get_pixel(1, 1) == Color.new(0, 0, 0, 0) && " +
                    "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) && " +
                    "b.get_pixel(2, 2) == Color.new(9, 9, 9, 255) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Bitmap.new(2, 1); s.fill_rect(0, 0, 2, 1, " +
                    "Color.new(100, 0, 0, 255)); b = Bitmap.new(3, 2); " +
                    "b.blt(1, 1, s, Rect.new(0, 0, 2, 1)).equal?(b) && " +
                    "b.get_pixel(1, 1) == Color.new(100, 0, 0, 255) && " +
                    "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) && " +
                    "b.blt(0, 0, s, Rect.new(0, 0, 1, 1), 0) && " +
                    "b.get_pixel(0, 0) == Color.new(0, 0, 0, 0) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Bitmap.new(1, 1); s.set_pixel(0, 0, " +
                    "Color.new(100, 0, 0, 255)); b = Bitmap.new(2, 2); " +
                    "b.stretch_blt(Rect.new(0, 0, 2, 2), s, " +
                    "Rect.new(0, 0, 1, 1)).equal?(b) && " +
                    "b.get_pixel(1, 1) == Color.new(100, 0, 0, 255) && " +
                    "b.get_pixel(0, 1) == Color.new(100, 0, 0, 255) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(2, 1); b.set_pixel(0, 0, " +
                    "Color.new(255, 0, 0, 255)); b.set_pixel(1, 0, " +
                    "Color.new(128, 128, 128, 200)); " +
                    "b.hue_change(120).equal?(b) && " +
                    "b.get_pixel(0, 0) == Color.new(0, 255, 0, 255) && " +
                    "b.get_pixel(1, 0) == Color.new(128, 128, 128, 200) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(3, 3); b.fill_rect(0, 0, 3, 3, " +
                    "Color.new(10, 20, 30, 255)); " +
                    "b.radial_blur(120, 16).equal?(b) && " +
                    "b.get_pixel(1, 1) == Color.new(10, 20, 30, 255) && " +
                    "b.get_pixel(0, 0) == Color.new(10, 20, 30, 255) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(64, 32); b.font.size == 24 && " +
                    "b.text_size('AB').width > 0 && " +
                    "b.text_size('AB').height == 24 && " +
                    "b.text_size('').width == 0 && " +
                    "b.draw_text(0, 0, 64, 32, 'AB').equal?(b) && " +
                    "b.draw_text(Rect.new(0, 0, 64, 32), 'AB', 1)" +
                    ".equal?(b) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(64, 32); b.font.color = " +
                    "Color.new(255, 255, 255, 255); " +
                    "b.draw_text(0, 0, 64, 32, 'AB'); n = 0; " +
                    "32.times { |y| 64.times { |x| " +
                    "n += 1 if b.get_pixel(x, y).alpha > 0 } }; " +
                    "n > 0 && QuestRuby.respond_to?(:render_text) && " +
                    "QuestRuby.respond_to?(:measure_text) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; " +
                    "Plane.clear_registry; Tilemap.clear_registry; " +
                    "ts = Bitmap.new(256, 64); " +
                    "ts.fill_rect(0, 0, 32, 32, Color.new(255, 0, 0, 255)); " +
                    "ts.fill_rect(32, 0, 32, 32, Color.new(0, 255, 0, 255)); " +
                    "md = Table.new(2, 1, 3); md[0, 0, 0] = 384; " +
                    "md[1, 0, 0] = 385; pr = Table.new(400); pr[385] = 1; " +
                    "tm = Tilemap.new; tm.tileset = ts; tm.map_data = md; " +
                    "tm.priorities = pr; layers = tm.composed_layers(64, 32); " +
                    "ok = layers.size == 2 && " +
                    "layers[0][1].get_pixel(32, 32) == Color.new(255, 0, 0, 255) && " +
                    "layers[1][1].get_pixel(64, 32) == Color.new(0, 255, 0, 255) && " +
                    "QuestRuby.scene_snapshot.size == 2; tm.dispose; " +
                    "ok = ok && QuestRuby.scene_snapshot.empty?; " +
                    "Tilemap.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(1, 1); b.dispose; b.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "f = Font.new('Synthetic', 20); f.name == 'Synthetic' && " +
                    "f.size == 20 && !f.bold && !f.italic && " +
                    "f.color == Color.new(255, 255, 255, 255) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Font.default_name = nil; Font.default_size = 18; " +
                    "f = Font.new; ok = f.size == 18 && f.name.nil?; " +
                    "Font.default_size = 24; " +
                    "ok && Font.default_size == 24 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "f = Font.new; ok = f.outline && !f.shadow && f.out_color == Color.new(0, 0, 0, 128); f.outline = false; f.shadow = true; f.out_color = Color.new(1, 2, 3, 4); ok && !f.outline && f.shadow && f.out_color == Color.new(1, 2, 3, 4) && Font.default_outline && !Font.default_shadow ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "v = Viewport.new(1, 2, 30, 40); " +
                    "v.rect == Rect.new(1, 2, 30, 40) && v.visible && " +
                    "v.z == 0 && v.ox == 0 && v.oy == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "v = Viewport.new(Rect.new(5, 6, 7, 8)); v.z = 10; " +
                    "v.color = Color.new(1, 2, 3, 4); v.dispose; " +
                    "v.rect == Rect.new(5, 6, 7, 8) && v.z == 10 && " +
                    "v.color == Color.new(1, 2, 3, 4) && v.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Sprite.new; s.visible && s.bitmap.nil? && " +
                    "s.opacity == 255 && s.zoom_x == 1.0 && s.width == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Sprite.new(Viewport.new(0, 0, 10, 10)); " +
                    "s.bitmap = Bitmap.new(4, 3); s.opacity = 999; s.dispose; " +
                    "s.src_rect == Rect.new(0, 0, 4, 3) && s.width == 4 && " +
                    "s.height == 3 && s.opacity == 255 && s.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Sprite.new; ok = s.wave_amp == 0 && s.wave_length == 180 && s.wave_speed == 360 && s.wave_phase == 0; s.wave_amp = 5; s.wave_length = 90; s.wave_speed = 120; s.wave_phase = 45; ok && s.wave_amp == 5 && s.wave_length == 90 && s.wave_speed == 120 && s.wave_phase == 45 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "p = Plane.new; p.visible && p.bitmap.nil? && " +
                    "p.opacity == 255 && p.zoom_x == 1.0 && p.z == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "p = Plane.new(Viewport.new(0, 0, 10, 10)); " +
                    "p.bitmap = Bitmap.new(4, 3); p.opacity = -5; p.ox = 7; " +
                    "p.dispose; p.bitmap.width == 4 && p.opacity == 0 && " +
                    "p.ox == 7 && p.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Window.new; w.padding == 12 && w.padding_bottom == 12 && (w.padding_bottom = 18) == 18 && (w.padding = 20) == 20 && " +
                    "w.visible && w.active && w.opacity == 255 && " +
                    "w.openness == 255 && w.open? && w.contents.nil? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Window.new(1, 2, 100, 50); w.contents = Bitmap.new(68, 18); " +
                    "w.opacity = 999; w.openness = 0; w.move(3, 4, 120, 60); " +
                    "w.dispose; w.x == 3 && w.width == 120 && w.opacity == 255 && " +
                    "w.close? && w.contents.width == 68 && w.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Graphics.frame_rate == 60 && Graphics.width == 640 && " +
                    "Graphics.height == 480 && Graphics.brightness == 255 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "c = Graphics.frame_count; Graphics.update; Graphics.freeze; " +
                    "Graphics.transition; Graphics.fadeout(1); " +
                    "b = Graphics.brightness; Graphics.fadein(1); " +
                    "Graphics.resize_screen(544, 416); " +
                    "Graphics.frame_count == c + 11 && b == 0 && " +
                    "Graphics.brightness == 255 && Graphics.width == 544 && " +
                    "Graphics.height == 416 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Graphics.play_movie('synthetic.ogv').nil? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Graphics.snap_to_bitmap; b.is_a?(Bitmap) && " +
                    "b.width == Graphics.width && " +
                    "b.height == Graphics.height ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Graphics.brightness = 999; a = Graphics.brightness; " +
                    "Graphics.brightness = -5; b = Graphics.brightness; " +
                    "Graphics.brightness = 255; a == 255 && b == 0 && " +
                    "Graphics.brightness == 255 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Graphics.frame_rate = 999; a = Graphics.frame_rate; " +
                    "Graphics.frame_rate = 1; b = Graphics.frame_rate; " +
                    "Graphics.frame_rate = 60; a == 120 && b == 10 && " +
                    "Graphics.frame_rate == 60 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Tilemap.new; t.bitmaps[0] = Bitmap.new(32, 32); " +
                    "t.flags = Table.new(4); t.bitmaps.size == 9 && " +
                    "t.bitmaps[0].width == 32 && t.bitmaps[8].nil? && " +
                    "t.flags.xsize == 4 && t.visible && !t.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Audio.bgm_play('synthetic', 80, 90, 12345); " +
                    "Audio.bgs_play('amb', 70, 100, 678); " +
                    "a = Audio.bgm_pos; b = Audio.bgs_pos; " +
                    "Audio.bgm_stop; Audio.bgs_stop; " +
                    "a == 12345 && b == 678 && Audio.bgm_pos == 0 && " +
                    "Audio.bgs_pos == 0 ? 1 : 0",
                1L,
            )
            // Audio commands publish to HostBridge at once on Android.
            HostBridge.drainAudioCommands()
            assertEval(
                engine,
                "Audio.bgm_play('a,b', 80, 90, 123); " +
                    "Audio.se_play('hit', 70, 110); Audio.bgm_fade(500); " +
                    "Audio.bgs_stop; Audio.drain_commands.empty? && " +
                    "Audio.state(:bgm).nil? ? 1 : 0",
                1L,
            )
            assertEquals(
                listOf(
                    AudioCommand("play", "bgm", "a,b", 80, 90, 123L),
                    AudioCommand("play", "se", "hit", 70, 110, 0L),
                    AudioCommand("fade", "bgm", "", 0, 100, 500L),
                    AudioCommand("stop", "bgs", "", 0, 100, 0L),
                ),
                HostBridge.drainAudioCommands(),
            )
            assertEval(
                engine,
                "s = Sprite.new; d = s.bush_opacity; s.bush_opacity = 999; " +
                    "a = s.bush_opacity; s.bush_opacity = -5; " +
                    "d == 128 && a == 255 && s.bush_opacity == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Sprite.new; p = Plane.new; s.blend_type = 99; " +
                    "p.blend_type = -1; a = s.blend_type; b = p.blend_type; " +
                    "s.blend_type = 1; a == 2 && b == 0 && " +
                    "s.blend_type == 1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::BGM.new('synthetic', 80, 90).play(4321); " +
                    "RPG::BGS.new('amb', 70, 100).play(876); " +
                    "a = Audio.bgm_pos; b = Audio.bgs_pos; " +
                    "RPG::BGM.stop; RPG::BGS.stop; " +
                    "a == 4321 && b == 876 && Audio.bgm_pos == 0 && " +
                    "Audio.bgs_pos == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "f = RPG::AudioFile.new('synthetic', 999, 999); a = [f.volume, f.pitch]; f.volume = -5; f.pitch = 1; a == [100, 150] && f.volume == 0 && f.pitch == 50 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Window.new; w.padding = -5; w.padding_bottom = -1; a = [w.padding, w.padding_bottom]; w.padding = 20; a == [0, 0] && w.padding == 20 && w.padding_bottom == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Sprite.new; s.bush_depth = -8; a = s.bush_depth; s.bush_depth = 16; a == 0 && s.bush_depth == 16 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Sprite.new; s.wave_amp = -4; a = s.wave_amp; s.wave_amp = 6; a == 0 && s.wave_amp == 6 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Sprite.new; s.wave_length = 0; a = s.wave_length; s.wave_length = -10; b = s.wave_length; s.wave_length = 90; a == 1 && b == 1 && s.wave_length == 90 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Graphics.resize_screen(0, -5); a = [Graphics.width, Graphics.height]; Graphics.resize_screen(544, 416); b = [Graphics.width, Graphics.height]; Graphics.resize_screen(640, 480); a == [1, 1] && b == [544, 416] && Graphics.width == 640 && Graphics.height == 480 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "old = Graphics.frame_count; Graphics.frame_count = -5; a = Graphics.frame_count; Graphics.frame_count = 123; b = Graphics.frame_count; Graphics.frame_count = old; a == 0 && b == 123 && Graphics.frame_count == old ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Audio.bgm_play('synthetic', 100, 100, -99); a = Audio.bgm_pos; Audio.bgs_play('synthetic', 100, 100, -1); b = Audio.bgs_pos; Audio.bgm_play('synthetic', 100, 100, 42); c = Audio.bgm_pos; Audio.bgm_stop; Audio.bgs_stop; a == 0 && b == 0 && c == 42 && Audio.bgm_pos == 0 && Audio.bgs_pos == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "old = Font.default_size; Font.default_size = 0; a = Font.default_size; Font.default_size = 99999; b = Font.default_size; Font.default_size = 32; c = Font.new.size; Font.default_size = old; a == 1 && b == 1000 && c == 32 && Font.default_size == old ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Window.new(0, 0, -10, -20); a = [w.width, w.height]; w.width = 320; w.height = -1; b = [w.width, w.height]; w.move(5, 6, -3, 240); a == [0, 0] && b == [320, 0] && w.x == 5 && w.y == 6 && w.width == 0 && w.height == 240 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "v = Viewport.new(1, 2, -10, -20); a = [v.rect.x, v.rect.y, v.rect.width, v.rect.height]; v.rect = Rect.new(3, 4, 320, -1); b = [v.rect.width, v.rect.height]; v2 = Viewport.new(Rect.new(5, 6, -7, 240)); a == [1, 2, 0, 0] && b == [320, 0] && v2.rect.width == 0 && v2.rect.height == 240 ? 1 : 0",
                1L,
            )
            assertEval(engine, "w = Window.new(0, 0, 100, 100); w.cursor_rect = Rect.new(1, 2, -10, 30); a = [w.cursor_rect.x, w.cursor_rect.y, w.cursor_rect.width, w.cursor_rect.height]; w.cursor_rect = Rect.new(3, 4, 50, -1); a == [1, 2, 0, 30] && w.cursor_rect.width == 50 && w.cursor_rect.height == 0 ? 1 : 0", 1L)
            assertEval(engine, "s = Sprite.new; s.src_rect = Rect.new(1, 2, -10, 30); a = [s.src_rect.x, s.src_rect.y, s.src_rect.width, s.src_rect.height, s.width, s.height]; s.src_rect = Rect.new(3, 4, 50, -1); a == [1, 2, 0, 30, 0, 30] && s.src_rect.width == 50 && s.src_rect.height == 0 ? 1 : 0", 1L)
            assertEval(engine, "s = Sprite.new; d = s.wave_speed; s.wave_speed = -90; a = s.wave_speed; s.wave_speed = 720; d == 360 && a == 0 && s.wave_speed == 720 ? 1 : 0", 1L)
            assertEval(engine, "s = Sprite.new; d = s.wave_phase; s.wave_phase = -45; a = s.wave_phase; s.wave_phase = 90; d == 0 && a == 0 && s.wave_phase == 90 ? 1 : 0", 1L)
            assertEval(engine, "w = Window.new; d = w.viewport; v = Viewport.new(0, 0, 64, 64); w.viewport = v; d.nil? && w.viewport.equal?(v) ? 1 : 0", 1L)
            assertEval(engine, "Font.default_name = ['QuestTestFont']; ok = Font.exist?('QuestTestFont') && Font.exist?(['Nope', 'QuestTestFont']) && !Font.exist?('Nope') && !Font.exist?(nil); Font.default_name = nil; ok && !Font.exist?('QuestTestFont') ? 1 : 0", 1L)
            assertEval(engine, "t = Table.new(2, 2); t[0, 0] = 99999; t[1, 0] = -99999; t[0, 1] = 123; t[0, 0] == 32767 && t[1, 0] == -32768 && t[0, 1] == 123 ? 1 : 0", 1L)
            assertEval(engine, "c = Color.new(0, 0, 0, 0); c.set(Color.new(10, 20, 30, 40)); tn = Tone.new(0, 0, 0, 0); tn.set(Tone.new(-5, 6, 7, 8)); r = Rect.new; r.set(Rect.new(1, 2, 3, 4)); c == Color.new(10, 20, 30, 40) && tn == Tone.new(-5, 6, 7, 8) && r == Rect.new(1, 2, 3, 4) ? 1 : 0", 1L)
            assertEval(engine, "respond_to?(:rgss_stop) && respond_to?(:rgss_main) ? 1 : 0", 1L)
            assertEval(
                engine,
                "Input::DOWN == 2 && Input::LEFT == 4 && Input::RIGHT == 6 && " +
                    "Input::UP == 8 && Input.dir4 == 0 && Input.dir8 == 0 && " +
                    "!Input.press?(Input::C) && !Input.trigger?(Input::C) && " +
                    "!Input.repeat?(Input::C) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Audio.bgm_play('synthetic', 999, 999); Audio.se_play('s'); " +
                    "a = Audio.state(:bgm); Audio.bgm_stop; " +
                    "a == ['synthetic', 100, 150] && Audio.state(:bgm).nil? && " +
                    "Audio.state(:se) == ['s', 100, 100] && Audio.bgm_pos == 0 ? 1 : 0",
                1L,
            )
            // Absolute path: process cwd is read-only before chdir.
            val savePath = File(runtimeRoot, "questruby_synthetic.rxdata").absolutePath
            assertEval(
                engine,
                "save_data([1, 'x', {:a => true}], '$savePath'); " +
                    "d = load_data('$savePath'); " +
                    "File.delete('$savePath'); " +
                    "d == [1, 'x', {:a => true}] && !File.exist?('$savePath') ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "f = RPG::AudioFile.new; b = RPG::BGM.new('synthetic', 80, 90); " +
                    "b.play; s = Audio.state(:bgm); RPG::BGM.stop; " +
                    "f.name == '' && f.volume == 100 && f.pitch == 100 && " +
                    "b.is_a?(RPG::AudioFile) && b == RPG::BGM.new('synthetic', 80, 90) && " +
                    "s == ['synthetic', 80, 90] && Audio.state(:bgm).nil? && " +
                    "RPG::SE.new('x').pitch == 100 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Tilemap.new; t.map_data = Table.new(2, 3); t.ox = 16; " +
                    "t.visible && t.oy == 0 && t.autotiles.size == 7 && " +
                    "t.map_data.xsize == 2 && t.map_data.ysize == 3 && " +
                    "t.tileset.nil? && !t.disposed? && (t.dispose; t.disposed?) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "r = RPG::MoveRoute.new; c = RPG::MoveCommand.new(14, [1, 2]); r.repeat && !r.skippable && r.list.size == 1 && r.list[0].code == 0 && r.list[0].parameters == [] && c.code == 14 && c.parameters == [1, 2] ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "e = RPG::EventCommand.new; f = RPG::EventCommand.new(101, 2, ['x']); e.code == 0 && e.indent == 0 && e.parameters == [] && f.code == 101 && f.indent == 2 && f.parameters == ['x'] ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "c = RPG::CommonEvent.new; c.name = 'synthetic'; c.trigger = 2; c.id == 0 && c.name == 'synthetic' && c.trigger == 2 && c.switch_id == 1 && c.list.size == 1 && c.list[0].is_a?(RPG::EventCommand) && c.list[0].code == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "m = RPG::MapInfo.new; m.name = 'synthetic'; m.parent_id = 3; m.name == 'synthetic' && m.parent_id == 3 && m.order == 0 && !m.expanded && m.scroll_x == 0 && m.scroll_y == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "c = RPG::Event::Page::Condition.new; c.switch1_valid = true; c.self_switch_ch = 'B'; c.switch1_valid && !c.switch2_valid && !c.variable_valid && !c.self_switch_valid && c.switch1_id == 1 && c.switch2_id == 1 && c.variable_id == 1 && c.variable_value == 0 && c.self_switch_ch == 'B' ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "g = RPG::Event::Page::Graphic.new; g.character_name = 'synthetic'; g.tile_id == 0 && g.character_name == 'synthetic' && g.character_hue == 0 && g.direction == 2 && g.pattern == 0 && g.opacity == 255 && g.blend_type == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "p = RPG::Event::Page.new; p.trigger = 1; p.condition.is_a?(RPG::Event::Page::Condition) && p.graphic.is_a?(RPG::Event::Page::Graphic) && p.move_type == 0 && p.move_speed == 3 && p.move_frequency == 3 && p.move_route.is_a?(RPG::MoveRoute) && p.walk_anime && !p.step_anime && !p.direction_fix && !p.through && !p.always_on_top && p.trigger == 1 && p.list.size == 1 && p.list[0].is_a?(RPG::EventCommand) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "e = RPG::Event.new(3, 4); e.name = 'synthetic'; e.id == 0 && e.name == 'synthetic' && e.x == 3 && e.y == 4 && e.pages.size == 1 && e.pages[0].is_a?(RPG::Event::Page) && RPG::Event.new.x == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "m = RPG::Map.new(10, 8); m.tileset_id = 2; m.tileset_id == 2 && m.width == 10 && m.height == 8 && !m.autoplay_bgm && m.bgm.is_a?(RPG::AudioFile) && !m.autoplay_bgs && m.bgs.is_a?(RPG::AudioFile) && m.encounter_list == [] && m.encounter_step == 30 && m.data.is_a?(Table) && m.data.xsize == 10 && m.data.ysize == 8 && m.data.zsize == 3 && m.events == {} && RPG::Map.new.width == 20 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = RPG::Tileset.new; t.name = 'synthetic'; t.id == 0 && t.name == 'synthetic' && t.tileset_name == '' && t.autotile_names == Array.new(7, '') && t.panorama_name == '' && t.panorama_hue == 0 && t.fog_name == '' && t.fog_hue == 0 && t.fog_opacity == 64 && t.fog_blend_type == 0 && t.fog_zoom == 200 && t.fog_sx == 0 && t.fog_sy == 0 && t.battleback_name == '' && t.passages.is_a?(Table) && t.passages.xsize == 384 && t.priorities.xsize == 384 && t.terrain_tags.xsize == 384 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "a = RPG::Actor.new; a.name = 'synthetic'; a.id == 0 && a.name == 'synthetic' && a.class_id == 1 && a.initial_level == 1 && a.final_level == 99 && a.exp_basis == 30 && a.exp_inflation == 30 && a.character_name == '' && a.character_hue == 0 && a.battler_name == '' && a.battler_hue == 0 && a.parameters.is_a?(Table) && a.parameters.xsize == 6 && a.parameters.ysize == 100 && a.weapon_id == 0 && a.armor1_id == 0 && a.armor2_id == 0 && a.armor3_id == 0 && a.armor4_id == 0 && !a.weapon_fix && !a.armor1_fix && !a.armor2_fix && !a.armor3_fix && !a.armor4_fix ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "k = RPG::Class.new; k.name = 'synthetic'; k.learnings << RPG::Class::Learning.new; k.id == 0 && k.name == 'synthetic' && k.position == 0 && k.weapon_set == [] && k.armor_set == [] && k.element_ranks.is_a?(Table) && k.element_ranks.xsize == 1 && k.state_ranks.is_a?(Table) && k.state_ranks.xsize == 1 && k.learnings.size == 1 && k.learnings[0].level == 1 && k.learnings[0].skill_id == 1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = RPG::Skill.new; s.name = 'synthetic'; s.id == 0 && s.name == 'synthetic' && s.icon_name == '' && s.description == '' && s.scope == 0 && s.occasion == 1 && s.animation1_id == 0 && s.animation2_id == 0 && s.menu_se.is_a?(RPG::AudioFile) && s.common_event_id == 0 && s.sp_cost == 0 && s.power == 0 && s.atk_f == 0 && s.eva_f == 0 && s.str_f == 0 && s.dex_f == 0 && s.agi_f == 0 && s.int_f == 100 && s.hit == 100 && s.pdef_f == 0 && s.mdef_f == 100 && s.menu_se.volume == 80 && s.variance == 15 && s.element_set == [] && s.plus_state_set == [] && s.minus_state_set == [] ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "i = RPG::Item.new; i.name = 'synthetic'; i.id == 0 && i.name == 'synthetic' && i.icon_name == '' && i.description == '' && i.scope == 0 && i.occasion == 0 && i.animation1_id == 0 && i.animation2_id == 0 && i.menu_se.is_a?(RPG::AudioFile) && i.common_event_id == 0 && i.price == 0 && i.consumable && i.parameter_type == 0 && i.parameter_points == 0 && i.recover_hp_rate == 0 && i.recover_hp == 0 && i.recover_sp_rate == 0 && i.recover_sp == 0 && i.hit == 100 && i.pdef_f == 0 && i.mdef_f == 0 && i.variance == 15 && i.element_set == [] && i.plus_state_set == [] && i.minus_state_set == [] ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = RPG::Weapon.new; w.name = 'synthetic'; w.id == 0 && w.name == 'synthetic' && w.icon_name == '' && w.description == '' && w.animation1_id == 0 && w.animation2_id == 0 && w.price == 0 && w.atk == 0 && w.pdef == 0 && w.mdef == 0 && w.str_plus == 0 && w.dex_plus == 0 && w.agi_plus == 0 && w.int_plus == 0 && w.element_set == [] && w.plus_state_set == [] && w.minus_state_set == [] ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "a = RPG::Armor.new; a.name = 'synthetic'; a.kind = 2; a.id == 0 && a.name == 'synthetic' && a.icon_name == '' && a.description == '' && a.kind == 2 && a.auto_state_id == 0 && a.price == 0 && a.pdef == 0 && a.mdef == 0 && a.eva == 0 && a.str_plus == 0 && a.dex_plus == 0 && a.agi_plus == 0 && a.int_plus == 0 && a.guard_element_set == [] && a.plus_state_set == [] && a.minus_state_set == [] ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "e = RPG::Enemy.new; e.name = 'synthetic'; e.actions << RPG::Enemy::Action.new; e.id == 0 && e.name == 'synthetic' && e.battler_name == '' && e.battler_hue == 0 && e.maxhp == 0 && e.maxsp == 0 && e.str == 0 && e.dex == 0 && e.agi == 0 && e.int == 0 && e.atk == 0 && e.pdef == 0 && e.mdef == 0 && e.eva == 0 && e.animation1_id == 0 && e.animation2_id == 0 && e.element_ranks.is_a?(Table) && e.element_ranks.xsize == 1 && e.state_ranks.is_a?(Table) && e.state_ranks.xsize == 1 && e.actions.size == 1 && e.actions[0].kind == 0 && e.actions[0].basic == 0 && e.actions[0].skill_id == 1 && e.actions[0].condition_turn_a == 0 && e.actions[0].condition_turn_b == 1 && e.actions[0].condition_hp == 100 && e.actions[0].condition_level == 1 && e.actions[0].condition_switch_id == 0 && e.actions[0].rating == 5 && e.exp == 0 && e.gold == 0 && e.item_id == 0 && e.weapon_id == 0 && e.armor_id == 0 && e.treasure_prob == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "st = RPG::State.new; st.name = 'synthetic'; st.id == 0 && st.name == 'synthetic' && st.animation_id == 0 && st.restriction == 0 && !st.nonresistance && !st.zero_hp && !st.cant_get_exp && !st.cant_evade && !st.slip_damage && st.rating == 5 && st.hit_rate == 100 && st.maxhp_rate == 100 && st.maxsp_rate == 100 && st.str_rate == 100 && st.dex_rate == 100 && st.agi_rate == 100 && st.int_rate == 100 && st.atk_rate == 100 && st.pdef_rate == 100 && st.mdef_rate == 100 && st.eva == 0 && st.battle_only && st.hold_turn == 0 && st.auto_release_prob == 0 && st.shock_release_prob == 0 && st.guard_element_set == [] && st.plus_state_set == [] && st.minus_state_set == [] ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "tr = RPG::Troop.new; tr.name = 'synthetic'; tr.members << RPG::Troop::Member.new; tr.id == 0 && tr.name == 'synthetic' && tr.members.size == 1 && tr.members[0].enemy_id == 1 && tr.members[0].x == 0 && tr.members[0].y == 0 && !tr.members[0].hidden && !tr.members[0].immortal && tr.pages.size == 1 && tr.pages[0].span == 0 && tr.pages[0].list.size == 1 && tr.pages[0].list[0].is_a?(RPG::EventCommand) && !tr.pages[0].condition.turn_valid && !tr.pages[0].condition.enemy_valid && !tr.pages[0].condition.actor_valid && !tr.pages[0].condition.switch_valid && tr.pages[0].condition.turn_a == 0 && tr.pages[0].condition.turn_b == 1 && tr.pages[0].condition.enemy_index == 0 && tr.pages[0].condition.enemy_hp == 50 && tr.pages[0].condition.actor_id == 1 && tr.pages[0].condition.actor_hp == 50 && tr.pages[0].condition.switch_id == 1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "an = RPG::Animation.new; an.name = 'synthetic'; an.timings << RPG::Animation::Timing.new; an.id == 0 && an.name == 'synthetic' && an.animation_name == '' && an.animation_hue == 0 && an.position == 1 && an.frame_max == 1 && an.frames.size == 1 && an.frames[0].cell_max == 0 && an.frames[0].cell_data.is_a?(Table) && an.frames[0].cell_data.xsize == 0 && an.frames[0].cell_data.ysize == 0 && an.timings.size == 1 && an.timings[0].frame == 0 && an.timings[0].se.name == '' && an.timings[0].se.volume == 80 && an.timings[0].flash_scope == 0 && an.timings[0].flash_color == Color.new(255, 255, 255, 255) && an.timings[0].flash_duration == 5 && an.timings[0].condition == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "sy = RPG::System.new; sy.words.gold = 'G'; sy.test_battlers << RPG::System::TestBattler.new; sy.magic_number == 0 && sy.party_members == [1] && sy.elements == [nil, ''] && sy.switches == [nil, ''] && sy.variables == [nil, ''] && sy.windowskin_name == '' && sy.title_name == '' && sy.gameover_name == '' && sy.battle_transition == '' && sy.title_bgm.volume == 100 && sy.battle_bgm.volume == 100 && sy.battle_end_me.volume == 100 && sy.gameover_me.volume == 100 && sy.cursor_se.volume == 80 && sy.decision_se.volume == 80 && sy.enemy_collapse_se.volume == 80 && sy.words.gold == 'G' && sy.words.hp == '' && sy.words.equip == '' && sy.test_battlers.size == 1 && sy.test_battlers[0].actor_id == 1 && sy.test_battlers[0].level == 1 && sy.test_battlers[0].weapon_id == 0 && sy.test_battlers[0].armor4_id == 0 && sy.test_troop_id == 1 && sy.start_map_id == 1 && sy.start_x == 0 && sy.start_y == 0 && sy.battleback_name == '' && sy.battler_name == '' && sy.battler_hue == 0 && sy.edit_map_id == 1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.character(''); b = RPG::Cache.character(''); c = RPG::Cache.icon('synthetic', 0); d = RPG::Cache.icon('synthetic', 0); e = RPG::Cache.icon('synthetic', 10); RPG::Cache.clear; f = RPG::Cache.icon('synthetic', 0); t = RPG::Cache.tile('', 0); a.width == 32 && a.height == 32 && a.equal?(b) && c.equal?(d) && !c.equal?(e) && !c.equal?(f) && t.width == 32 && t.height == 32 && RPG::Cache.respond_to?(:animation) && RPG::Cache.respond_to?(:windowskin) && RPG::Cache.respond_to?(:clear) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "sp = RPG::Sprite.new; ok0 = sp.is_a?(::Sprite) && !sp.effect? && !sp.blink?; sp.whiten; ok1 = sp.effect?; 16.times { sp.update }; ok2 = !sp.effect?; sp.damage(10, false); ok3 = sp.effect?; sp2 = RPG::Sprite.new; sp2.loop_animation(RPG::Animation.new); sp2.blink_on; ok4 = sp2.blink? && !sp2.effect?; sp2.animation(RPG::Animation.new, true); ok5 = sp2.effect?; sp2.animation(nil, false); ok6 = !sp2.effect?; sp.dispose; sp2.dispose; ok0 && ok1 && ok2 && ok3 && ok4 && ok5 && ok6 && sp.disposed? && sp2.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = RPG::Weather.new; ok0 = w.type == 0 && w.max == 0 && w.ox == 0 && w.oy == 0 && w.viewport.nil?; w.type = 99; w.max = 99; ok1 = w.type == 3 && w.max == 40; w.type = -1; w.max = -1; ok2 = w.type == 0 && w.max == 0; vp = Viewport.new(0, 0, 10, 10); w2 = RPG::Weather.new(vp); w2.type = 1; w2.max = 20; w2.ox = 5; w2.oy = -3; w2.update; ok3 = w2.viewport.equal?(vp) && w2.type == 1 && w2.max == 20 && w2.ox == 5 && w2.oy == -3; w.dispose; w2.dispose; ok0 && ok1 && ok2 && ok3 && w.disposed? && w2.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "n = 0; r = rgss_main { n += 1; raise RGSSReset if n == 1; 7 }; ok0 = n == 2 && r == 7; ok1 = msgbox('hi').nil? && msgbox_p('hi').nil?; ok0 && ok1 ? 1 : 0",
                1L
            )
            assertEval(
                engine,
                "kb = 'x' * 256; ok1 = Win32API.new('user32', 'SetKeyboardState', 'p', 'i').call(kb) == 1 && Win32API.new('user32', 'GetSysColor', 'i', 'i').call(5) == 0xffffff && Win32API.new('user32', 'GetSysColor', 'i', 'i').call(8) == 0; ok2 = Win32API.new('kernel32', 'GetUserDefaultLangID', '', 'i').call == 0x0409 && Win32API.new('kernel32', 'GetSystemDefaultLangID', '', 'i').call == 0x0409; cs = Win32API.new('kernel32', 'CompareStringA', 'iipipi', 'i'); ok3 = cs.call(0, 1, 'Synthetic', -1, 'synthetic', -1) == 2 && cs.call(0, 0, 'a', -1, 'b', -1) == 1 && cs.call(0, 0, 'b', -1, 'a', -1) == 3; buf = 'x' * 32; ok4 = Win32API.new('kernel32', 'GetNumberFormatA', 'iipppi', 'i').call(0, 0, '1234.50', nil, buf, 32) == 8 && buf == '1234.50' && Win32API.new('kernel32', 'GetCurrencyFormatA', 'iipppi', 'i').call(0, 0, '12.50', nil, buf, 32) == 7 && buf == '\$12.50'; ev = Win32API.new('kernel32', 'CreateEventA', 'piip', 'i').call(nil, 0, 0, 'QuestRubyOpenEvent'); ok5 = ev > 0 && Win32API.new('kernel32', 'OpenEventA', 'iip', 'i').call(0, 0, 'QuestRubyOpenEvent') == ev && Win32API.new('kernel32', 'OpenEventA', 'iip', 'i').call(0, 0, 'MissingSynthetic') == 0; QuestRuby.event_store = nil; nbuf = [41].pack('l<'); ok6 = Win32API.new('kernel32', 'InterlockedIncrement', 'p', 'i').call(nbuf) == 42 && Win32API.new('kernel32', 'InterlockedDecrement', 'p', 'i').call(nbuf) == 41 && Win32API.new('kernel32', 'InterlockedExchange', 'pi', 'i').call(nbuf, 7) == 41 && nbuf.unpack1('l<') == 7 && Win32API.new('kernel32', 'InterlockedExchangeAdd', 'pi', 'i').call(nbuf, 5) == 7 && nbuf.unpack1('l<') == 12; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('user32', 'EnumWindows', 'pi', 'i').call(nil, 0) == 1; tbuf = 'x' * 16; ok2 = Win32API.new('kernel32', 'GetStringTypeA', 'iipip', 'i').call(0, 1, 'A1 ', 3, tbuf) == 1 && tbuf.unpack('v3') == [1, 4, 16]; buf = 'x' * 64; ok3 = Win32API.new('user32', 'wsprintfA', 'ppsi', 'i').call(buf, '%s=%d', 'Level', 7) == 7 && buf == 'Level=7'; ok4 = Win32API.new('kernel32', 'SetLocalTime', 'p', 'i').call(nil) == 1 && Win32API.new('kernel32', 'SetSystemTime', 'p', 'i').call(nil) == 1; abuf = 'x' * 8; sbuf = 'x' * 8; ok5 = Win32API.new('kernel32', 'GetProcessAffinityMask', 'ipp', 'i').call(-1, abuf, sbuf) == 1 && abuf.unpack1('Q<') == 1 && sbuf.unpack1('Q<') == 1 && Win32API.new('kernel32', 'SetProcessAffinityMask', 'ii', 'i').call(-1, 1) == 1 && Win32API.new('kernel32', 'GetThreadPriority', 'i', 'i').call(-2) == 0 && Win32API.new('kernel32', 'SetThreadPriority', 'ii', 'i').call(-2, 0) == 1; ebuf = [0].pack('V'); ok6 = Win32API.new('kernel32', 'CreateThread', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetExitCodeThread', 'ip', 'i').call(-2, ebuf) == 1 && ebuf.unpack1('V') == 259 && Win32API.new('kernel32', 'SleepEx', 'ii', 'i').call(1, 0) == 0 && Win32API.new('kernel32', 'SwitchToThread', '', 'i').call == 0; sibuf = 'x' * 64; Win32API.new('kernel32', 'GetNativeSystemInfo', 'p', 'i').call(sibuf); ok6 = ok6 && sibuf.unpack1('v') == 12; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('shlwapi', 'StrCmpA', 'pp', 'i').call('a', 'b') == -1 && Win32API.new('shlwapi', 'StrCmpIA', 'pp', 'i').call('Synthetic', 'synthetic') == 0 && Win32API.new('shlwapi', 'StrCmpA', 'pp', 'i').call('b', 'a') == 1; buf = 'x' * 16; ok1 = ok1 && Win32API.new('shlwapi', 'StrCpyA', 'pp', 'p').call(buf, 'Level') == 'Level' && Win32API.new('shlwapi', 'StrCatA', 'pp', 'p').call(buf, '=7') == 'Level=7' && buf == 'Level=7'; mbuf = [0].pack('V'); ok2 = Win32API.new('kernel32', 'SetConsoleMode', 'ii', 'i').call(0x11, 0x5) == 1 && Win32API.new('kernel32', 'GetConsoleMode', 'ip', 'i').call(0x11, mbuf) == 1 && mbuf.unpack1('V') == 5; QuestRuby.console_mode = nil; ok3 = Win32API.new('user32', 'LoadCursorA', 'pi', 'i').call(nil, 32512) > 0 && Win32API.new('user32', 'LoadIconA', 'pi', 'i').call(nil, 32512) > 0 && Win32API.new('user32', 'LoadImageA', 'piiiii', 'i').call(nil, 1, 0, 0, 0, 0) > 0 && Win32API.new('user32', 'GetKeyboardLayout', 'i', 'i').call(0) == 0x04090409; kbuf = 'x' * 16; ok3 = ok3 && Win32API.new('user32', 'GetKeyboardLayoutNameA', 'p', 'i').call(kbuf) == 1 && kbuf == '00000409'; cbuf = 'x' * 4; ok3 = ok3 && Win32API.new('user32', 'ToAscii', 'iippii', 'i').call(65, 0, nil, cbuf, 0) == 1 && cbuf == 'A'; sbuf = 'x' * 8; ok4 = Win32API.new('gdi32', 'GetTextExtentPoint32A', 'ipip', 'i').call(1, 'Level', 5, sbuf) == 1 && sbuf.unpack('l<l<') == [40, 16]; ok5 = Win32API.new('gdi32', 'BitBlt', 'iiiiiiiii', 'i').call(1, 0, 0, 8, 8, 1, 0, 0, 0xcc0020) == 1 && Win32API.new('gdi32', 'StretchBlt', 'i', 'i').call(1) == 1 && Win32API.new('gdi32', 'PatBlt', 'i', 'i').call(1) == 1 && Win32API.new('user32', 'FillRect', 'ipi', 'i').call(1, nil, 1) == 1 && Win32API.new('user32', 'FrameRect', 'ipi', 'i').call(1, nil, 1) == 1 && Win32API.new('user32', 'InvertRect', 'ip', 'i').call(1, nil) == 1; ok6 = Win32API.new('user32', 'DrawTextA', 'ipipi', 'i').call(1, 'Level', 5, nil, 0) == 16 && Win32API.new('gdi32', 'TextOutA', 'iiipi', 'i').call(1, 0, 0, 'Level', 5) == 1 && Win32API.new('gdi32', 'GetPixel', 'iii', 'i').call(1, 0, 0) == 0xffffff && Win32API.new('gdi32', 'SetPixel', 'iiii', 'i').call(1, 0, 0, 0x112233) == 0x112233 && Win32API.new('gdi32', 'Ellipse', 'iiiii', 'i').call(1, 0, 0, 8, 8) == 1 && Win32API.new('gdi32', 'LineTo', 'iii', 'i').call(1, 8, 8) == 1; pbuf = 'x' * 8; ok6 = ok6 && Win32API.new('gdi32', 'MoveToEx', 'iiip', 'i').call(1, 2, 3, pbuf) == 1 && pbuf.unpack('l<l<') == [0, 0]; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('urlmon', 'URLDownloadToFileA', 'pp', 'i').call(nil, 'synthetic') == 0 && Win32API.new('wininet', 'InternetOpenA', 'p', 'i').call('synthetic') == 0 && Win32API.new('shell32', 'ShellExecuteExA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'WinExec', 'pi', 'i').call('synthetic', 0) == 0; ok2 = Win32API.new('winmm', 'mciSendStringA', 'ppii', 'i').call('play synthetic', nil, 0, 0) == 0 && Win32API.new('winmm', 'PlaySoundA', 'pii', 'i').call('synthetic', 0, 0) == 1 && Win32API.new('winmm', 'joyGetPos', 'ip', 'i').call(0, nil) == 165; ok3 = Win32API.new('user32', 'FindWindowExA', 'pppp', 'i').call(nil, nil, nil, 'Game') == 0 && Win32API.new('user32', 'SetParent', 'ii', 'i').call(1, 0) == 0 && Win32API.new('user32', 'MessageBoxExA', 'ippi i'.delete(' '), 'i').call(0, 'Synthetic', 'QuestRuby', 0, 0) == 1; ok4 = Win32API.new('comdlg32', 'GetOpenFileNameA', 'p', 'i').call(nil) == 0 && Win32API.new('comdlg32', 'ChooseColorA', 'p', 'i').call(nil) == 0; b1 = 'x' * 8; b2 = 'x' * 8; b3 = 'x' * 8; ok5 = Win32API.new('kernel32', 'GetDiskFreeSpaceExA', 'pppp', 'i').call(nil, b1, b2, b3) == 1 && b1.unpack1('Q<') == (1 << 34) && b2.unpack1('Q<') == (1 << 34) && b3.unpack1('Q<') == (1 << 34); ok6 = Win32API.new('kernel32', 'GetConsoleMode', 'ip', 'i').call(0x11, b1) == 1; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('user32', 'RegisterClipboardFormatA', 'p', 'i').call('Synthetic') >= 0xc000 && Win32API.new('user32', 'RegisterClipboardFormatA', 'p', 'i').call('Synthetic') == Win32API.new('user32', 'RegisterClipboardFormatA', 'p', 'i').call('Synthetic'); ok2 = Win32API.new('shell32', 'DragAcceptFiles', 'ii', 'i').call(1, 1) == 1 && Win32API.new('shell32', 'DragQueryFileA', 'p', 'i').call(0) == 0 && Win32API.new('shell32', 'DragFinish', 'i', 'i').call(0) == 1; ok3 = Win32API.new('hhctrl', 'HtmlHelpA', 'i', 'i').call(0) == 0 && Win32API.new('user32', 'WinHelpA', 'i', 'i').call(0) == 0; ok4 = Win32API.new('comdlg32', 'PrintDlgA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'EnumPrintersA', 'i', 'i').call(0) == 0 && Win32API.new('gdi32', 'StartDocA', 'i', 'i').call(1) == -1 && Win32API.new('comdlg32', 'CommDlgExtendedError', '', 'i').call == 0; ok5 = Win32API.new('kernel32', 'CreateFileMappingA', 'i', 'i').call(0) == 0 && Win32API.new('kernel32', 'MapViewOfFile', 'i', 'i').call(0) == 0 && Win32API.new('kernel32', 'UnmapViewOfFile', 'i', 'i').call(0) == 1; buf = 'x' * 4; ok6 = Win32API.new('kernel32', 'VirtualProtect', 'iiip', 'i').call(0, 4096, 4, buf) == 1 && buf.unpack1('V') == 4; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "buf = 'x' * 64; ok1 = Win32API.new('kernel32', 'QueryDosDeviceA', 'ppi', 'i').call(nil, buf, 64) == 23 && buf == '\\\\Device\\\\HarddiskVolume1' && Win32API.new('kernel32', 'DefineDosDeviceA', 'ipp', 'i').call(0, 'Q:', 'C:') == 0; ok2 = Win32API.new('mpr', 'WNetGetUserA', 'ppp', 'i').call(nil, buf, nil) == 2250 && Win32API.new('mpr', 'WNetAddConnectionA', 'ppp', 'i').call('\\\\\\\\synthetic', nil, nil) == 2250 && Win32API.new('mpr', 'WNetCancelConnection2A', 'pii', 'i').call('Q:', 0, 0) == 2250; ok3 = Win32API.new('iphlpapi', 'GetAdaptersInfo', 'pp', 'i').call(nil, nil) == 232 && Win32API.new('iphlpapi', 'GetNetworkParams', 'pp', 'i').call(nil, nil) == 232; sbuf = [64].pack('V'); ok4 = Win32API.new('kernel32', 'GetComputerNameExA', 'ipp', 'i').call(0, buf, sbuf) == 1 && buf == 'QuestRuby' && sbuf.unpack1('V') == 9 && Win32API.new('kernel32', 'SetComputerNameA', 'p', 'i').call('Synthetic') == 0 && Win32API.new('secur32', 'GetUserNameExA', 'ipp', 'i').call(0, buf, sbuf) == 1 && buf == 'Player'; ok5 = Win32API.new('advapi32', 'LookupAccountNameA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'ConvertSidToStringSidA', 'pp', 'i').call(nil, nil) == 0; ok6 = Win32API.new('advapi32', 'OpenProcessToken', 'iip', 'i').call(-1, 0, nil) == 0 && Win32API.new('advapi32', 'DuplicateToken', 'iip', 'i').call(0, 0, nil) == 0 && Win32API.new('advapi32', 'AdjustTokenPrivileges', 'i', 'i').call(0) == 0 && Win32API.new('advapi32', 'LookupPrivilegeValueA', 'ppp', 'i').call(nil, 'SeSynthetic', nil) == 0 && Win32API.new('advapi32', 'GetTokenInformation', 'i', 'i').call(0) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('rasapi32', 'RasDialA', 'p', 'i').call(nil) != 0 && Win32API.new('rasapi32', 'RasEnumConnectionsA', 'ppp', 'i').call(nil, nil, nil) != 0 && Win32API.new('tapi32', 'lineInitialize', 'p', 'i').call(nil) != 0 && Win32API.new('rasapi32', 'RasHangUpA', 'i', 'i').call(0) == 0; ok2 = Win32API.new('setupapi', 'SetupDiGetClassDevsA', 'p', 'i').call(nil) == -1 && Win32API.new('setupapi', 'SetupDiDestroyDeviceInfoList', 'i', 'i').call(-1) == 1 && Win32API.new('cfgmgr32', 'CM_Get_DevNode_Status', 'p', 'i').call(nil) != 0; buf = 'x' * 12; ok3 = Win32API.new('kernel32', 'GetSystemPowerStatus', 'p', 'i').call(buf) == 1 && buf.getbyte(0) == 1 && buf.getbyte(2) == 100 && Win32API.new('powrprof', 'SetSuspendState', 'iii', 'i').call(0, 0, 0) == 0 && Win32API.new('powrprof', 'GetPwrCapabilities', 'p', 'i').call(buf) == 1; ok4 = Win32API.new('wtsapi32', 'WTSQuerySessionInformationA', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSSendMessageA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'WTSGetActiveConsoleSessionId', '', 'i').call == 1; ok5 = Win32API.new('netapi32', 'NetUserEnum', 'p', 'i').call(nil) != 0 && Win32API.new('netapi32', 'NetShareEnum', 'p', 'i').call(nil) != 0 && Win32API.new('netapi32', 'NetServerEnum', 'p', 'i').call(nil) != 0 && Win32API.new('netapi32', 'NetApiBufferFree', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('advapi32', 'CredReadA', 'ppip', 'i').call('Synthetic', 1, 0, nil) == 0 && Win32API.new('advapi32', 'CredWriteA', 'pi', 'i').call(nil, 0) == 0 && Win32API.new('advapi32', 'CredDeleteA', 'pii', 'i').call('Synthetic', 1, 0) == 0 && Win32API.new('advapi32', 'LsaOpenPolicy', 'p', 'i').call(nil) != 0 && Win32API.new('samlib', 'SamConnect', 'p', 'i').call(nil) != 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('advapi32', 'CryptAcquireContextA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'CryptGenRandom', 'iip', 'i').call(0, 4, nil) == 0 && Win32API.new('advapi32', 'CryptReleaseContext', 'ii', 'i').call(0, 0) == 1; ok2 = Win32API.new('bcrypt', 'BCryptOpenAlgorithmProvider', 'p', 'i').call(nil) != 0 && Win32API.new('bcrypt', 'BCryptGenRandom', 'p', 'i').call(nil) != 0 && Win32API.new('crypt32', 'CertOpenSystemStoreA', 'ip', 'i').call(0, 'MY') == 0 && Win32API.new('crypt32', 'CertCloseStore', 'ii', 'i').call(0, 0) == 1; ok3 = Win32API.new('winhttp', 'WinHttpOpen', 'p', 'i').call(nil) == 0 && Win32API.new('winhttp', 'WinHttpConnect', 'p', 'i').call(nil) == 0 && Win32API.new('winhttp', 'WinHttpCloseHandle', 'i', 'i').call(0) == 1; ok4 = Win32API.new('dnsapi', 'DnsQuery_A', 'p', 'i').call(nil) != 0 && Win32API.new('ws2_32', 'WSAStartup', 'ip', 'i').call(0x202, nil) != 0 && Win32API.new('ws2_32', 'getaddrinfo', 'p', 'i').call(nil) != 0 && Win32API.new('ws2_32', 'socket', 'iii', 'i').call(2, 1, 6) == -1 && Win32API.new('ws2_32', 'WSACleanup', '', 'i').call == 0; buf = 'x' * 260; ok5 = Win32API.new('shell32', 'SHGetFolderPathA', 'iiip', 'i').call(0, 5, 0, buf) == 0 && buf == '.' && Win32API.new('shell32', 'SHGetSpecialFolderPathA', 'ipii', 'i').call(0, buf, 5, 0) == 1 && buf == '.' && Win32API.new('shell32', 'SHBrowseForFolderA', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('advapi32', 'CryptCreateHash', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'CryptDestroyHash', 'i', 'i').call(0) == 1 && Win32API.new('ncrypt', 'NCryptOpenStorageProvider', 'p', 'i').call(nil) != 0 && Win32API.new('shell32', 'SHFileOperationA', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('ole32', 'CoInitialize', 'p', 'i').call(nil) == 0 && Win32API.new('ole32', 'CoInitializeEx', 'pi', 'i').call(nil, 2) == 0 && Win32API.new('ole32', 'OleInitialize', 'p', 'i').call(nil) == 0 && Win32API.new('ole32', 'CoUninitialize', '', 'i').call == 0 && Win32API.new('ole32', 'CoCreateInstance', 'p', 'i').call(nil) == -2147221164; h = Win32API.new('ole32', 'CoTaskMemAlloc', 'i', 'i').call(16); ok2 = h > 0 && Win32API.new('ole32', 'CoTaskMemRealloc', 'ii', 'i').call(h, 32) > 0 && Win32API.new('ole32', 'CoTaskMemFree', 'i', 'i').call(h) == 0 && Win32API.new('shell32', 'SHGetMalloc', 'p', 'i').call(nil) != 0 && Win32API.new('shell32', 'SHGetPathFromIDListA', 'pp', 'i').call(nil, nil) == 0; buf = 'x' * 64; ok3 = Win32API.new('ole32', 'StringFromGUID2', 'ppi', 'i').call(nil, buf, 40) == 39 && buf == '{00000000-0000-0000-0000-000000000000}' && Win32API.new('ole32', 'CLSIDFromString', 'pp', 'i').call('{00000000-0000-0000-0000-000000000000}', buf) == 0 && buf.length == 16 && Win32API.new('rpcrt4', 'UuidCreate', 'p', 'i').call(buf) == 0 && Win32API.new('rpcrt4', 'UuidToStringA', 'pp', 'i').call(nil, buf) == 0 && buf == '00000000-0000-0000-0000-000000000000'; Win32API.new('user32', 'SetClipboardData', 'ip', 'i').call(1, 'questruby'); buf2 = 'x' * 64; ok4 = Win32API.new('user32', 'EnumClipboardFormats', 'i', 'i').call(0) == 1 && Win32API.new('user32', 'EnumClipboardFormats', 'i', 'i').call(1) == 0 && Win32API.new('user32', 'GetPriorityClipboardFormat', 'pi', 'i').call(nil, 0) == 1 && Win32API.new('user32', 'GetClipboardFormatNameA', 'ipi', 'i').call(1, buf2, 64) == 0 && Win32API.new('user32', 'GetClipboardFormatNameA', 'ipi', 'i').call(0xc001, buf2, 64) == 15 && buf2 == 'QuestRubyFormat'; heap = Win32API.new('kernel32', 'HeapCreate', 'iii', 'i').call(0, 0, 0); mem = Win32API.new('kernel32', 'GlobalAlloc', 'ii', 'i').call(0, 8); ok5 = heap > 0 && Win32API.new('kernel32', 'HeapReAlloc', 'iiii', 'i').call(heap, 0, mem, 16) > 0 && Win32API.new('kernel32', 'GlobalReAlloc', 'iii', 'i').call(mem, 16, 0) > 0 && Win32API.new('kernel32', 'GlobalHandle', 'i', 'i').call(mem) == mem && Win32API.new('kernel32', 'HeapDestroy', 'i', 'i').call(heap) == 1 && Win32API.new('kernel32', 'VirtualQuery', 'ppi', 'i').call(nil, nil, 28) == 0 && Win32API.new('kernel32', 'IsBadReadPtr', 'pi', 'i').call(nil, 1) == 1; ok6 = Win32API.new('ole32', 'RegisterDragDrop', 'pp', 'i').call(nil, nil) != 0 && Win32API.new('ole32', 'DoDragDrop', 'p', 'i').call(nil) != 0 && Win32API.new('ole32', 'OleSetClipboard', 'p', 'i').call(nil) != 0 && Win32API.new('ole32', 'OleGetClipboard', 'p', 'i').call(nil) != 0 && Win32API.new('ole32', 'OleFlushClipboard', '', 'i').call == 0 && Win32API.new('ole32', 'IsEqualGUID', 'pp', 'i').call('a', 'a') == 1; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('user32', 'GetTopWindow', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'GetNextWindow', 'pi', 'i').call(nil, 2) == 0 && Win32API.new('user32', 'GetAncestor', 'pi', 'i').call(nil, 1) == 0 && Win32API.new('user32', 'IsChild', 'pp', 'i').call(nil, nil) == 0; ok2 = Win32API.new('user32', 'WindowFromPoint', 'i', 'i').call(0) == 0 && Win32API.new('user32', 'ChildWindowFromPoint', 'pi', 'i').call(nil, 0) == 0 && Win32API.new('user32', 'RealChildWindowFromPoint', 'pi', 'i').call(nil, 0) == 0 && Win32API.new('user32', 'WindowFromDC', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('user32', 'MapWindowPoints', 'pppi', 'i').call(nil, nil, nil, 1) == 0 && Win32API.new('user32', 'GetClassLongA', 'pi', 'i').call(nil, -26) == 0 && Win32API.new('user32', 'SetClassLongA', 'pii', 'i').call(nil, -26, 1) == 0 && Win32API.new('user32', 'GetClassLongPtrA', 'pi', 'i').call(nil, -26) == 0; ok4 = Win32API.new('user32', 'CallWindowProcA', 'ppiii', 'i').call(nil, nil, 0, 0, 0) == 0 && Win32API.new('user32', 'GetWindowInfo', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('user32', 'GetGUIThreadInfo', 'ip', 'i').call(0, nil) == 0 && Win32API.new('user32', 'GetWindowPlacement', 'pp', 'i').call(nil, nil) == 0; ok5 = Win32API.new('user32', 'SetWindowPlacement', 'pp', 'i').call(nil, nil) == 1 && Win32API.new('user32', 'AnimateWindow', 'pii', 'i').call(nil, 100, 0) == 1 && Win32API.new('user32', 'FlashWindow', 'pi', 'i').call(nil, 1) == 1 && Win32API.new('user32', 'RedrawWindow', 'pppi', 'i').call(nil, nil, nil, 0) == 1 && Win32API.new('user32', 'ValidateRect', 'pp', 'i').call(nil, nil) == 1; ok6 = Win32API.new('user32', 'BeginPaint', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('user32', 'EndPaint', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('user32', 'GetWindowModuleFileNameA', 'ppi', 'i').call(nil, nil, 64) == 0 && Win32API.new('user32', 'InternalGetWindowText', 'ppi', 'i').call(nil, nil, 64) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('user32', 'CreateMenu', '', 'i').call != 0 && Win32API.new('user32', 'CreatePopupMenu', '', 'i').call != 0 && Win32API.new('user32', 'DestroyMenu', 'p', 'i').call(nil) == 1 && Win32API.new('user32', 'AppendMenuA', 'piip', 'i').call(nil, 0, 1, nil) == 1; ok2 = Win32API.new('user32', 'GetMenu', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'GetMenuItemCount', 'p', 'i').call(nil) == -1 && Win32API.new('user32', 'GetMenuItemID', 'pi', 'i').call(nil, 0) == -1 && Win32API.new('user32', 'TrackPopupMenu', 'piiiiii', 'i').call(nil, 0, 0, 0, 0, nil, 0) == 0; ok3 = Win32API.new('user32', 'GetScrollPos', 'pi', 'i').call(nil, 0) == 0 && Win32API.new('user32', 'SetScrollPos', 'piii', 'i').call(nil, 0, 5, 1) == 0 && Win32API.new('user32', 'GetScrollInfo', 'pip', 'i').call(nil, 0, nil) == 0 && Win32API.new('user32', 'ScrollWindow', 'piiiii', 'i').call(nil, 0, 0, nil, nil) == 1; ok4 = Win32API.new('user32', 'CreateDialogParamA', 'pipip', 'i').call(nil, nil, nil, nil, 0) == 0 && Win32API.new('user32', 'DialogBoxParamA', 'pipip', 'i').call(nil, nil, nil, nil, 0) == -1 && Win32API.new('user32', 'EndDialog', 'pi', 'i').call(nil, 1) == 1 && Win32API.new('user32', 'GetNextDlgTabItem', 'ppi', 'i').call(nil, nil, 0) == 0; ok5 = Win32API.new('user32', 'SetDlgItemTextA', 'pip', 'i').call(nil, 1, nil) == 1 && Win32API.new('user32', 'GetDlgItemTextA', 'pippii', 'i').call(nil, 1, nil, 64) == 0 && Win32API.new('user32', 'CheckDlgButton', 'pii', 'i').call(nil, 1, 1) == 1 && Win32API.new('user32', 'IsDlgButtonChecked', 'pi', 'i').call(nil, 1) == 0; ok6 = Win32API.new('user32', 'IsIconic', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'IsZoomed', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'OpenIcon', 'p', 'i').call(nil) == 1 && Win32API.new('user32', 'GetShellWindow', '', 'i').call == 0 && Win32API.new('user32', 'PostQuitMessage', 'i', 'i').call(0) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('imm32', 'ImmGetContext', 'p', 'i').call(nil) == 0 && Win32API.new('imm32', 'ImmGetOpenStatus', 'p', 'i').call(nil) == 0 && Win32API.new('imm32', 'ImmGetCompositionStringA', 'pipi', 'i').call(nil, 0, nil, 0) == 0 && Win32API.new('imm32', 'ImmIsIME', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('imm32', 'ImmReleaseContext', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('imm32', 'ImmSetOpenStatus', 'pi', 'i').call(nil, 1) == 0 && Win32API.new('imm32', 'ImmAssociateContext', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('imm32', 'ImmNotifyIME', 'piii', 'i').call(nil, 0, 0, 0) == 0; ok3 = Win32API.new('user32', 'SetWinEventHook', 'iipppii', 'i').call(0, 0, nil, nil, 0, 0, 0) == 0 && Win32API.new('user32', 'NotifyWinEvent', 'ipii', 'i').call(0, nil, 0, 0) == 0 && Win32API.new('oleacc', 'AccessibleObjectFromWindow', 'piip', 'i').call(nil, 0, nil, nil) == 0 && Win32API.new('user32', 'UnhookWinEvent', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('user32', 'WaitMessage', '', 'i').call == 0 && Win32API.new('user32', 'MsgWaitForMultipleObjects', 'ipiii', 'i').call(0, nil, 0, 0, 0) == -1 && Win32API.new('user32', 'InSendMessage', '', 'i').call == 0 && Win32API.new('user32', 'PostThreadMessageA', 'ipii', 'i').call(0, 0, 0, 0) == 0; ok5 = Win32API.new('user32', 'GetThreadDesktop', 'i', 'i').call(0) == 0 && Win32API.new('user32', 'CreateDesktopA', 'pppiip', 'i').call(nil, nil, nil, 0, 0, nil) == 0 && Win32API.new('user32', 'SwitchDesktop', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'EnumDesktopsA', 'ppp', 'i').call(nil, nil, 0) == 0; ok6 = Win32API.new('user32', 'LockWorkStation', '', 'i').call == 0 && Win32API.new('user32', 'ExitWindowsEx', 'ii', 'i').call(0, 0) == 0 && Win32API.new('advapi32', 'InitiateSystemShutdownA', 'ppiii', 'i').call(nil, nil, 0, 0, 0) == 0 && Win32API.new('user32', 'GetGUIResources', 'pi', 'i').call(nil, 0) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('shell32', 'Shell_NotifyIconA', 'ip', 'i').call(0, nil) == 0 && Win32API.new('shell32', 'SHAppBarMessage', 'ip', 'i').call(0, nil) == 0 && Win32API.new('shell32', 'SHGetFileInfoA', 'pipii', 'i').call(nil, 0, nil, 0, 0) == 0 && Win32API.new('shell32', 'SHEmptyRecycleBinA', 'ppi', 'i').call(nil, nil, 0) == 0; ok2 = Win32API.new('shell32', 'SHChangeNotify', 'iipp', 'i').call(0, 0, nil, nil) == 0 && Win32API.new('shell32', 'SHChangeNotifyRegister', 'piiip', 'i').call(nil, 0, 0, 0, 0) == 0 && Win32API.new('shell32', 'SHGetKnownFolderPath', 'pip', 'i').call(nil, 0, nil) == 0 && Win32API.new('shell32', 'SHCreateDirectoryExA', 'ppi', 'i').call(nil, nil, nil) == 0; ok3 = Win32API.new('shell32', 'ILClone', 'p', 'i').call(nil) == 0 && Win32API.new('shell32', 'ILIsEqual', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('shell32', 'ILGetSize', 'p', 'i').call(nil) == 0 && Win32API.new('shell32', 'ILCombine', 'pp', 'i').call(nil, nil) == 0; ok4 = Win32API.new('shell32', 'SetCurrentProcessExplicitAppUserModelID', 'p', 'i').call(nil) == -2147467263 && Win32API.new('kernel32', 'RegisterApplicationRestart', 'pi', 'i').call(nil, 0) == -2147467263 && Win32API.new('kernel32', 'ApplicationRecoveryInProgress', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'RestartDialog', 'pi', 'i').call(nil, 0) == 0; ok5 = Win32API.new('user32', 'GetTaskmanWindow', '', 'i').call == 0 && Win32API.new('user32', 'CascadeWindows', 'piiip', 'i').call(nil, 0, nil, 0, nil) == 0 && Win32API.new('user32', 'TileWindows', 'piiip', 'i').call(nil, 0, nil, 0, nil) == 0 && Win32API.new('user32', 'IsTopLevelWindow', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('dwmapi', 'DwmIsCompositionEnabled', 'p', 'i').call(nil) == -2147467263 && Win32API.new('dwmapi', 'DwmEnableComposition', 'i', 'i').call(1) == -2147467263 && Win32API.new('dwmapi', 'DwmSetWindowAttribute', 'ppii', 'i').call(nil, 0, nil, 0) == -2147467263 && Win32API.new('dwmapi', 'DwmFlush', '', 'i').call == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('version', 'GetFileVersionInfoSizeA', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('version', 'GetFileVersionInfoA', 'piii', 'i').call(nil, 0, 0, nil) == 0 && Win32API.new('version', 'VerQueryValueA', 'pppp', 'i').call(nil, nil, nil, nil) == 0 && Win32API.new('version', 'VerLanguageNameA', 'ipi', 'i').call(0, nil, 0) == 0; ok2 = Win32API.new('msi', 'MsiOpenDatabaseA', 'ppp', 'i').call(nil, nil, nil) == 1603 && Win32API.new('msi', 'MsiDatabaseOpenViewA', 'ppp', 'i').call(nil, nil, nil) == 1603 && Win32API.new('msi', 'MsiCloseHandle', 'i', 'i').call(0) == 1603 && Win32API.new('msi', 'MsiGetPropertyA', 'pppi', 'i').call(nil, nil, nil, nil) == 1603; ok3 = Win32API.new('winmm', 'waveOutOpen', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'waveOutClose', 'i', 'i').call(0) == 2 && Win32API.new('winmm', 'waveOutWrite', 'ppi', 'i').call(nil, nil, 0) == 2 && Win32API.new('winmm', 'waveOutReset', 'i', 'i').call(0) == 2; ok4 = Win32API.new('winmm', 'mixerOpen', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'mixerClose', 'i', 'i').call(0) == 2 && Win32API.new('winmm', 'midiOutOpen', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'midiOutClose', 'i', 'i').call(0) == 2; ok5 = Win32API.new('kernel32', 'DeviceIoControl', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'SetVolumeLabelA', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('kernel32', 'GetVolumeNameForVolumeMountPointA', 'ppi', 'i').call(nil, nil, 0) == 0 && Win32API.new('kernel32', 'DeleteVolumeMountPointA', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('urlmon', 'UrlDownloadToFileA', 'p', 'i').call(nil) == -2147467263 && Win32API.new('urlmon', 'URLDownloadToCacheFileA', 'p', 'i').call(nil) == -2147467263 && Win32API.new('urlmon', 'CoInternetGetSession', 'iip', 'i').call(0, nil, 0) == -2147467263 && Win32API.new('ole32', 'CoCreateGuid', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('dsound', 'DirectSoundCreate', 'ppp', 'i').call(nil, nil, nil) == -2147467263 && Win32API.new('dinput8', 'DirectInput8Create', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ddraw', 'DirectDrawCreate', 'ppp', 'i').call(nil, nil, nil) == -2147467263 && Win32API.new('d3d11', 'D3D11CreateDevice', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('opengl32', 'wglCreateContext', 'p', 'i').call(nil) == 0 && Win32API.new('opengl32', 'wglMakeCurrent', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('opengl32', 'wglDeleteContext', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'ChoosePixelFormat', 'pp', 'i').call(nil, nil) == 0; ok3 = Win32API.new('xinput1_4', 'XInputGetState', 'ip', 'i').call(0, nil) == 1167 && Win32API.new('xinput1_4', 'XInputSetState', 'ip', 'i').call(0, nil) == 1167 && Win32API.new('xinput1_4', 'XInputGetCapabilities', 'iip', 'i').call(0, 0, nil) == 1167 && Win32API.new('xinput1_4', 'XInputGetBatteryInformation', 'iip', 'i').call(0, 0, nil) == 1167; ok4 = Win32API.new('user32', 'GetRawInputData', 'p', 'i').call(nil) == -1 && Win32API.new('user32', 'GetRawInputDeviceList', 'ppp', 'i').call(nil, nil, nil) == -1 && Win32API.new('user32', 'RegisterRawInputDevices', 'pii', 'i').call(nil, 0, 0) == 0 && Win32API.new('user32', 'GetRawInputDeviceInfoA', 'p', 'i').call(nil) == -1; ok5 = Win32API.new('bthprops', 'BluetoothFindFirstDevice', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('bthprops', 'BluetoothFindNextDevice', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('bthprops', 'BluetoothFindFirstRadio', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('bthprops', 'BluetoothEnableDiscovery', 'pi', 'i').call(nil, 1) == 0; ok6 = Win32API.new('kernel32', 'GetSystemFirmwareTable', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'EnumSystemFirmwareTables', 'ipi', 'i').call(0, nil, 0) == 0 && Win32API.new('kernel32', 'GetFirmwareEnvironmentVariableA', 'p', 'i').call(nil) == 0 && Win32API.new('winmm', 'joyGetNumDevs', '', 'i').call == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winspool', 'StartDocPrinterA', 'pip', 'i').call(nil, 1, nil) == 0 && Win32API.new('winspool', 'StartPagePrinter', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'EndPagePrinter', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'EndDocPrinter', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('winspool', 'GetPrinterA', 'pipip', 'i').call(nil, 1, nil, 0, nil) == 0 && Win32API.new('winspool', 'SetPrinterA', 'pipii', 'i').call(nil, 0, nil, 0) == 0 && Win32API.new('winspool', 'AddPrinterA', 'ppp', 'i').call(nil, 1, nil) == 0 && Win32API.new('winspool', 'GetPrinterDriverA', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('winspool', 'DocumentPropertiesA', 'p', 'i').call(nil) == -1 && Win32API.new('winspool', 'AdvancedDocumentPropertiesA', 'p', 'i').call(nil) == -1 && Win32API.new('twain_32', 'DSM_Entry', 'p', 'i').call(nil) == 1 && Win32API.new('twain_32', 'TWAIN_EnumSources', 'p', 'i').call(nil) == 1; ok4 = Win32API.new('winspool', 'EnumJobsA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'GetJobA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'SetJobA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'AddJobA', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('winspool', 'GetDefaultPrinterA', 'pp', 'i').call(nil, nil) == 0 && Win32API.new('winspool', 'SetDefaultPrinterA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'EnumPrinterDriversA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'EnumPrintProcessorsA', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('winspool', 'WritePrinter', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'AbortPrinter', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'DeletePrinter', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'ScheduleJob', 'pi', 'i').call(nil, 0) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winscard', 'SCardEstablishContext', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardListReadersA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardConnectA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardReleaseContext', 'i', 'i').call(0) == -2146435043; ok2 = Win32API.new('winbio', 'WinBioOpenSession', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioIdentify', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioCloseSession', 'i', 'i').call(0) == -2147467263 && Win32API.new('winbio', 'WinBioEnumBiometricUnits', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('wlanapi', 'WlanOpenHandle', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanEnumInterfaces', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanScan', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanCloseHandle', 'p', 'i').call(nil) == 5; ok4 = Win32API.new('wininet', 'FtpOpenFileA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'FtpGetFileA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'FtpPutFileA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'FtpDeleteFileA', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('netapi32', 'DsGetDcNameA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'NetGetDCName', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsEnumerateDomainTrustsA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'NetGetJoinInformation', 'p', 'i').call(nil) == 1355; ok6 = Win32API.new('iphlpapi', 'IcmpCreateFile', '', 'i').call == -1 && Win32API.new('iphlpapi', 'IcmpSendEcho', 'p', 'i').call(nil) == 0 && Win32API.new('iphlpapi', 'GetBestRoute', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'GetBestInterface', 'p', 'i').call(nil) == 87; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('websocket', 'WebSocketCreateClient', 'p', 'i').call(nil) == -2147467263 && Win32API.new('websocket', 'WebSocketCreateServer', 'p', 'i').call(nil) == -2147467263 && Win32API.new('websocket', 'WebSocketSend', 'p', 'i').call(nil) == -2147467263 && Win32API.new('websocket', 'WebSocketClose', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('httpapi', 'HttpInitialize', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpCreateRequestQueue', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpCreateServerSession', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpTerminate', 'p', 'i').call(nil) == 5; ok3 = Win32API.new('sensorsapi', 'SensorManagerGetSensor', 'p', 'i').call(nil) == -2147467263 && Win32API.new('locationapi', 'LocationGetReport', 'p', 'i').call(nil) == -2147467263 && Win32API.new('nfc', 'NfcOpenDevice', 'p', 'i').call(nil) == -2147467263 && Win32API.new('bluetoothapis', 'BluetoothGattOpen', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('kernel32', 'IsWow64Process2', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'QueryFullProcessImageNameA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'ProcessIdToSessionId', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSQueryUserToken', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('advapi32', 'CreateProcessAsUserA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'LogonUserA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'CreateProcessAsUserW', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'LogonUserW', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('websocket', 'WebSocketReceive', 'p', 'i').call(nil) == -2147467263 && Win32API.new('httpapi', 'HttpReceiveHttpRequest', 'p', 'i').call(nil) == 5 && Win32API.new('sensorsapi', 'SensorGetData', 'p', 'i').call(nil) == -2147467263 && Win32API.new('kernel32', 'QueryFullProcessImageNameW', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('ole32', 'CoGetClassObject', 'p', 'i').call(nil) == -2147221164 && Win32API.new('ole32', 'CLSIDFromProgID', 'p', 'i').call(nil) == -2147221164 && Win32API.new('ole32', 'ProgIDFromCLSID', 'p', 'i').call(nil) == -2147221164 && Win32API.new('ole32', 'OleRun', 'p', 'i').call(nil) == -2147221164; ok2 = Win32API.new('ole32', 'StgCreateDocfile', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'StgOpenStorage', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'CreateStreamOnHGlobal', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'GetHGlobalFromStream', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('ole32', 'CoMarshalInterface', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'CoUnmarshalInterface', 'p', 'i').call(nil) == -2147467263 && Win32API.new('oleaut32', 'DispCallFunc', 'p', 'i').call(nil) == -2147467263 && Win32API.new('oleaut32', 'CreateDispTypeInfo', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('oleaut32', 'LoadTypeLib', 'p', 'i').call(nil) == -2147312566 && Win32API.new('oleaut32', 'RegisterTypeLib', 'p', 'i').call(nil) == -2147312566 && Win32API.new('oleaut32', 'QueryPathOfRegTypeLib', 'p', 'i').call(nil) == -2147312566 && Win32API.new('oleaut32', 'LoadTypeLibEx', 'p', 'i').call(nil) == -2147312566; ok5 = Win32API.new('oleaut32', 'SysAllocString', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'SysFreeString', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'VariantInit', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'VariantClear', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('oleaut32', 'SafeArrayCreate', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'SafeArrayDestroy', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'SafeArrayGetUBound', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'SafeArrayGetLBound', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('mpr', 'WNetAddConnection2A', 'p', 'i').call(nil) == 1222 && Win32API.new('mpr', 'WNetGetConnectionA', 'p', 'i').call(nil) == 1222 && Win32API.new('mpr', 'WNetOpenEnumA', 'p', 'i').call(nil) == 1222 && Win32API.new('mpr', 'WNetEnumResourceA', 'p', 'i').call(nil) == 1222; ok2 = Win32API.new('mpr', 'WNetGetUserA', 'p', 'i').call(nil) == 2250 && Win32API.new('mpr', 'WNetAddConnection2W', 'p', 'i').call(nil) == 1222 && Win32API.new('mpr', 'WNetGetConnectionW', 'p', 'i').call(nil) == 1222 && Win32API.new('mpr', 'WNetOpenEnumW', 'p', 'i').call(nil) == 1222; ok3 = Win32API.new('netapi32', 'NetUseAdd', 'p', 'i').call(nil) == 53 && Win32API.new('netapi32', 'NetUseDel', 'p', 'i').call(nil) == 53 && Win32API.new('netapi32', 'NetUseEnum', 'p', 'i').call(nil) == 5 && Win32API.new('netapi32', 'NetConnectionEnum', 'p', 'i').call(nil) == 53; ok4 = Win32API.new('ole32', 'CoLockObjectExternal', 'p', 'i').call(nil) == -2147221164 && Win32API.new('ole32', 'OleLockRunning', 'p', 'i').call(nil) == -2147221164 && Win32API.new('ole32', 'CLSIDFromProgIDEx', 'p', 'i').call(nil) == -2147221164 && Win32API.new('ole32', 'CoReleaseMarshalData', 'p', 'i').call(nil) == -2147467263; ok5 = Win32API.new('oleaut32', 'SysAllocStringLen', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'VariantCopy', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'SafeArrayCreateVector', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'UnRegisterTypeLib', 'p', 'i').call(nil) == -2147312566; ok6 = Win32API.new('ole32', 'StgCreateStorageEx', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'StgOpenStorageEx', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mpr', 'WNetEnumResourceW', 'p', 'i').call(nil) == 1222 && Win32API.new('mpr', 'WNetGetUserW', 'p', 'i').call(nil) == 2250; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('ntdll', 'RtlGetVersion', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'VerifyVersionInfoA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'IsWindows10OrGreater', '', 'i').call == 0; ok2 = Win32API.new('kernel32', 'GetLogicalProcessorInformation', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetNumaHighestNodeNumber', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetPhysicallyInstalledSystemMemory', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'SetTimeZoneInformation', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('wininet', 'InternetOpenUrlA', 'p', 'i').call(nil) == 0 && Win32API.new('iphlpapi', 'GetIfTable', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'GetIpAddrTable', 'p', 'i').call(nil) == 87 && Win32API.new('ws2_32', 'WSAGetLastError', '', 'i').call == 10093; ok4 = Win32API.new('ws2_32', 'inet_addr', 'p', 'i').call(nil) == -1 && Win32API.new('ws2_32', 'inet_ntoa', 'i', 'i').call(0) == 0 && Win32API.new('ws2_32', 'htons', 'i', 'i').call(0x1234) == 0x3412 && Win32API.new('ws2_32', 'ntohs', 'i', 'i').call(0x3412) == 0x1234 && Win32API.new('ws2_32', 'htonl', 'i', 'i').call(0x01020304) == 0x04030201 && Win32API.new('ws2_32', 'ntohl', 'i', 'i').call(0x04030201) == 0x01020304; ok5 = Win32API.new('winmm', 'waveOutGetNumDevs', '', 'i').call == 0 && Win32API.new('winmm', 'midiOutGetNumDevs', '', 'i').call == 0 && Win32API.new('winmm', 'auxGetNumDevs', '', 'i').call == 0 && Win32API.new('winmm', 'mixerGetNumDevs', '', 'i').call == 0 && Win32API.new('user32', 'MessageBeep', 'i', 'i').call(0) == 0; ok6 = Win32API.new('gdi32', 'CreateBitmap', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'LoadBitmapA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetFileInformationByHandle', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'SetStdHandle', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'WriteConsoleA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'ReadConsoleA', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('advapi32', 'RtlGenRandom', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'SystemFunction036', 'p', 'i').call(nil) == 0 && Win32API.new('rpcrt4', 'RpcUuidCreate', 'p', 'i').call(nil) == 1739; ok2 = Win32API.new('kernel32', 'PowerCreateRequest', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'SetThreadExecutionState', 'i', 'i').call(0) == 0; ok3 = Win32API.new('user32', 'EnumDisplayDevicesA', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'EnumDisplaySettingsA', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'MonitorFromWindow', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'GetMonitorInfoA', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'EnumDisplayMonitors', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'ChangeDisplaySettingsA', 'p', 'i').call(nil) == -1; ok4 = Win32API.new('user32', 'SetWindowCompositionAttribute', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'GetWindowCompositionAttribute', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'RegisterHotKey', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'UnregisterHotKey', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'SendInput', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'keybd_event', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'mouse_event', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('xinput1_4', 'XInputEnable', 'i', 'i').call(1) == 0 && Win32API.new('d3d9', 'Direct3DCreate9', 'i', 'i').call(0) == 0 && Win32API.new('d3d11', 'D3D11CreateDeviceAndSwapChain', 'p', 'i').call(nil) == -2147467263 && Win32API.new('opengl32', 'wglGetProcAddress', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('netapi32', 'NetUserGetInfo', 'p', 'i').call(nil) == 53 && Win32API.new('netapi32', 'NetGroupEnum', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpAddUrl', 'p', 'i').call(nil) == 5; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('ole32', 'CoRegisterClassObject', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'CoRevokeClassObject', 'i', 'i').call(0) == -2147467263 && Win32API.new('ole32', 'StgIsStorageFile', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'OleCreate', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'OleLoad', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('oleaut32', 'LoadRegTypeLib', 'p', 'i').call(nil) == -2147312566 && Win32API.new('oleaut32', 'CreateTypeLib', 'p', 'i').call(nil) == -2147312566 && Win32API.new('oleaut32', 'CreateTypeLib2', 'p', 'i').call(nil) == -2147312566; ok3 = Win32API.new('oleaut32', 'SysStringLen', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'SysStringByteLen', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'VariantChangeType', 'p', 'i').call(nil) == 0 && Win32API.new('oleaut32', 'SafeArrayAccessData', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('advapi32', 'LogonUserExA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'QueryProcessCycleTime', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetProcessId', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('winmm', 'joyGetDevCapsA', 'p', 'i').call(nil) == 0 && Win32API.new('winmm', 'midiInGetNumDevs', '', 'i').call == 0; ok6 = Win32API.new('kernel32', 'ExitThread', 'i', 'i').call(0) == 0 && Win32API.new('ole32', 'CoRegisterMessageFilter', 'p', 'i').call(nil) == -2147467263 && Win32API.new('oleaut32', 'RegisterTypeLibForUser', 'p', 'i').call(nil) == -2147312566; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('advapi32', 'CryptGenKey', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'CryptVerifySignatureA', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CryptAcquireCertificatePrivateKey', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('bcrypt', 'BCryptEncrypt', 'p', 'i').call(nil) == -1073741823 && Win32API.new('bcrypt', 'BCryptDecrypt', 'p', 'i').call(nil) == -1073741823 && Win32API.new('bcrypt', 'BCryptGenerateSymmetricKey', 'p', 'i').call(nil) == -1073741823 && Win32API.new('ncrypt', 'NCryptCreatePersistedKey', 'p', 'i').call(nil) == -1073741823 && Win32API.new('ncrypt', 'NCryptSignHash', 'p', 'i').call(nil) == -1073741823; ok3 = Win32API.new('crypt32', 'CertCreateCertificateContext', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CertGetNameStringA', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CryptStringToBinaryA', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CryptBinaryToStringA', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('wininet', 'InternetWriteFile', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'HttpQueryInfoA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetSetOptionA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetCrackUrlA', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('winhttp', 'WinHttpQueryHeaders', 'p', 'i').call(nil) == 0 && Win32API.new('winhttp', 'WinHttpSetOption', 'p', 'i').call(nil) == 0 && Win32API.new('winhttp', 'WinHttpCrackUrl', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('ws2_32', 'WSAAsyncSelect', 'p', 'i').call(nil) == -1 && Win32API.new('ws2_32', 'WSACreateEvent', '', 'i').call == 0 && Win32API.new('ws2_32', 'gethostbyname', 'p', 'i').call(nil) == 0 && Win32API.new('ws2_32', 'gethostname', 'p', 'i').call(nil) == -1; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('dnsapi', 'DnsQueryEx', 'p', 'i').call(nil) == 9002 && Win32API.new('dnsapi', 'DnsRecordListFree', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('iphlpapi', 'GetTcpTable', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'GetExtendedUdpTable', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'CreateIpForwardEntry', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'FlushIpNetTable', 'p', 'i').call(nil) == 87; ok3 = Win32API.new('wlanapi', 'WlanGetProfile', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanSetProfile', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanRegisterNotification', 'p', 'i').call(nil) == 5; ok4 = Win32API.new('bthprops', 'BluetoothGetDeviceInfo', 'p', 'i').call(nil) == 0 && Win32API.new('bthprops', 'BluetoothRemoveDevice', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('setupapi', 'SetupDiEnumDeviceInfo', 'p', 'i').call(nil) == 0 && Win32API.new('setupapi', 'SetupDiGetDeviceInterfaceDetailA', 'p', 'i').call(nil) == 0 && Win32API.new('cfgmgr32', 'CM_Get_Device_IDA', 'p', 'i').call(nil) == 19; ok6 = Win32API.new('hid', 'HidD_GetAttributes', 'p', 'i').call(nil) == 0 && Win32API.new('hid', 'HidD_GetProductString', 'p', 'i').call(nil) == 0 && Win32API.new('winusb', 'WinUsb_Initialize', 'p', 'i').call(nil) == 0 && Win32API.new('winusb', 'WinUsb_ReadPipe', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('advapi32', 'RegEnumKeyExA', 'p', 'i').call(nil) == 259 && Win32API.new('advapi32', 'RegEnumValueA', 'p', 'i').call(nil) == 259 && Win32API.new('advapi32', 'RegQueryInfoKeyA', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'RegConnectRegistryA', 'p', 'i').call(nil) == 5; ok2 = Win32API.new('advapi32', 'OpenSCManagerA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'OpenServiceA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'StartServiceA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'EnumServicesStatusA', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('kernel32', 'CreateNamedPipeA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'ConnectNamedPipe', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'CreateMailslotA', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('kernel32', 'CreateJobObjectA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'CreateIoCompletionPort', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetQueuedCompletionStatus', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('kernel32', 'CreateTimerQueue', '', 'i').call == 0 && Win32API.new('kernel32', 'CreateWaitableTimerA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'QueueUserWorkItem', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('kernel32', 'InitializeCriticalSection', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'TryEnterCriticalSection', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'TlsAlloc', '', 'i').call == -1 && Win32API.new('kernel32', 'TlsGetValue', 'i', 'i').call(0) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('kernel32', 'CreateRemoteThread', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'WriteProcessMemory', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'DebugActiveProcess', 'i', 'i').call(0) == 0 && Win32API.new('kernel32', 'SetUnhandledExceptionFilter', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('kernel32', 'HeapWalk', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'HeapValidate', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetProcessHeaps', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'SetErrorMode', 'i', 'i').call(0) == 0; ok3 = Win32API.new('kernel32', 'CancelIo', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetOverlappedResult', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'LockFileEx', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('kernel32', 'GetFinalPathNameByHandleA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetBinaryTypeA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'CreateHardLinkA', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'CopyFileExA', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('kernel32', 'GetCompressedFileSizeA', 'p', 'i').call(nil) == -1 && Win32API.new('kernel32', 'FindFirstFileExA', 'p', 'i').call(nil) == -1 && Win32API.new('kernel32', 'FindFirstStreamW', 'p', 'i').call(nil) == -1; ok6 = Win32API.new('kernel32', 'GetSystemTimeAdjustment', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetSystemTimePreciseAsFileTime', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'QueryInterruptTime', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('advapi32', 'OpenEventLogA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'ReadEventLogA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'ReportEventA', 'p', 'i').call(nil) == 0 && Win32API.new('advapi32', 'ClearEventLogA', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('mapi32', 'MAPILogon', 'p', 'i').call(nil) == 2 && Win32API.new('mapi32', 'MAPISendMail', 'p', 'i').call(nil) == 2 && Win32API.new('mapi32', 'MAPIResolveName', 'p', 'i').call(nil) == 2; ok3 = Win32API.new('odbc32', 'SQLAllocHandle', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLConnectA', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLExecDirectA', 'p', 'i').call(nil) == -1; ok4 = Win32API.new('avicap32', 'capCreateCaptureWindowA', 'p', 'i').call(nil) == 0 && Win32API.new('avifil32', 'AVIFileOpenA', 'p', 'i').call(nil) == 0 && Win32API.new('avifil32', 'AVIStreamOpenFromFileA', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('mfplat', 'MFStartup', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateMediaSession', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateSourceReaderFromURL', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mmdevapi', 'ActivateAudioInterfaceAsync', 'p', 'i').call(nil) == -2147467263; ok6 = Win32API.new('wintrust', 'WinVerifyTrust', 'p', 'i').call(nil) == -2146762496 && Win32API.new('wintrust', 'CryptCATAdminAcquireContext', 'p', 'i').call(nil) == 0 && Win32API.new('cryptui', 'CryptUIDlgViewCertificateA', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('advapi32', 'LsaQueryInformationPolicy', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'LsaClose', 'p', 'i').call(nil) == -1073741823 && Win32API.new('samlib', 'SamCloseHandle', 'p', 'i').call(nil) == -1073741823; ok2 = Win32API.new('pdh', 'PdhOpenQueryA', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhAddCounterA', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhCollectQueryData', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhCloseQuery', 'p', 'i').call(nil) == -1073738824; ok3 = Win32API.new('advapi32', 'EventRegister', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'EventWrite', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'StartTraceA', 'p', 'i').call(nil) == 5; ok4 = Win32API.new('fwpuclnt', 'FwpmEngineOpen0', 'p', 'i').call(nil) == 5 && Win32API.new('fwpuclnt', 'FwpmFilterAdd0', 'p', 'i').call(nil) == 5; ok5 = Win32API.new('wmiprov', 'WmiOpenBlock', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('tapi32', 'lineMakeCallA', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineMakeCallW', 'p', 'i').call(nil) == -2147483576; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('xaudio2_9', 'XAudio2Create', 'p', 'i').call(nil) == -2147467263 && Win32API.new('d2d1', 'D2D1CreateFactory', 'p', 'i').call(nil) == -2147467263 && Win32API.new('dwrite', 'DWriteCreateFactory', 'p', 'i').call(nil) == -2147467263 && Win32API.new('d3d12', 'D3D12CreateDevice', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('vulkan-1', 'vkCreateInstance', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkEnumerateInstanceVersion', 'p', 'i').call(nil) == -3; ok3 = Win32API.new('gdiplus', 'GdiplusStartup', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipCreateBitmapFromFile', 'p', 'i').call(nil) == 1; ok4 = Win32API.new('qwave', 'QOSCreateHandle', 'p', 'i').call(nil) == 0 && Win32API.new('magnification', 'MagInitialize', 'p', 'i').call(nil) == 0 && Win32API.new('uiautomationcore', 'UiaClientsAreListening', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('rstrtmgr', 'RmStartSession', 'p', 'i').call(nil) == 5 && Win32API.new('rstrtmgr', 'RmRegisterResources', 'p', 'i').call(nil) == 5 && Win32API.new('rstrtmgr', 'RmShutdown', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('ktmw32', 'CreateTransaction', 'p', 'i').call(nil) == -1 && Win32API.new('ktmw32', 'CommitTransaction', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'CreateThreadpool', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'CreateFiber', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'OpenThreadWaitChainSession', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('x3daudio1_7', 'X3DAudioInitialize', 'p', 'i').call(nil) == 0 && Win32API.new('xapofx1_5', 'CreateFX', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('mfplat', 'MFCreateMediaEngine', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateAttributes', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateSample', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('wwanapi', 'WwanOpenHandle', 'p', 'i').call(nil) == 5 && Win32API.new('wwanapi', 'WwanEnumerateInterfaces', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanSetInterface', 'p', 'i').call(nil) == 5; ok4 = Win32API.new('bluetoothapis', 'BluetoothGATTGetServices', 'p', 'i').call(nil) == 87 && Win32API.new('bluetoothapis', 'BluetoothGATTGetCharacteristics', 'p', 'i').call(nil) == 87; ok5 = Win32API.new('hid', 'HidD_GetSerialNumberString', 'p', 'i').call(nil) == 0 && Win32API.new('hid', 'HidP_GetCaps', 'p', 'i').call(nil) == 0 && Win32API.new('winusb', 'WinUsb_ControlTransfer', 'p', 'i').call(nil) == 0 && Win32API.new('setupapi', 'SetupDiEnumDeviceInterfaces', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('cfgmgr32', 'CM_Get_Parent', 'p', 'i').call(nil) == 19 && Win32API.new('cfgmgr32', 'CM_Get_Child', 'p', 'i').call(nil) == 19 && Win32API.new('cfgmgr32', 'CM_Get_Sibling', 'p', 'i').call(nil) == 19; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('ws2_32', 'freeaddrinfo', 'p', 'i').call(nil) == 0 && Win32API.new('ws2_32', 'getnameinfo', 'p', 'i').call(nil) == 11001; ok2 = Win32API.new('ws2_32', 'WSAPoll', 'p', 'i').call(nil) == -1 && Win32API.new('ws2_32', 'WSARecvFrom', 'p', 'i').call(nil) == -1 && Win32API.new('ws2_32', 'WSASendTo', 'p', 'i').call(nil) == -1; ok3 = Win32API.new('iphlpapi', 'NotifyAddrChange', 'p', 'i').call(nil) == 0 && Win32API.new('netapi32', 'Netbios', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('rpcrt4', 'RpcServerListen', 'p', 'i').call(nil) == 1722 && Win32API.new('rpcrt4', 'RpcBindingFromStringBindingA', 'p', 'i').call(nil) == 1722 && Win32API.new('rpcrt4', 'RpcMgmtStopServerListening', 'p', 'i').call(nil) == 1722; ok5 = Win32API.new('ole32', 'CoInitializeSecurity', 'p', 'i').call(nil) == -2147467263 && Win32API.new('ole32', 'CoQueryProxyBlanket', 'p', 'i').call(nil) == -2147467263; ok6 = Win32API.new('ws2_32', 'WSANSPIoctl', 'p', 'i').call(nil) == 10093 && Win32API.new('iphlpapi', 'GetInterfaceInfo', 'p', 'i').call(nil) == 87; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('wtsapi32', 'WTSFreeMemory', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSOpenServerA', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSCloseServer', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('setupapi', 'SetupDiCallClassInstaller', 'p', 'i').call(nil) == 0 && Win32API.new('setupapi', 'SetupDiGetDeviceRegistryPropertyA', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('cfgmgr32', 'CM_Get_Device_ID_ListA', 'p', 'i').call(nil) == 19 && Win32API.new('cfgmgr32', 'CM_Reenumerate_DevNode', 'p', 'i').call(nil) == 19 && Win32API.new('cfgmgr32', 'CM_Disable_DevNode', 'p', 'i').call(nil) == 19; ok4 = Win32API.new('crypt32', 'CryptProtectData', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CryptUnprotectData', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CryptHashMessage', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('wininet', 'InternetGetConnectedState', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetCheckConnectionA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetHangUp', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('wininet', 'InternetAttemptConnect', 'p', 'i').call(nil) == 12029; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('wininet', 'HttpEndRequestA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'HttpAddRequestHeadersA', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('dnsapi', 'DnsQueryConfig', 'p', 'i').call(nil) == 87 && Win32API.new('dnsapi', 'DnsValidateNameA', 'p', 'i').call(nil) == 87 && Win32API.new('dnsapi', 'DnsModifyRecordsInSetA', 'p', 'i').call(nil) == 87; ok3 = Win32API.new('iphlpapi', 'GetTcpStatistics', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'GetUdpStatistics', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'SetTcpEntry', 'p', 'i').call(nil) == 87; ok4 = Win32API.new('wlanapi', 'WlanAllocateMemory', 'p', 'i').call(nil) == 0 && Win32API.new('wlanapi', 'WlanFreeMemory', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('wlanapi', 'WlanGetNetworkBssList', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanExtractPsdIEDataList', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('bthprops', 'BluetoothGetRadioInfo', 'p', 'i').call(nil) == 87 && Win32API.new('bthprops', 'BluetoothSdpEnumAttributes', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('hid', 'HidD_GetPreparsedData', 'p', 'i').call(nil) == 0 && Win32API.new('hid', 'HidD_FreePreparsedData', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('hid', 'HidP_GetValueCaps', 'p', 'i').call(nil) == -1073741823 && Win32API.new('hid', 'HidP_GetButtonCaps', 'p', 'i').call(nil) == -1073741823; ok3 = Win32API.new('winusb', 'WinUsb_GetDescriptor', 'p', 'i').call(nil) == 0 && Win32API.new('winusb', 'WinUsb_GetCurrentAlternateSetting', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('setupapi', 'SetupDiGetDeviceInstallParamsA', 'p', 'i').call(nil) == 0 && Win32API.new('setupapi', 'SetupDiSetDeviceInstallParamsA', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('cfgmgr32', 'CM_Query_And_Remove_SubTreeA', 'p', 'i').call(nil) == 19 && Win32API.new('cfgmgr32', 'CM_Get_DevNode_Registry_PropertyA', 'p', 'i').call(nil) == 19; ok6 = Win32API.new('wtsapi32', 'WTSConnectSessionA', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSConnectSessionW', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winscard', 'SCardBeginTransaction', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardEndTransaction', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardCancel', 'p', 'i').call(nil) == -2146435043; ok2 = Win32API.new('winbio', 'WinBioLocateSensor', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioGetProperty', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioFree', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('wininet', 'FtpFindFirstFileA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'FtpCommandA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetFindNextFileA', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('ntdsapi', 'DsBindA', 'p', 'i').call(nil) == 1355 && Win32API.new('ntdsapi', 'DsUnbindA', 'p', 'i').call(nil) == 1355 && Win32API.new('ntdsapi', 'DsCrackNamesA', 'p', 'i').call(nil) == 1355; ok5 = Win32API.new('iphlpapi', 'IcmpParseReplies', 'p', 'i').call(nil) == 0 && Win32API.new('iphlpapi', 'Icmp6ParseReplies', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('websocket', 'WebSocketGetAction', 'p', 'i').call(nil) == -2147467263 && Win32API.new('websocket', 'WebSocketCompleteAction', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('httpapi', 'HttpCreateHttpHandle', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpWaitForDemandStart', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpCloseRequestQueue', 'p', 'i').call(nil) == 5; ok2 = Win32API.new('rstrtmgr', 'RmGetList', 'p', 'i').call(nil) == 5 && Win32API.new('rstrtmgr', 'RmRestart', 'p', 'i').call(nil) == 5 && Win32API.new('rstrtmgr', 'RmCancelCurrentTask', 'p', 'i').call(nil) == 5; ok3 = Win32API.new('ktmw32', 'CreateEnlistment', 'p', 'i').call(nil) == 0 && Win32API.new('ktmw32', 'CreateResourceManager', 'p', 'i').call(nil) == 0 && Win32API.new('ktmw32', 'RecoverResourceManager', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('xaudio2_9', 'XAudio2CreateWithVersionInfo', 'p', 'i').call(nil) == -2147467263 && Win32API.new('xaudio2_9', 'MFCreateTranscodeProfile', 'p', 'i').call(nil) == -2147467263; ok5 = Win32API.new('vulkan-1', 'vkDestroyInstance', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkCreateDevice', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkEnumeratePhysicalDevices', 'p', 'i').call(nil) == -3; ok6 = Win32API.new('gdiplus', 'GdipDrawImage', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipCreateFromHDC', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipDeleteGraphics', 'p', 'i').call(nil) == 1; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('qwave', 'QOSStartTrackingClient', 'p', 'i').call(nil) == 0 && Win32API.new('qwave', 'QOSStopTrackingClient', 'p', 'i').call(nil) == 0 && Win32API.new('qwave', 'QOSNotifyFlow', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('magnification', 'MagSetWindowTransform', 'p', 'i').call(nil) == 0 && Win32API.new('magnification', 'MagGetWindowTransform', 'p', 'i').call(nil) == 0 && Win32API.new('magnification', 'MagShowSystemCursor', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('uiautomationcore', 'UiaReturnRawElementProvider', 'p', 'i').call(nil) == 0 && Win32API.new('uiautomationcore', 'UiaHostProviderFromHwnd', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('advapi32', 'EventActivityIdControl', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'EventUnregister', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'EventEnabled', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('fwpuclnt', 'FwpmEngineClose0', 'p', 'i').call(nil) == 5 && Win32API.new('fwpuclnt', 'FwpmSubLayerAdd0', 'p', 'i').call(nil) == 5 && Win32API.new('fwpuclnt', 'FwpmProviderAdd0', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('tapi32', 'lineNegotiateAPIVersion', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineAnswer', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineGetDevCapsA', 'p', 'i').call(nil) == -2147483576; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('pdh', 'PdhExpandCounterPathA', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhGetFormattedCounterValue', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhValidatePathA', 'p', 'i').call(nil) == -1073738824; ok2 = Win32API.new('advapi32', 'LsaFreeMemory', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'LsaEnumerateAccounts', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'SamCreateUserInDomain', 'p', 'i').call(nil) == -1073741823; ok3 = Win32API.new('mapi32', 'MAPISendDocuments', 'p', 'i').call(nil) == 2 && Win32API.new('mapi32', 'MAPIAddress', 'p', 'i').call(nil) == 2 && Win32API.new('mapi32', 'MAPIReadMail', 'p', 'i').call(nil) == 2; ok4 = Win32API.new('odbc32', 'SQLAllocEnv', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLAllocConnect', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLFetch', 'p', 'i').call(nil) == -1; ok5 = Win32API.new('avifil32', 'AVIFileCreateStreamA', 'p', 'i').call(nil) == 0 && Win32API.new('avifil32', 'AVIStreamWrite', 'p', 'i').call(nil) == 0 && Win32API.new('avifil32', 'AVISaveA', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('mfplat', 'MFEnumDeviceSources', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateAggregateSource', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreatePMPMediaSession', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('dnsapi', 'DnsRecordCompare', 'p', 'i').call(nil) == 0 && Win32API.new('dnsapi', 'DnsNameCompareA', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('iphlpapi', 'GetIpInterfaceTable', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'GetIpForwardTable2', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'CreateIpForwardEntry2', 'p', 'i').call(nil) == 87; ok3 = Win32API.new('wlanapi', 'WlanGetProfileList', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanReasonCodeToString', 'p', 'i').call(nil) == 5; ok4 = Win32API.new('bthprops', 'BluetoothSelectDevices', 'p', 'i').call(nil) == 0 && Win32API.new('bthprops', 'BluetoothAuthenticateDeviceEx', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('hid', 'HidD_GetInputReport', 'p', 'i').call(nil) == 0 && Win32API.new('hid', 'HidP_GetUsages', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('winusb', 'WinUsb_FlushPipe', 'p', 'i').call(nil) == 0 && Win32API.new('winusb', 'WinUsb_GetPipePolicy', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winspool', 'GetPrinterDataA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'SetPrinterDataA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'EnumPrinterDataA', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('wtsapi32', 'WTSQueryUserConfigA', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSSetUserConfigA', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSEnumerateServersA', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('setupapi', 'SetupDiEnumDriverInfoA', 'p', 'i').call(nil) == 0 && Win32API.new('setupapi', 'SetupDiGetDriverInfoDetailA', 'p', 'i').call(nil) == 0 && Win32API.new('setupapi', 'SetupDiBuildDriverInfoList', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('cfgmgr32', 'CM_Open_Class_KeyA', 'p', 'i').call(nil) == 19 && Win32API.new('cfgmgr32', 'CM_Get_Class_NameA', 'p', 'i').call(nil) == 19; ok5 = Win32API.new('crypt32', 'CryptMsgOpenToEncode', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CryptMsgClose', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CertDuplicateCertificateContext', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('wininet', 'InternetGetCookieA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetSetCookieA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetGetLastResponseInfoA', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winscard', 'SCardIntroduceReaderGroupA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardListReaderGroupsA', 'p', 'i').call(nil) == -2146435043; ok2 = Win32API.new('winbio', 'WinBioEnumServiceProviders', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioOpenFramework', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('wininet', 'FtpGetCurrentDirectoryA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'FtpSetCurrentDirectoryA', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('netapi32', 'DsRoleGetPrimaryDomainInformation', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'NetGetAnyDCName', 'p', 'i').call(nil) == 1355; ok5 = Win32API.new('iphlpapi', 'IcmpSendEcho2Ex', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('websocket', 'WebSocketCreateBuffer', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('httpapi', 'HttpSetRequestQueueProperty', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpSetServerSessionProperty', 'p', 'i').call(nil) == 5; ok2 = Win32API.new('rstrtmgr', 'RmJoinSession', 'p', 'i').call(nil) == 5 && Win32API.new('rstrtmgr', 'RmGetFilterList', 'p', 'i').call(nil) == 5; ok3 = Win32API.new('ktmw32', 'CreateTransactionManager', 'p', 'i').call(nil) == 0 && Win32API.new('ktmw32', 'OpenTransactionManager', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('mfplat', 'MFCreateFile', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateTempFile', 'p', 'i').call(nil) == -2147467263; ok5 = Win32API.new('vulkan-1', 'vkGetDeviceQueue', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkCreateCommandPool', 'p', 'i').call(nil) == -3; ok6 = Win32API.new('gdiplus', 'GdipLoadImageFromStream', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipCloneImage', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipDisposeImage', 'p', 'i').call(nil) == 1; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('qwave', 'QOSEnumerateFlows', 'p', 'i').call(nil) == 0 && Win32API.new('qwave', 'QOSQueryFlow', 'p', 'i').call(nil) == 0 && Win32API.new('qwave', 'QOSCancel', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('magnification', 'MagSetColorEffect', 'p', 'i').call(nil) == 0 && Win32API.new('magnification', 'MagGetColorEffect', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('uiautomationcore', 'UiaAddEvent', 'p', 'i').call(nil) == -2147467263 && Win32API.new('uiautomationcore', 'UiaRaiseAutomationEvent', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('advapi32', 'EnableTraceEx2', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'QueryTraceA', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'StopTraceA', 'p', 'i').call(nil) == 5; ok5 = Win32API.new('fwpuclnt', 'FwpmFilterEnum0', 'p', 'i').call(nil) == 5 && Win32API.new('fwpuclnt', 'FwpmFilterGetById0', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('tapi32', 'lineDialA', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineHold', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineBlindTransferA', 'p', 'i').call(nil) == -2147483576; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('pdh', 'PdhEnumObjectsW', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhEnumObjectItemsA', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhGetCounterInfoA', 'p', 'i').call(nil) == -1073738824; ok2 = Win32API.new('advapi32', 'LsaEnumeratePrivileges', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'SamGetMembersInGroup', 'p', 'i').call(nil) == -1073741823; ok3 = Win32API.new('mapi32', 'MAPIFindNext', 'p', 'i').call(nil) == 2; ok4 = Win32API.new('odbc32', 'SQLTablesA', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLColumnsA', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLPrimaryKeysA', 'p', 'i').call(nil) == -1; ok5 = Win32API.new('avifil32', 'AVIStreamInfoA', 'p', 'i').call(nil) == -2147467263 && Win32API.new('avifil32', 'AVIStreamLength', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('mfplat', 'MFCreateTopology', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateTopologyNode', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winspool', 'EnumFormsA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'GetFormA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'AddFormA', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('wtsapi32', 'WTSWaitSystemEvent', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('setupapi', 'SetupDiCreateDeviceInfoA', 'p', 'i').call(nil) == 0 && Win32API.new('setupapi', 'SetupDiOpenDeviceInfoA', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('cfgmgr32', 'CM_Create_DevNodeA', 'p', 'i').call(nil) == 19 && Win32API.new('cfgmgr32', 'CM_Uninstall_DevNode', 'p', 'i').call(nil) == 19; ok5 = Win32API.new('crypt32', 'CertAddCertificateContextToStore', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CertEnumCRLsInStore', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('wininet', 'FindFirstUrlCacheEntryA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'FindNextUrlCacheEntryA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'DeleteUrlCacheEntryA', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('dnsapi', 'DnsWriteQuestionToBufferA', 'p', 'i').call(nil) == 0 && Win32API.new('dnsapi', 'DnsExtractRecordsFromMessageA', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('iphlpapi', 'GetUnicastIpAddressEntry', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'CreateUnicastIpAddressEntry', 'p', 'i').call(nil) == 87; ok3 = Win32API.new('wlanapi', 'WlanIhvControl', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanDeviceServiceCommand', 'p', 'i').call(nil) == 5; ok4 = Win32API.new('bthprops', 'BluetoothFindDeviceClose', 'p', 'i').call(nil) == 0 && Win32API.new('bthprops', 'BluetoothFindRadioClose', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('hid', 'HidP_SetUsages', 'p', 'i').call(nil) == -1073741823 && Win32API.new('hid', 'HidP_GetUsageValue', 'p', 'i').call(nil) == -1073741823; ok6 = Win32API.new('winusb', 'WinUsb_QueryPipe', 'p', 'i').call(nil) == 0 && Win32API.new('winusb', 'WinUsb_QueryPipeEx', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winscard', 'SCardIntroduceReaderA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardForgetReaderA', 'p', 'i').call(nil) == -2146435043; ok2 = Win32API.new('winbio', 'WinBioAsyncOpenFramework', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioRegisterEventMonitor', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('wininet', 'FtpRenameFileA', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'FtpRenameFileW', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('netapi32', 'DsGetSiteNameA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsValidateSubnetNameA', 'p', 'i').call(nil) == 1355; ok5 = Win32API.new('iphlpapi', 'GetNetworkConnectivityHint', 'p', 'i').call(nil) == 87; ok6 = Win32API.new('websocket', 'WebSocketBeginServerHandshake', 'p', 'i').call(nil) == -2147467263 && Win32API.new('websocket', 'WebSocketEndServerHandshake', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('httpapi', 'HttpFlushResponseCache', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpCancelHttpRequest', 'p', 'i').call(nil) == 5; ok2 = Win32API.new('ktmw32', 'OpenEnlistment', 'p', 'i').call(nil) == 0 && Win32API.new('ktmw32', 'SetEnlistmentRecoveryInformation', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('vulkan-1', 'vkCreateSwapchainKHR', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkAcquireNextImageKHR', 'p', 'i').call(nil) == -3; ok4 = Win32API.new('mfplat', 'MFCreateAudioRenderer', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateVideoRenderer', 'p', 'i').call(nil) == -2147467263; ok5 = Win32API.new('gdiplus', 'GdipCreatePath', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipDeletePath', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipAddPathLine', 'p', 'i').call(nil) == 1; ok6 = Win32API.new('magnification', 'MagSetWindowFilterList', 'p', 'i').call(nil) == 0 && Win32API.new('magnification', 'MagGetWindowFilterList', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('pdh', 'PdhGetDllVersion', 'p', 'i').call(nil) == -1073738824; ok2 = Win32API.new('advapi32', 'LsaQueryTrustedDomainInfo', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'SamQueryInformationDomain', 'p', 'i').call(nil) == -1073741823; ok3 = Win32API.new('mapi32', 'MAPIOpenFormMgr', 'p', 'i').call(nil) == 2; ok4 = Win32API.new('advapi32', 'TraceMessage', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'GetTraceEnableFlags', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('fwpuclnt', 'FwpmCalloutEnum0', 'p', 'i').call(nil) == 5 && Win32API.new('fwpuclnt', 'FwpmCalloutGetById0', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('tapi32', 'lineGetDevConfigA', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineSetDevConfigA', 'p', 'i').call(nil) == -2147483576; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('odbc32', 'SQLDriversA', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLDataSourcesA', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLGetInfoA', 'p', 'i').call(nil) == -1; ok2 = Win32API.new('avifil32', 'AVIFileInfoA', 'p', 'i').call(nil) == -2147467263 && Win32API.new('avifil32', 'AVIFileReadData', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('mfplat', 'MFCreateMFByteStreamWrapper', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateStreamOnMFByteStream', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('winspool', 'EnumMonitorsA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'AddMonitorA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'DeleteMonitorA', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('wtsapi32', 'WTSVirtualChannelOpen', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSVirtualChannelClose', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('setupapi', 'SetupDiGetDeviceInterfaceAlias', 'p', 'i').call(nil) == 0 && Win32API.new('setupapi', 'SetupDiDeleteDeviceInterfaceData', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('cfgmgr32', 'CM_Get_Class_Registry_PropertyA', 'p', 'i').call(nil) == 19 && Win32API.new('cfgmgr32', 'CM_Set_Class_Registry_PropertyA', 'p', 'i').call(nil) == 19; ok2 = Win32API.new('crypt32', 'CertAddCRLContextToStore', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CertDuplicateCRLContext', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('wininet', 'CreateUrlCacheGroup', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'DeleteUrlCacheGroup', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('dnsapi', 'DnsGetProxyInformation', 'p', 'i').call(nil) == 87; ok5 = Win32API.new('iphlpapi', 'GetIpForwardTable', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'GetIpNetTable', 'p', 'i').call(nil) == 87 && Win32API.new('iphlpapi', 'CreateIpNetEntry', 'p', 'i').call(nil) == 87; ok6 = Win32API.new('wlanapi', 'WlanHostedNetworkInitSettings', 'p', 'i').call(nil) == 5 && Win32API.new('wlanapi', 'WlanHostedNetworkForceStart', 'p', 'i').call(nil) == 5; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('bthprops', 'BluetoothRegisterForAuthenticationEx', 'p', 'i').call(nil) == 0 && Win32API.new('bthprops', 'BluetoothUnregisterAuthentication', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('hid', 'HidD_GetManufacturerString', 'p', 'i').call(nil) == 0 && Win32API.new('hid', 'HidD_GetIndexedString', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('winusb', 'WinUsb_SetPowerPolicy', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('winscard', 'SCardReadCacheA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardWriteCacheA', 'p', 'i').call(nil) == -2146435043; ok5 = Win32API.new('winbio', 'WinBioGetEnrolledFactors', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioEnrollBegin', 'p', 'i').call(nil) == -2147467263; ok6 = Win32API.new('wininet', 'InternetSetStatusCallbackA', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winscard', 'SCardListCardsA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardListCardsW', 'p', 'i').call(nil) == -2146435043; ok2 = Win32API.new('winscard', 'SCardGetCardTypeProviderNameA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardGetCardTypeProviderNameW', 'p', 'i').call(nil) == -2146435043; ok3 = Win32API.new('winscard', 'SCardGetProviderIdA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardGetProviderIdW', 'p', 'i').call(nil) == -2146435043; ok4 = Win32API.new('winbio', 'WinBioEnumDatabases', 'p', 'i').call(nil) == -2147467263; ok5 = Win32API.new('netapi32', 'DsGetDcOpenA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsGetDcOpenW', 'p', 'i').call(nil) == 1355; ok6 = Win32API.new('netapi32', 'DsGetDcNextA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsGetDcNextW', 'p', 'i').call(nil) == 1355; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('netapi32', 'DsGetDcCloseA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsGetDcCloseW', 'p', 'i').call(nil) == 1355; ok2 = Win32API.new('ktmw32', 'OpenResourceManager', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('vulkan-1', 'vkCreateDescriptorSetLayout', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkCreatePipelineLayout', 'p', 'i').call(nil) == -3; ok4 = Win32API.new('vulkan-1', 'vkDestroyDescriptorSetLayout', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkDestroyPipelineLayout', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('gdiplus', 'GdipCreatePen1', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipDeletePen', 'p', 'i').call(nil) == 1; ok6 = Win32API.new('gdiplus', 'GdipCreateSolidFill', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipDeleteBrush', 'p', 'i').call(nil) == 1; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('magnification', 'MagGetFullscreenTransform', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('uiautomationcore', 'UiaGetReservedNotSupportedValue', 'p', 'i').call(nil) == -2147467263 && Win32API.new('uiautomationcore', 'UiaGetReservedMixedAttributeValue', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('fwpuclnt', 'FwpmSubLayerEnum0', 'p', 'i').call(nil) == 5 && Win32API.new('fwpuclnt', 'FwpmSubLayerGetByKey0', 'p', 'i').call(nil) == 5; ok4 = Win32API.new('pdh', 'PdhAddCounterW', 'p', 'i').call(nil) == -1073738824; ok5 = Win32API.new('advapi32', 'LsaAddAccountRights', 'p', 'i').call(nil) == -1073741823; ok6 = Win32API.new('mapi32', 'MAPIAllocateBuffer', 'p', 'i').call(nil) == 2; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('odbc32', 'SQLPrepareA', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLPrepareW', 'p', 'i').call(nil) == -1; ok2 = Win32API.new('mfplat', 'MFCreateDXGISurfaceBuffer', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateVideoSampleAllocator', 'p', 'i').call(nil) == -2147467263; ok3 = Win32API.new('crypt32', 'CertEnumCertificatesInStore', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CertEnumSystemStore', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('dnsapi', 'DnsCancelQuery', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('ktmw32', 'GetTransactionInformation', 'p', 'i').call(nil) == 0 && Win32API.new('ktmw32', 'GetEnlistmentInformation', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('mfplat', 'MFCreate2DMediaBuffer', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('vulkan-1', 'vkCreateImage', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkCreateBuffer', 'p', 'i').call(nil) == -3; ok2 = Win32API.new('vulkan-1', 'vkDestroyImage', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkDestroyBuffer', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('gdiplus', 'GdipCreateBitmapFromHBITMAP', 'p', 'i').call(nil) == 1; ok4 = Win32API.new('uiautomationcore', 'UiaProviderForNonClient', 'p', 'i').call(nil) == -2147467263; ok5 = Win32API.new('advapi32', 'ControlTraceA', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'ControlTraceW', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('avifil32', 'AVIStreamGetFrameOpen', 'p', 'i').call(nil) == -2147467263 && Win32API.new('avifil32', 'AVIStreamGetFrameClose', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('mfplat', 'MFCreatePMPServer', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('crypt32', 'CertAddEncodedCertificateToStore', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CertVerifyCertificateChainPolicy', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('winscard', 'SCardListInterfacesA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardListInterfacesW', 'p', 'i').call(nil) == -2146435043; ok4 = Win32API.new('winscard', 'SCardFreeMemory', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardIsValidContext', 'p', 'i').call(nil) == -2146435043; ok5 = Win32API.new('netapi32', 'DsGetDcSiteCoverageA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsGetDcSiteCoverageW', 'p', 'i').call(nil) == 1355; ok6 = Win32API.new('netapi32', 'DsDeregisterDnsHostRecordsA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsDeregisterDnsHostRecordsW', 'p', 'i').call(nil) == 1355; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('httpapi', 'HttpQueryUrlGroupProperty', 'p', 'i').call(nil) == 5; ok2 = Win32API.new('rstrtmgr', 'RmForceShutdown', 'p', 'i').call(nil) == 5; ok3 = Win32API.new('mfplat', 'MFCreateTransformActivate', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateSampleGrabberSinkActivate', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('vulkan-1', 'vkCreateSampler', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkCreateDescriptorPool', 'p', 'i').call(nil) == -3; ok5 = Win32API.new('vulkan-1', 'vkDestroySampler', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkDestroyDescriptorPool', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('gdiplus', 'GdipCreateTexture', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipCreateTexture2', 'p', 'i').call(nil) == 1; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('uiautomationcore', 'UiaNodeFromHandle', 'p', 'i').call(nil) == -2147467263 && Win32API.new('uiautomationcore', 'UiaNodeFromPoint', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('advapi32', 'FlushTraceA', 'p', 'i').call(nil) == 5 && Win32API.new('advapi32', 'FlushTraceW', 'p', 'i').call(nil) == 5; ok3 = Win32API.new('tapi32', 'lineGetLineDevStatusA', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineGetLineDevStatusW', 'p', 'i').call(nil) == -2147483576; ok4 = Win32API.new('pdh', 'PdhBrowseCountersA', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhBrowseCountersW', 'p', 'i').call(nil) == -1073738824; ok5 = Win32API.new('advapi32', 'LsaRemoveAccountRights', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'SamDeleteUser', 'p', 'i').call(nil) == -1073741823; ok6 = Win32API.new('odbc32', 'SQLBindParameter', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLDescribeParam', 'p', 'i').call(nil) == -1; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('mfplat', 'MFCreateAudioSample', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateVideoSampleFromSurface', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('winspool', 'EnumPrintProcessorDatatypesA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'EnumPrintProcessorDatatypesW', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('wtsapi32', 'WTSUnRegisterSessionNotification', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('cfgmgr32', 'CM_Get_Depth', 'p', 'i').call(nil) == 19; ok5 = Win32API.new('crypt32', 'CertEnumCTLsInStore', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('wlanapi', 'WlanGetInterfaceCapability', 'p', 'i').call(nil) == 5; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('bthprops', 'BluetoothSetServiceState', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('hid', 'HidP_InitializeReportForID', 'p', 'i').call(nil) == -1073741823 && Win32API.new('hid', 'HidP_MaxUsageListLength', 'p', 'i').call(nil) == -1073741823; ok3 = Win32API.new('winbio', 'WinBioControlUnit', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('netapi32', 'DsMakePasswordCredentialsA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsMakePasswordCredentialsW', 'p', 'i').call(nil) == 1355; ok5 = Win32API.new('httpapi', 'HttpAddFragmentToCache', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpReadFragmentFromCache', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('vulkan-1', 'vkAllocateMemory', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkMapMemory', 'p', 'i').call(nil) == -3; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('vulkan-1', 'vkFreeMemory', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkUnmapMemory', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('gdiplus', 'GdipCreateHatchBrush', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipCreateLineBrush', 'p', 'i').call(nil) == 1; ok3 = Win32API.new('qwave', 'QOSEnumerateProviders', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('magnification', 'MagSetFullscreenColorEffect', 'p', 'i').call(nil) == 0 && Win32API.new('magnification', 'MagGetFullscreenColorEffect', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('uiautomationcore', 'UiaRaiseAutomationPropertyChangedEvent', 'p', 'i').call(nil) == -2147467263 && Win32API.new('uiautomationcore', 'UiaRaiseStructureChangedEvent', 'p', 'i').call(nil) == -2147467263; ok6 = Win32API.new('fwpuclnt', 'FwpmSessionEnum0', 'p', 'i').call(nil) == 5 && Win32API.new('fwpuclnt', 'FwpmSessionGetById0', 'p', 'i').call(nil) == 5; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('tapi32', 'lineGetAddressStatusA', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineGetAddressStatusW', 'p', 'i').call(nil) == -2147483576; ok2 = Win32API.new('pdh', 'PdhFormatFromRawValue', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhGetRawCounterValue', 'p', 'i').call(nil) == -1073738824; ok3 = Win32API.new('advapi32', 'LsaQuerySecret', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'SamQueryDisplayInformation', 'p', 'i').call(nil) == -1073741823; ok4 = Win32API.new('odbc32', 'SQLRowCount', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLNumResultCols', 'p', 'i').call(nil) == -1; ok5 = Win32API.new('avifil32', 'AVIStreamCreate', 'p', 'i').call(nil) == -2147467263; ok6 = Win32API.new('mfplat', 'MFCreateSequencerSegmentOffset', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateSequencerSource', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winscard', 'SCardGetReaderIconA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardGetReaderIconW', 'p', 'i').call(nil) == -2146435043; ok2 = Win32API.new('winscard', 'SCardGetDeviceTypeIdA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardGetDeviceTypeIdW', 'p', 'i').call(nil) == -2146435043; ok3 = Win32API.new('winbio', 'WinBioRemoveCredential', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('netapi32', 'DsGetForestTrustInformationA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsGetForestTrustInformationW', 'p', 'i').call(nil) == 1355; ok5 = Win32API.new('websocket', 'WebSocketGetBuffer', 'p', 'i').call(nil) == -2147467263; ok6 = Win32API.new('httpapi', 'HttpSetServiceConfiguration', 'p', 'i').call(nil) == 5 && Win32API.new('httpapi', 'HttpQueryServiceConfiguration', 'p', 'i').call(nil) == 5; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('mfplat', 'MFCreateMediaSourceFromByteStream', 'p', 'i').call(nil) == -2147467263; ok2 = Win32API.new('vulkan-1', 'vkDestroyCommandPool', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('vulkan-1', 'vkCreateQueryPool', 'p', 'i').call(nil) == -3; ok4 = Win32API.new('vulkan-1', 'vkDestroyQueryPool', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('gdiplus', 'GdipCreateFontFamilyFromName', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipDeleteFontFamily', 'p', 'i').call(nil) == 1; ok6 = Win32API.new('tapi32', 'lineGetCallInfoA', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineGetCallInfoW', 'p', 'i').call(nil) == -2147483576; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('pdh', 'PdhGetCounterTimeBase', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhGetDataSourceTimeRangeA', 'p', 'i').call(nil) == -1073738824; ok2 = Win32API.new('advapi32', 'LsaLookupNames', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'SamLookupNamesInDomain', 'p', 'i').call(nil) == -1073741823; ok3 = Win32API.new('odbc32', 'SQLGetDiagRecA', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLGetDiagRecW', 'p', 'i').call(nil) == -1; ok4 = Win32API.new('winspool', 'EnumPortsA', 'p', 'i').call(nil) == 0 && Win32API.new('winspool', 'EnumPortsW', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('wininet', 'InternetErrorDlg', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetConfirmZoneCrossing', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('dnsapi', 'DnsGetCacheDataTable', 'p', 'i').call(nil) == 0 && Win32API.new('dnsapi', 'DnsFlushResolverCache', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('hid', 'HidP_GetSpecificButtonCaps', 'p', 'i').call(nil) == -1073741823; ok2 = Win32API.new('winusb', 'WinUsb_RegisterIsochBuffer', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('winbio', 'WinBioMonitorPresence', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('wininet', 'FtpGetFileSize', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('ktmw32', 'GetTransactionManagerId', 'p', 'i').call(nil) == 0 && Win32API.new('ktmw32', 'GetResourceManagerId', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('vulkan-1', 'vkCreateFence', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkCreateSemaphore', 'p', 'i').call(nil) == -3; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('vulkan-1', 'vkDestroyFence', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkDestroySemaphore', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('gdiplus', 'GdipCreateFont', 'p', 'i').call(nil) == 1 && Win32API.new('gdiplus', 'GdipDeleteFont', 'p', 'i').call(nil) == 1; ok3 = Win32API.new('uiautomationcore', 'UiaRaiseTextEditTextChangedEvent', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('fwpuclnt', 'FwpmEngineEnum0', 'p', 'i').call(nil) == 5 && Win32API.new('fwpuclnt', 'FwpmNetEventEnum0', 'p', 'i').call(nil) == 5; ok5 = Win32API.new('tapi32', 'lineGetTranslateCapsA', 'p', 'i').call(nil) == -2147483576 && Win32API.new('tapi32', 'lineGetTranslateCapsW', 'p', 'i').call(nil) == -2147483576; ok6 = Win32API.new('pdh', 'PdhEnumMachinesA', 'p', 'i').call(nil) == -1073738824 && Win32API.new('pdh', 'PdhEnumMachinesW', 'p', 'i').call(nil) == -1073738824; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('advapi32', 'LsaEnumerateTrustedDomains', 'p', 'i').call(nil) == -1073741823 && Win32API.new('advapi32', 'SamEnumerateDomainsInSamServer', 'p', 'i').call(nil) == -1073741823; ok2 = Win32API.new('odbc32', 'SQLGetStmtAttrA', 'p', 'i').call(nil) == -1 && Win32API.new('odbc32', 'SQLGetStmtAttrW', 'p', 'i').call(nil) == -1; ok3 = Win32API.new('wtsapi32', 'WTSStartRemoteControlSessionA', 'p', 'i').call(nil) == 0 && Win32API.new('wtsapi32', 'WTSStopRemoteControlSession', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('setupapi', 'SetupDiCancelDriverInfoSearch', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('crypt32', 'CertRDNValueToStrA', 'p', 'i').call(nil) == 0 && Win32API.new('crypt32', 'CertRDNValueToStrW', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('wininet', 'InternetAutodial', 'p', 'i').call(nil) == 0 && Win32API.new('wininet', 'InternetAutodialHangup', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winscard', 'SCardGetAttrib', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardSetAttrib', 'p', 'i').call(nil) == -2146435043; ok2 = Win32API.new('winscard', 'SCardUIDlgSelectCardA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardUIDlgSelectCardW', 'p', 'i').call(nil) == -2146435043; ok3 = Win32API.new('winbio', 'WinBioVerifyWithCallback', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioIdentifyWithCallback', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('netapi32', 'DsAddressToSiteNamesA', 'p', 'i').call(nil) == 1355 && Win32API.new('netapi32', 'DsAddressToSiteNamesW', 'p', 'i').call(nil) == 1355; ok5 = Win32API.new('httpapi', 'HttpReceiveClientCertificate', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('mfplat', 'MFCreateMediaBuffer', 'p', 'i').call(nil) == -2147467263 && Win32API.new('mfplat', 'MFCreateAlignedMemoryBuffer', 'p', 'i').call(nil) == -2147467263; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('vulkan-1', 'vkCreateRenderPass', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkCreateFramebuffer', 'p', 'i').call(nil) == -3; ok2 = Win32API.new('vulkan-1', 'vkDestroyRenderPass', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkDestroyFramebuffer', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('gdiplus', 'GdipCreateBitmapFromStream', 'p', 'i').call(nil) == 1; ok4 = Win32API.new('uiautomationcore', 'UiaLookupId', 'p', 'i').call(nil) == -2147467263 && Win32API.new('uiautomationcore', 'UiaHUiaNodeFromVariant', 'p', 'i').call(nil) == -2147467263; ok5 = Win32API.new('advapi32', 'QueryAllTracesW', 'p', 'i').call(nil) == 5; ok6 = Win32API.new('fwpuclnt', 'FwpmProviderEnum0', 'p', 'i').call(nil) == 5; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('tapi32', 'lineSetID', 'p', 'i').call(nil) == -2147483576; ok2 = Win32API.new('mapi32', 'MAPIOpenAddressBook', 'p', 'i').call(nil) == 2 && Win32API.new('mapi32', 'MAPIOpenMsgStore', 'p', 'i').call(nil) == 2; ok3 = Win32API.new('setupapi', 'SetupDiGetClassDescriptionW', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('dnsapi', 'DnsQueryW', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('vulkan-1', 'vkCreateImageView', 'p', 'i').call(nil) == -3 && Win32API.new('vulkan-1', 'vkCreateShaderModule', 'p', 'i').call(nil) == -3; ok6 = Win32API.new('vulkan-1', 'vkDestroyImageView', 'p', 'i').call(nil) == 0 && Win32API.new('vulkan-1', 'vkDestroyShaderModule', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winscard', 'SCardAccessStartedEvent', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardReleaseStartedEvent', 'p', 'i').call(nil) == -2146435043; ok2 = Win32API.new('winscard', 'SCardLocateCardsA', 'p', 'i').call(nil) == -2146435043 && Win32API.new('winscard', 'SCardLocateCardsW', 'p', 'i').call(nil) == -2146435043; ok3 = Win32API.new('winbio', 'WinBioAsyncMonitorPresence', 'p', 'i').call(nil) == -2147467263 && Win32API.new('winbio', 'WinBioAsyncVerify', 'p', 'i').call(nil) == -2147467263; ok4 = Win32API.new('kernel32', 'AttachConsole', 'p', 'i').call(nil) == 0 && Win32API.new('kernel32', 'GetConsoleWindow', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('comdlg32', 'FindTextA', 'p', 'i').call(nil) == 0 && Win32API.new('comdlg32', 'FindTextW', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('comdlg32', 'ReplaceTextA', 'p', 'i').call(nil) == 0 && Win32API.new('comdlg32', 'ReplaceTextW', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('user32', 'RegisterClassExA', 'p', 'i').call(nil) == 0 && Win32API.new('user32', 'RegisterClassExW', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('gdi32', 'CreatePatternBrush', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'ExtCreatePen', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('gdi32', 'CreateDIBSection', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'GetDIBits', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('gdi32', 'SetDIBits', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'StretchDIBits', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('gdi32', 'SetStretchBltMode', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('gdi32', 'CreateICW', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'CreateICA', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('gdi32', 'ResetDC', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'SetAbortProc', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('gdi32', 'ExtEscape', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'DrawEscape', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('gdi32', 'GetObjectA', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'GetObjectW', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('gdi32', 'GetTextMetricsA', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'GetTextMetricsW', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('gdi32', 'AddFontResourceA', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'AddFontResourceW', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('gdi32', 'RemoveFontResourceA', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'RemoveFontResourceW', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('gdi32', 'EnumFontFamiliesExA', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'EnumFontFamiliesExW', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('gdi32', 'GetFontData', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('gdi32', 'GetGlyphOutlineA', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'GetGlyphOutlineW', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('gdi32', 'GetCharWidth32A', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'GetCharWidth32W', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('gdi32', 'SetMapMode', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'SetViewportOrgEx', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('gdi32', 'SetWindowOrgEx', 'p', 'i').call(nil) == 0 && Win32API.new('gdi32', 'SetViewportExtEx', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winmm', 'waveOutGetDevCapsA', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'waveOutGetDevCapsW', 'p', 'i').call(nil) == 2; ok2 = Win32API.new('winmm', 'waveInPrepareHeader', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'waveInUnprepareHeader', 'p', 'i').call(nil) == 2; ok3 = Win32API.new('winmm', 'waveInAddBuffer', 'p', 'i').call(nil) == 2; ok4 = Win32API.new('winmm', 'midiOutPrepareHeader', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'midiOutUnprepareHeader', 'p', 'i').call(nil) == 2; ok5 = Win32API.new('winmm', 'midiOutReset', 'p', 'i').call(nil) == 2; ok6 = Win32API.new('winmm', 'midiOutGetDevCapsA', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'midiOutGetDevCapsW', 'p', 'i').call(nil) == 2; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winmm', 'auxGetDevCapsA', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'auxGetDevCapsW', 'p', 'i').call(nil) == 2; ok2 = Win32API.new('winmm', 'auxGetVolume', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'auxSetVolume', 'p', 'i').call(nil) == 2; ok3 = Win32API.new('winmm', 'mixerGetDevCapsA', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'mixerGetDevCapsW', 'p', 'i').call(nil) == 2; ok4 = Win32API.new('winmm', 'mixerGetControlDetailsA', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'mixerGetControlDetailsW', 'p', 'i').call(nil) == 2; ok5 = Win32API.new('winmm', 'mixerSetControlDetails', 'p', 'i').call(nil) == 2; ok6 = Win32API.new('winmm', 'mixerGetLineControlsA', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'mixerGetLineControlsW', 'p', 'i').call(nil) == 2; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('winmm', 'mciSendCommandA', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'mciSendCommandW', 'p', 'i').call(nil) == 2; ok2 = Win32API.new('winmm', 'mciGetErrorStringA', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'mciGetErrorStringW', 'p', 'i').call(nil) == 2; ok3 = Win32API.new('winmm', 'timeGetDevCaps', 'p', 'i').call(nil) == 2 && Win32API.new('winmm', 'timeSetEvent', 'p', 'i').call(nil) == 2; ok4 = Win32API.new('winmm', 'timeKillEvent', 'p', 'i').call(nil) == 2; ok5 = Win32API.new('winmm', 'joyReleaseCapture', 'p', 'i').call(nil) == 165 && Win32API.new('winmm', 'joySetCapture', 'p', 'i').call(nil) == 165; ok6 = Win32API.new('winmm', 'joySetThreshold', 'p', 'i').call(nil) == 165; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('avicap32', 'capGetDriverDescriptionA', 'p', 'i').call(nil) == 0 && Win32API.new('avicap32', 'capGetDriverDescriptionW', 'p', 'i').call(nil) == 0; ok2 = Win32API.new('avifil32', 'AVIFileClose', 'p', 'i').call(nil) == 0 && Win32API.new('avifil32', 'AVIFileRelease', 'p', 'i').call(nil) == 0; ok3 = Win32API.new('avifil32', 'AVIStreamRead', 'p', 'i').call(nil) == 0; ok4 = Win32API.new('msvfw32', 'ICCompress', 'p', 'i').call(nil) == 0 && Win32API.new('msvfw32', 'ICDecompress', 'p', 'i').call(nil) == 0; ok5 = Win32API.new('msvfw32', 'ICInfo', 'p', 'i').call(nil) == 0 && Win32API.new('msvfw32', 'ICOpen', 'p', 'i').call(nil) == 0; ok6 = Win32API.new('msvfw32', 'ICClose', 'p', 'i').call(nil) == 0 && Win32API.new('msvfw32', 'ICSendMessage', 'p', 'i').call(nil) == 0; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0)",
                63L,
            )
            assertEval(
                engine,
                "begin; raise RGSSError, 'x'; rescue RGSSError => e; e.message == 'x' && RGSSError < StandardError && RGSSReset < StandardError ? 1 : 0; end",
                1L,
            )
            assertEval(
                engine,
                "old = Graphics.frame_count; Graphics.wait(3); a = Graphics.frame_count; Graphics.wait(-2); b = Graphics.frame_count; Graphics.frame_reset; c = Graphics.frame_count; Graphics.frame_count = old; a == old + 3 && b == a && c == 0 && Graphics.frame_count == old ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "old = Graphics.frame_count; seen = []; QuestRuby.frame_pump = ->(n) { seen << n }; Graphics.update; Graphics.wait(3); QuestRuby.frame_pump = nil; Graphics.update; ok = seen.size == 4 && seen.last == old + 4 && Graphics.frame_count == old + 5; Graphics.frame_count = old; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "c = 1 << Input::C; seq = [0, c] + [c] * 29 + [(1 << Input::LEFT) | (1 << Input::DOWN), 0]; QuestRuby.input_source = -> { seq.shift || 0 }; Input.update; ok0 = !Input.press?(Input::C) && Input.dir4 == 0; Input.update; ok1 = Input.press?(Input::C) && Input.trigger?(Input::C) && Input.repeat?(Input::C); Input.update; ok2 = Input.press?(Input::C) && !Input.trigger?(Input::C) && !Input.repeat?(Input::C); 28.times { Input.update }; ok3 = Input.repeat?(Input::C); Input.update; ok4 = Input.dir8 == 1 && Input.dir4 == 2 && !Input.press?(Input::C); Input.update; ok5 = Input.dir4 == 0 && Input.dir8 == 0; QuestRuby.input_source = nil; Input.update; ok0 && ok1 && ok2 && ok3 && ok4 && ok5 && !Input.press?(Input::C) ? 1 : 0",
                1L,
            )
            // JNI HostBridge wiring: with no Ruby-side hooks, Input
            // reads the published host mask and Graphics paces via
            // host_await_frame; clearing returns to idle.
            HostBridge.inputHolder.publish(
                InputSnapshot(
                    InputButtons.maskOf(InputButtons.C),
                    System.nanoTime(),
                )
            )
            try {
                assertEval(
                    engine,
                    "QuestRuby.input_source = nil; Input.update; " +
                        "QuestRuby.respond_to?(:host_input_mask) && " +
                        "QuestRuby.host_input_mask == (1 << Input::C) && " +
                        "Input.press?(Input::C) && " +
                        "QuestRuby.respond_to?(:host_await_frame) ? 1 : 0",
                    1L,
                )
            } finally {
                HostBridge.inputHolder.clear()
            }
            assertEval(
                engine,
                "QuestRuby.frame_pump = nil; old = Graphics.frame_count; " +
                    "Graphics.update; Input.update; " +
                    "Graphics.frame_count == old + 1 && " +
                    "!Input.press?(Input::C) ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; b = Bitmap.new(2, 1); b.set_pixel(0, 0, Color.new(255, 0, 0, 255)); v0 = b.version; s1 = Sprite.new; s1.bitmap = b; s1.x = 10; s1.y = 20; s1.z = 5; s1.ox = 1; s2 = Sprite.new; s2.bitmap = b; s2.visible = false; s3 = Sprite.new; s3.bitmap = b; s3.dispose; rows = QuestRuby.scene_snapshot; r = rows[0]; ok0 = rows.size == 1 && r[0] == 5 && r[2] == 9 && r[3] == 20 && r[6] == 2 && r[7] == 1 && r[8] == 255 && r[13] == b.object_id && r[14] == v0 && r[15] == 2; b.set_pixel(1, 0, Color.new(0, 255, 0, 255)); ok1 = QuestRuby.scene_snapshot[0][14] == v0 + 1; fetched = QuestRuby.bitmap_rows(b.object_id); ok2 = fetched[0] == 2 && fetched[1] == 1 && fetched[2] == [255, 0, 0, 255, 0, 255, 0, 255] && QuestRuby.bitmap_rows(-1).nil?; s1.zoom_x = 2.0; s1.zoom_y = 3.0; s1.mirror = true; zr = QuestRuby.scene_snapshot[0]; okz = zr[2] == 8 && zr[3] == 20 && zr[16] == 4 && zr[17] == 3 && zr[18] == 1; s1.zoom_x = 0; okz = okz && QuestRuby.scene_snapshot.empty?; s1.dispose; s2.dispose; Sprite.clear_registry; ok0 && ok1 && ok2 && okz && QuestRuby.scene_snapshot.empty? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Win32API.new('synthetic', 'Func', 'i', 'i'); w.dll_name == 'synthetic' && w.function_name == 'Func' && w.import_types == 'i' && w.export_type == 'i' && w.call(1) == 0 && w.call == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.system('synthetic'); b = RPG::Cache.system('synthetic'); c = RPG::Cache.face('synthetic'); ok = a.equal?(b) && !a.equal?(c) && a.width == 32 && [:title1, :title2, :battleback1, :battleback2, :parallax].all? { |m| RPG::Cache.respond_to?(m) && RPG::Cache.send(m, 'synthetic').width == 32 }; RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = RPG::BGM.new('synthetic', 80, 110); b.play; l = RPG::BGM.last; g = RPG::BGS.new('synthetic2', 70, 90); g.play; gl = RPG::BGS.last; ok = l.is_a?(RPG::BGM) && l.name == 'synthetic' && l.volume == 80 && l.pitch == 110 && !l.equal?(b) && gl.is_a?(RPG::BGS) && gl.name == 'synthetic2' && gl.volume == 70 && gl.pitch == 90; RPG::BGM.stop; RPG::BGS.stop; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Window.new(0, 0, 100, 50); w.openness = 0; ok0 = w.close? && !w.open?; w.open; w.update; ok1 = w.openness > 0 && w.openness < 255; 10.times { w.update }; ok2 = w.open? && w.openness == 255; w.close; w.update; ok3 = w.openness < 255 && w.openness > 0; 10.times { w.update }; ok4 = w.close? && w.openness == 0; w.dispose; ok0 && ok1 && ok2 && ok3 && ok4 && w.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Window.new(0, 0, 100, 50); w.openness = 0; ok0 = !w.opening? && !w.closing?; w.open; ok1 = w.opening? && !w.closing?; 10.times { w.update }; ok2 = w.open? && !w.opening? && !w.closing?; w.close; ok3 = w.closing? && !w.opening?; 10.times { w.update }; ok4 = w.close? && !w.closing? && !w.opening?; w.dispose; ok0 && ok1 && ok2 && ok3 && ok4 && w.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Window.new(0, 0, 100, 50); ok0 = w.contents_width == 76 && w.contents_height == 26; w.padding = 10; w.padding_bottom = 5; ok1 = w.contents_width == 80 && w.contents_height == 35; w.move(0, 0, 10, 10); ok2 = w.contents_width == 0 && w.contents_height == 0; w.dispose; ok0 && ok1 && ok2 && w.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "m = RPG::ME.new('synthetic', 80, 110); m.play; l = RPG::ME.last; e = RPG::SE.new('synthetic2', 70, 90); e.play; el = RPG::SE.last; ok = l.is_a?(RPG::ME) && l.name == 'synthetic' && l.volume == 80 && l.pitch == 110 && !l.equal?(m) && el.is_a?(RPG::SE) && el.name == 'synthetic2' && el.volume == 70 && el.pitch == 90 && !el.equal?(e); RPG::ME.stop; RPG::SE.stop; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.empty_bitmap; b = RPG::Cache.empty_bitmap; ok0 = a.is_a?(Bitmap) && a.width == 32 && a.height == 32 && a.equal?(b); RPG::Cache.clear; c = RPG::Cache.empty_bitmap; ok1 = !c.equal?(a) && c.width == 32; RPG::Cache.clear; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Table.new(2, 2); t[0, 0] = 7; u = t.dup; u[0, 0] = 9; ok0 = t[0, 0] == 7 && u[0, 0] == 9 && u.xsize == 2 && u.ysize == 2; v = t.clone; v[1, 1] = 5; ok1 = t[1, 1] == 0 && v[1, 1] == 5; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new(2, 2); b.set_pixel(0, 0, Color.new(10, 20, 30, 255)); u = b.dup; u.set_pixel(0, 0, Color.new(99, 0, 0, 255)); ok0 = b.get_pixel(0, 0).red == 10 && u.get_pixel(0, 0).red == 99 && u.width == 2; v = b.clone; v.dispose; ok1 = v.disposed? && !b.disposed? && b.get_pixel(0, 0).green == 20; g = Bitmap.new(64, 64); g.set_pixel(0, 0, Color.new(255, 0, 0, 255)); ok2 = g.get_pixel(63, 63).alpha == 0; g.clear; ok2 = ok2 && g.get_pixel(0, 0).alpha == 0; g.dispose; ok0 && ok1 && ok2 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "f = Font.new('Synthetic', 20); f.color = Color.new(10, 20, 30, 255); f.out_color = Color.new(1, 2, 3, 4); u = f.dup; u.color.red = 99; u.out_color.alpha = 200; u.name << 'X'; ok0 = f.color.red == 10 && f.out_color.alpha == 4 && f.name == 'Synthetic' && u.color.red == 99 && u.size == 20; v = f.clone; v.color.green = 77; ok1 = f.color.green == 20 && v.color.green == 77; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "vp = Viewport.new(1, 2, 100, 50); vp.color = Color.new(10, 20, 30, 40); vp.tone = Tone.new(1, 2, 3, 4); u = vp.dup; u.rect.x = 99; u.color.red = 88; u.tone.gray = 77; ok0 = vp.rect.x == 1 && vp.color.red == 10 && vp.tone.gray == 4 && u.rect.width == 100; v = vp.clone; v.dispose; ok1 = v.disposed? && !vp.disposed? && vp.rect.y == 2; vp.dispose; ok0 && ok1 && vp.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = Sprite.new; s.bitmap = Bitmap.new(40, 30); s.color = Color.new(10, 20, 30, 40); s.tone = Tone.new(1, 2, 3, 4); u = s.dup; u.src_rect.x = 99; u.color.red = 88; u.tone.gray = 77; ok0 = s.src_rect.x == 0 && s.color.red == 10 && s.tone.gray == 4 && u.src_rect.width == 40 && u.bitmap.equal?(s.bitmap); v = s.clone; v.dispose; ok1 = v.disposed? && !s.disposed? && s.src_rect.y == 0; s.dispose; ok0 && ok1 && s.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "p = Plane.new; p.bitmap = Bitmap.new(40, 30); p.color = Color.new(10, 20, 30, 40); p.tone = Tone.new(1, 2, 3, 4); p.ox = 5; q = p.dup; q.color.red = 88; q.tone.gray = 77; q.ox = 99; ok0 = p.color.red == 10 && p.tone.gray == 4 && p.ox == 5 && q.bitmap.equal?(p.bitmap); r = p.clone; r.dispose; ok1 = r.disposed? && !p.disposed?; p.dispose; ok0 && ok1 && p.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Window.new(1, 2, 100, 80); w.contents = Bitmap.new(10, 10); w.cursor_rect = Rect.new(3, 4, 5, 6); w.tone = Tone.new(1, 2, 3, 4); w.x = 7; q = w.dup; q.cursor_rect.x = 88; q.tone.gray = 77; q.x = 99; ok0 = w.cursor_rect.x == 3 && w.tone.gray == 4 && w.x == 7 && q.contents.equal?(w.contents); r = w.clone; r.dispose; ok1 = r.disposed? && !w.disposed?; w.dispose; ok0 && ok1 && w.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = Tilemap.new; t.bitmaps[0] = Bitmap.new(32, 32); t.autotiles[0] = Bitmap.new(16, 16); t.ox = 5; q = t.dup; q.bitmaps[0] = nil; q.autotiles[0] = nil; q.ox = 99; ok0 = !t.bitmaps[0].nil? && !t.autotiles[0].nil? && t.ox == 5 && q.bitmaps.size == 9 && q.autotiles.size == 7; r = t.clone; r.dispose; ok1 = r.disposed? && !t.disposed? && r.bitmaps[0].equal?(t.bitmaps[0]); t.dispose; ok0 && ok1 && t.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "c = Color.new(10, 20, 30, 40); q = c.dup; q.red = 99; ok0 = c.red == 10 && q.green == 20 && q == Color.new(99, 20, 30, 40); t = Tone.new(1, 2, 3, 4); r = t.clone; r.gray = 77; ok1 = t.gray == 4 && r.red == 1; x = Rect.new(1, 2, 100, 50); y = x.dup; y.x = 99; ok2 = x.x == 1 && y.width == 100 && !y.empty?; ok0 && ok1 && ok2 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "a = RPG::BGM.new('Synthetic', 80, 90); q = a.dup; q.name << 'X'; q.volume = 10; ok0 = a.name == 'Synthetic' && a.volume == 80 && q.name == 'SyntheticX' && q.pitch == 90 && q.is_a?(RPG::BGM); r = a.clone; r.name.replace('Other'); ok1 = a.name == 'Synthetic' && r.name == 'Other' && r.volume == 80; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "m = RPG::MoveCommand.new(5, [1, 'a']); q = m.dup; q.parameters << 9; q.code = 7; ok0 = m.parameters == [1, 'a'] && m.code == 5 && q.parameters == [1, 'a', 9]; e = RPG::EventCommand.new(101, 2, ['x']); r = e.clone; r.parameters[0] = 'y'; r.indent = 3; ok1 = e.parameters == ['x'] && e.indent == 2 && r.parameters == ['y'] && r.code == 101; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "r = RPG::MoveRoute.new; r.list = [RPG::MoveCommand.new(5, [1])]; q = r.dup; q.list << RPG::MoveCommand.new; q.list[0].parameters << 9; q.repeat = false; ok0 = r.list.size == 1 && r.list[0].parameters == [1] && r.repeat && q.list.size == 2 && q.list[0].code == 5; e = RPG::CommonEvent.new; e.name = 'Synthetic'; e.list = [RPG::EventCommand.new(101, 0, ['x'])]; f = e.clone; f.name << 'X'; f.list[0].parameters[0] = 'y'; f.list.clear; ok1 = e.name == 'Synthetic' && e.list.size == 1 && e.list[0].parameters == ['x'] && f.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "e = RPG::Event.new(3, 4); e.name = 'Synthetic'; e.pages[0].graphic.character_name = 'hero'; e.pages[0].list = [RPG::EventCommand.new(101, 0, ['x'])]; q = e.dup; q.name << 'X'; q.pages[0].graphic.character_name << 'X'; q.pages[0].condition.self_switch_ch.replace('B'); q.pages[0].move_route.list.clear; q.pages[0].list[0].parameters[0] = 'y'; q.pages << RPG::Event::Page.new; ok0 = e.name == 'Synthetic' && e.pages.size == 1 && e.pages[0].graphic.character_name == 'hero' && e.pages[0].condition.self_switch_ch == 'A' && e.pages[0].move_route.list.size == 1 && e.pages[0].list[0].parameters == ['x'] && q.x == 3 && q.y == 4; r = e.clone; r.pages.clear; ok1 = e.pages.size == 1 && r.pages.empty?; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "i = RPG::MapInfo.new; i.name = 'Synthetic'; q = i.dup; q.name << 'X'; q.parent_id = 9; ok0 = i.name == 'Synthetic' && i.parent_id == 0 && q.name == 'SyntheticX'; m = RPG::Map.new(4, 3); m.bgm.name = 'bgm'; m.encounter_list = [1]; m.data[0, 0, 0] = 7; m.events = {1 => RPG::Event.new(1, 2)}; r = m.clone; r.bgm.name << 'X'; r.encounter_list << 2; r.data[0, 0, 0] = 9; r.events[1].name = 'changed'; r.events[2] = RPG::Event.new; ok1 = m.bgm.name == 'bgm' && m.encounter_list == [1] && m.data[0, 0, 0] == 7 && m.events.size == 1 && m.events[1].name == '' && r.width == 4 && r.events.size == 2; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = RPG::Tileset.new; t.name = 'Synthetic'; t.autotile_names[0] = 'auto'; t.passages[0] = 5; q = t.clone; q.name << 'X'; q.autotile_names[0] << 'X'; q.autotile_names[1] = 'new'; q.passages[0] = 9; t.name == 'Synthetic' && t.autotile_names[0] == 'auto' && t.autotile_names[1] == '' && t.passages[0] == 5 && q.name == 'SyntheticX' && q.autotile_names.size == 7 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "a = RPG::Actor.new; a.name = 'Synthetic'; a.character_name = 'hero'; a.parameters[0, 0] = 5; q = a.dup; q.name << 'X'; q.character_name << 'X'; q.parameters[0, 0] = 9; ok0 = a.name == 'Synthetic' && a.character_name == 'hero' && a.parameters[0, 0] == 5 && q.name == 'SyntheticX'; c = RPG::Class.new; c.name = 'Synthetic'; c.weapon_set = [1]; c.element_ranks[0] = 3; c.learnings = [RPG::Class::Learning.new]; r = c.clone; r.name << 'X'; r.weapon_set << 2; r.element_ranks[0] = 9; r.learnings[0].level = 9; r.learnings.clear; ok1 = c.name == 'Synthetic' && c.weapon_set == [1] && c.element_ranks[0] == 3 && c.learnings.size == 1 && c.learnings[0].level == 1 && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "s = RPG::Skill.new; s.name = 'Synthetic'; s.description = 'desc'; s.menu_se.name = 'se'; s.element_set = [1]; q = s.dup; q.name << 'X'; q.description << 'X'; q.menu_se.name << 'X'; q.element_set << 2; q.plus_state_set << 3; ok0 = s.name == 'Synthetic' && s.description == 'desc' && s.menu_se.name == 'se' && s.element_set == [1] && s.plus_state_set == [] && q.name == 'SyntheticX'; i = RPG::Item.new; i.name = 'Synthetic'; i.icon_name = 'icon'; i.menu_se.name = 'se'; i.minus_state_set = [4]; r = i.clone; r.name << 'X'; r.icon_name << 'X'; r.menu_se.name << 'X'; r.minus_state_set.clear; r.element_set << 1; ok1 = i.name == 'Synthetic' && i.icon_name == 'icon' && i.menu_se.name == 'se' && i.minus_state_set == [4] && i.element_set == [] && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = RPG::Weapon.new; w.name = 'Synthetic'; w.icon_name = 'icon'; w.description = 'desc'; w.element_set = [1]; q = w.dup; q.name << 'X'; q.icon_name << 'X'; q.description << 'X'; q.element_set << 2; q.plus_state_set << 3; ok0 = w.name == 'Synthetic' && w.icon_name == 'icon' && w.description == 'desc' && w.element_set == [1] && w.plus_state_set == [] && q.name == 'SyntheticX'; a = RPG::Armor.new; a.name = 'Synthetic'; a.icon_name = 'icon'; a.guard_element_set = [4]; r = a.clone; r.name << 'X'; r.icon_name << 'X'; r.guard_element_set.clear; r.minus_state_set << 1; ok1 = a.name == 'Synthetic' && a.icon_name == 'icon' && a.guard_element_set == [4] && a.minus_state_set == [] && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "e = RPG::Enemy.new; e.name = 'Synthetic'; e.battler_name = 'bat'; e.element_ranks[0] = 3; e.actions = [RPG::Enemy::Action.new]; q = e.dup; q.name << 'X'; q.battler_name << 'X'; q.element_ranks[0] = 9; q.state_ranks[0] = 9; q.actions[0].rating = 9; q.actions.clear; ok0 = e.name == 'Synthetic' && e.battler_name == 'bat' && e.element_ranks[0] == 3 && e.state_ranks[0] == 0 && e.actions.size == 1 && e.actions[0].rating == 5 && q.name == 'SyntheticX'; s = RPG::State.new; s.name = 'Synthetic'; s.guard_element_set = [4]; r = s.clone; r.name << 'X'; r.guard_element_set.clear; r.plus_state_set << 1; r.minus_state_set << 2; ok1 = s.name == 'Synthetic' && s.guard_element_set == [4] && s.plus_state_set == [] && s.minus_state_set == [] && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "t = RPG::Troop.new; t.name = 'Synthetic'; t.members = [RPG::Troop::Member.new]; t.pages[0].condition.turn_a = 3; q = t.dup; q.name << 'X'; q.members[0].x = 9; q.members.clear; q.pages[0].condition.turn_a = 9; q.pages[0].list[0].code = 9; q.pages.clear; ok0 = t.name == 'Synthetic' && t.members.size == 1 && t.members[0].x == 0 && t.pages.size == 1 && t.pages[0].condition.turn_a == 3 && t.pages[0].list[0].code == 0 && q.name == 'SyntheticX'; a = RPG::Animation.new; a.name = 'Synthetic'; a.animation_name = 'anim'; a.frames[0].cell_data = Table.new(2, 1); a.frames[0].cell_data[0] = 5; a.timings = [RPG::Animation::Timing.new]; a.timings[0].se.name = 'se'; r = a.clone; r.name << 'X'; r.animation_name << 'X'; r.frames[0].cell_data[0] = 9; r.frames.clear; r.timings[0].se.name << 'X'; r.timings[0].flash_color.set(1, 2, 3, 4); r.timings.clear; ok1 = a.name == 'Synthetic' && a.animation_name == 'anim' && a.frames.size == 1 && a.frames[0].cell_data[0] == 5 && a.timings.size == 1 && a.timings[0].se.name == 'se' && a.timings[0].flash_color.red == 255 && r.name == 'SyntheticX'; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "y = RPG::System.new; y.party_members = [1, 2]; y.elements = [nil, 'fire']; y.switches = [nil, 'sw']; y.variables = [nil, 'var']; y.title_name = 'Title'; y.title_bgm.name = 'bgm'; y.cursor_se.name = 'cur'; y.words.gold = 'G'; y.test_battlers = [RPG::System::TestBattler.new]; q = y.dup; q.party_members << 3; q.elements[1] << 'X'; q.elements << 'ice'; q.switches[1] << 'X'; q.variables[1] << 'X'; q.title_name << 'X'; q.title_bgm.name << 'X'; q.cursor_se.name << 'X'; q.words.gold << 'X'; q.test_battlers[0].level = 9; q.test_battlers.clear; y.party_members == [1, 2] && y.elements == [nil, 'fire'] && y.switches == [nil, 'sw'] && y.variables == [nil, 'var'] && y.title_name == 'Title' && y.title_bgm.name == 'bgm' && y.cursor_se.name == 'cur' && y.words.gold == 'G' && y.test_battlers.size == 1 && y.test_battlers[0].level == 1 && q.title_name == 'TitleX' ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "w = Win32API.new('user32', 'MessageBox', 'ipp', 'i'); c = w.dup; c.dll_name << 'X'; c.function_name << 'X'; c.import_types << 'X'; c.export_type << 'X'; r = RPG::Sprite.new; r.damage(10, false); r.animation(RPG::Animation.new, true); d = r.dup; d.dispose; w.dll_name == 'user32' && w.function_name == 'MessageBox' && w.import_types == 'ipp' && w.export_type == 'i' && c.dll_name == 'user32X' && !r.disposed? && !r.instance_variable_get(:@damage_sprite).disposed? && !r.instance_variable_get(:@animation_sprite).disposed? && d.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "vp = Viewport.new(0, 0, 10, 10); w = RPG::Weather.new(vp); w.type = 1; w.max = 20; w.ox = 5; q = w.dup; q.type = 2; q.max = 9; q.ox = 99; q.dispose; ok0 = w.type == 1 && w.max == 20 && w.ox == 5 && !w.disposed? && q.viewport.equal?(vp) && q.disposed?; r = w.clone; r.oy = 7; ok1 = w.oy == 0 && r.oy == 7 && !r.disposed?; w.dispose; ok0 && ok1 && w.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "c = Color.new(10, 20, 30, 40); q = c.dup; q.red = 99; q.alpha = 1; ok0 = c.red == 10 && c.alpha == 40 && q.green == 20 && q.blue == 30; t = Tone.new(-5, 6, 7, 8); u = t.clone; u.gray = 99; u.red = 50; ok1 = t.gray == 8 && t.red == -5 && u.green == 6; r = Rect.new(1, 2, 3, 4); v = r.dup; v.x = 99; v.width = 88; ok2 = r.x == 1 && r.width == 3 && v.y == 2 && v.height == 4; ok0 && ok1 && ok2 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "b = Bitmap.new('Graphics/Pictures/synthetic'); q = b.dup; q.filename << 'X'; ok0 = b.width == 32 && b.height == 32 && b.filename == 'Graphics/Pictures/synthetic' && q.filename == 'Graphics/Pictures/synthetic' && !b.disposed?; c = Bitmap.new(4, 3); ok1 = c.width == 4 && c.height == 3 && c.filename.nil?; begin; Bitmap.new(4); ok2 = false; rescue ArgumentError; ok2 = true; end; b.dispose; c.dispose; ok0 && ok1 && ok2 && b.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.picture('synthetic'); b = RPG::Cache.picture('synthetic'); c = RPG::Cache.picture('synthetic', 90); e = RPG::Cache.picture(''); ok = a.equal?(b) && !a.equal?(c) && a.filename == 'synthetic' && c.filename == 'synthetic' && e.equal?(RPG::Cache.empty_bitmap) && e.filename.nil?; RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.picture('synthetic'); a.dispose; b = RPG::Cache.picture('synthetic'); ok0 = !b.equal?(a) && !b.disposed? && b.filename == 'synthetic'; e = RPG::Cache.empty_bitmap; e.dispose; f = RPG::Cache.picture(''); ok1 = !f.equal?(e) && !f.disposed? && f.equal?(RPG::Cache.empty_bitmap); RPG::Cache.clear; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; s = 'synthetic'; a = RPG::Cache.picture(s); s << 'X'; b = RPG::Cache.picture('synthetic'); ok = a.equal?(b) && a.filename == 'synthetic' && s == 'syntheticX'; RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.picture('synthetic'); a.filename << 'X'; b = RPG::Cache.picture('synthetic'); ok = a.equal?(b) && a.filename == 'synthetic' && b.filename == 'synthetic'; RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.picture('synthetic'); c = RPG::Cache.picture('synthetic', 90); e = RPG::Cache.empty_bitmap; RPG::Cache.clear; ok0 = a.disposed? && c.disposed? && e.disposed?; b = RPG::Cache.picture('synthetic'); f = RPG::Cache.empty_bitmap; ok1 = !b.equal?(a) && !b.disposed? && !f.equal?(e) && !f.disposed?; RPG::Cache.clear; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); b = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); c = RPG::Cache.load_bitmap('Graphics/System/', 'synthetic'); d = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic', 90); e = RPG::Cache.load_bitmap('Graphics/Pictures/', ''); ok = a.equal?(b) && !a.equal?(c) && !a.equal?(d) && a.filename == 'Graphics/Pictures/synthetic' && c.filename == 'Graphics/System/synthetic' && e.equal?(RPG::Cache.empty_bitmap); RPG::Cache.clear; ok0 = a.disposed?; f = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); ok1 = !f.equal?(a) && !f.disposed?; RPG::Cache.clear; ok && ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; folder = 'Graphics/Pictures/'; name = 'synthetic'; a = RPG::Cache.load_bitmap(folder, name); folder << 'X'; name << 'X'; b = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); ok = a.equal?(b) && a.filename == 'Graphics/Pictures/synthetic'; RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; p1 = RPG::Cache.picture('synthetic'); i1 = RPG::Cache.icon('synthetic'); t1 = RPG::Cache.tile('synthetic', 1); t2 = RPG::Cache.tile('synthetic', 2); t1b = RPG::Cache.tile('synthetic', 1); e = RPG::Cache.tile('', 1); ok = !p1.equal?(i1) && !t1.equal?(t2) && t1.equal?(t1b) && !p1.equal?(t1) && e.equal?(RPG::Cache.empty_bitmap); RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; s = 'synthetic'.freeze; a = RPG::Cache.picture(s); b = RPG::Cache.picture('synthetic'); n1 = RPG::Cache.picture(nil); n2 = RPG::Cache.load_bitmap('Graphics/Pictures/', nil); ok = a.equal?(b) && a.filename == 'synthetic' && !a.filename.frozen? && n1.equal?(RPG::Cache.empty_bitmap) && n2.equal?(RPG::Cache.empty_bitmap); RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.picture(:synthetic); b = RPG::Cache.picture('synthetic'); c = RPG::Cache.load_bitmap(nil, 'synthetic'); d = RPG::Cache.load_bitmap('', :synthetic); ok = a.equal?(b) && a.filename == 'synthetic' && c.equal?(d) && c.filename == 'synthetic' && !a.equal?(c); RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.picture('synthetic', 90); b = RPG::Cache.picture('synthetic', 90.0); c = RPG::Cache.tile('synthetic', 1); d = RPG::Cache.tile('synthetic', 1.0); e = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic', '90'); f = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic', 90); ok = a.equal?(b) && c.equal?(d) && e.equal?(f) && !a.equal?(e); RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.picture('synthetic', nil); b = RPG::Cache.picture('synthetic', 0); c = RPG::Cache.tile('synthetic', nil); d = RPG::Cache.tile('synthetic', 0); e = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic', nil); f = RPG::Cache.load_bitmap('Graphics/Pictures/', 'synthetic'); ok = a.equal?(b) && c.equal?(d) && e.equal?(f) && !a.equal?(c); RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.tile('synthetic', 1, 90); b = RPG::Cache.tile('synthetic', 1, 90.0); c = RPG::Cache.tile('synthetic', 1); d = RPG::Cache.tile('synthetic', 2, 90); e = RPG::Cache.tile('synthetic', 1, nil); ok = a.equal?(b) && !a.equal?(c) && !a.equal?(d) && e.equal?(c); RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; s = 'synthetic'; a = RPG::Cache.picture(s); s << 'X'; b = RPG::Cache.picture('synthetic'); c = RPG::Cache.picture(s); a.dispose; d = RPG::Cache.picture('synthetic'); ok = a.equal?(b) && !a.equal?(c) && !d.equal?(a) && !d.disposed? && d.equal?(RPG::Cache.picture('synthetic')); RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.picture('synthetic', 90.9); b = RPG::Cache.picture('synthetic', 90); c = RPG::Cache.picture('synthetic', -90); d = RPG::Cache.tile('synthetic', '1', '90'); e = RPG::Cache.tile('synthetic', 1, 90); ok = a.equal?(b) && !a.equal?(c) && d.equal?(e); RPG::Cache.clear; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "RPG::Cache.clear; a = RPG::Cache.animation('synthetic'); b = RPG::Cache.character('synthetic'); c = RPG::Cache.animation('synthetic', 90); d = RPG::Cache.animation('synthetic', 90.0); e = RPG::Cache.picture('', 90); f = RPG::Cache.tile(nil, 1, 90); ok = !a.equal?(b) && !a.equal?(c) && c.equal?(d) && e.equal?(RPG::Cache.empty_bitmap) && f.equal?(e); r1 = RPG::Cache.clear; r2 = RPG::Cache.clear; ok && r1.nil? && r2.nil? && a.disposed? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'zlib'; entries = [[1, 'First', Zlib::Deflate.deflate(" +
                    "'\$qr_bundle_value = 40; module QuestRubyBundleSynthetic; VALUE = 2; end')], " +
                    "[2, 'Second', Zlib::Deflate.deflate('\$qr_bundle_value += QuestRubyBundleSynthetic::VALUE')]]; " +
                    "n = QuestRuby::ScriptBundle.load_entries(entries); " +
                    "n == 2 && \$qr_bundle_value == 42 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'zlib'; begin; QuestRuby::ScriptBundle.load_entries(" +
                    "[[3, 'Broken', Zlib::Deflate.deflate(\"raise 'synthetic boom'\")]]); ok0 = false; " +
                    "rescue RGSSError => e; ok0 = e.message.include?('Broken') && " +
                    "e.cause.message == 'synthetic boom'; end; begin; " +
                    "QuestRuby::ScriptBundle.load_entries([[4, 'SyntaxBroken', " +
                    "Zlib::Deflate.deflate('def broken(')]]); ok1 = false; " +
                    "rescue RGSSError => e; ok1 = e.message.include?('SyntaxBroken') && " +
                    "e.cause.is_a?(SyntaxError); end; ok0 && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'zlib'; entries = [[5, 'FromFile', " +
                    "Zlib::Deflate.deflate('\$qr_bundle_value = 7')]]; " +
                    "save_data(entries, '${runtimeRoot.absolutePath}/questruby_scripts.synthetic'); " +
                    "n = QuestRuby::ScriptBundle.load_file(" +
                    "'${runtimeRoot.absolutePath}/questruby_scripts.synthetic'); " +
                    "File.delete('${runtimeRoot.absolutePath}/questruby_scripts.synthetic'); " +
                    "n == 1 && \$qr_bundle_value == 7 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'fileutils'; root = '${runtimeRoot.absolutePath}/questruby_gamefiles_synthetic'; " +
                    "FileUtils.rm_rf(root); FileUtils.mkdir_p(root + '/Data'); " +
                    "File.write(root + '/Data/Scripts.rxdata', 'x'); " +
                    "a = QuestRuby::GameFiles.resolve(root, 'data/scripts.rxdata'); " +
                    "b = QuestRuby::GameFiles.resolve(root, 'DATA\\\\SCRIPTS.RXDATA'); " +
                    "c = QuestRuby::GameFiles.resolve(root, 'Data/Missing.rxdata'); " +
                    "d = QuestRuby::GameFiles.resolve(root, '../outside'); " +
                    "e = QuestRuby::GameFiles.resolve(root, ''); " +
                    "f = QuestRuby::GameFiles.resolve(root, 'Data/'); " +
                    "g = QuestRuby::GameFiles.resolve(root + '/nope', 'Data'); FileUtils.rm_rf(root); " +
                    "a == root + '/Data/Scripts.rxdata' && b == a && c.nil? && d.nil? && e.nil? && f == root + '/Data' && g.nil? ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'zlib'; " +
                    "u = \"\$qr_utf8 = '\\xc3\\xa9'; \$qr_utf8_enc = \$qr_utf8.encoding.name\"; " +
                    "j = \"\$qr_sjis = '\\x82\\xa0'; \$qr_sjis_enc = \$qr_sjis.encoding.name\"; " +
                    "m = \"# encoding: ascii-8bit\\n\$qr_magic = '\\xc3\\xa9'; \$qr_magic_enc = \$qr_magic.encoding.name\"; " +
                    "entries = [[6, 'Utf8', Zlib::Deflate.deflate(u)], [7, 'Sjis', Zlib::Deflate.deflate(j)], [8, 'Magic', Zlib::Deflate.deflate(m)]]; " +
                    "n = QuestRuby::ScriptBundle.load_entries(entries); " +
                    "n == 3 && \$qr_utf8.bytes == [0xC3, 0xA9] && \$qr_utf8.length == 1 && \$qr_utf8_enc == 'UTF-8' && " +
                    "\$qr_sjis.bytes == [0x82, 0xA0] && \$qr_sjis_enc == 'Shift_JIS' && " +
                    "\$qr_magic.bytes == [0xC3, 0xA9] && \$qr_magic_enc == 'ASCII-8BIT' ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'fileutils'; require 'zlib'; root = '${runtimeRoot.absolutePath}/questruby_boot_synthetic'; " +
                    "FileUtils.rm_rf(root); FileUtils.mkdir_p(root + '/data'); " +
                    "entries = [[9, 'Boot', Zlib::Deflate.deflate('\$qr_boot_value = 42')]]; " +
                    "save_data(entries, root + '/data/scripts.rvdata2'); n = QuestRuby::Boot.load_game_scripts(root); " +
                    "begin; QuestRuby::Boot.load_game_scripts(root + '/empty'); ok0 = false; rescue RGSSError; ok0 = true; end; " +
                    "FileUtils.rm_rf(root); ok = n == 1 && \$qr_boot_value == 42 && ok0 && Graphics.width == 544 && Graphics.height == 416 && Graphics.frame_rate == 60 && Font.default_name == ['VL Gothic'] && Font.new.name == ['VL Gothic']; Graphics.resize_screen(640, 480); Graphics.frame_rate = 60; Font.default_name = nil; FileUtils.mkdir_p(root + '/data'); save_data(entries, root + '/data/scripts.rvdata'); QuestRuby::Boot.load_game_scripts(root); ok1 = Font.default_name == ['UmePlus Gothic'] && Graphics.width == 544; FileUtils.rm_rf(root); Graphics.resize_screen(640, 480); Font.default_name = nil; ok && ok1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'zlib'; def qr_png_chunk(t, d); [d.bytesize].pack('N') + t + d + [Zlib.crc32(t + d)].pack('N'); end; sig = [137, 80, 78, 71, 13, 10, 26, 10].pack('C*'); ihdr = [2, 4].pack('NN') + [8, 6, 0, 0, 0].pack('C*'); raw = [1, 255, 0, 0, 255, 1, 255, 0, 129, 2, 1, 0, 255, 0, 10, 21, 30, 168, 4, 100, 100, 101, 0, 100, 206, 226, 215, 3, 0, 10, 20, 209, 221, 45, 75, 209].pack('C*'); png = sig + qr_png_chunk('IHDR', ihdr) + qr_png_chunk('IDAT', Zlib::Deflate.deflate(raw)) + qr_png_chunk('IEND', ''); w, h, rows = QuestRuby::PngDecoder.decode(png); ok0 = w == 2 && h == 4 && rows == [[[255, 0, 0, 255], [0, 255, 0, 128]], [[0, 0, 255, 255], [10, 20, 30, 40]], [[100, 100, 100, 255], [200, 50, 0, 255]], [[50, 60, 70, 80], [90, 100, 110, 120]]]; ihdr2 = [1, 1].pack('NN') + [8, 3, 0, 0, 0].pack('C*'); png2 = sig + qr_png_chunk('IHDR', ihdr2) + qr_png_chunk('PLTE', [9, 8, 7].pack('C*')) + qr_png_chunk('tRNS', [128].pack('C*')) + qr_png_chunk('IDAT', Zlib::Deflate.deflate([0, 0].pack('C*'))) + qr_png_chunk('IEND', ''); ok1 = QuestRuby::PngDecoder.decode(png2) == [1, 1, [[[9, 8, 7, 128]]]]; begin; QuestRuby::PngDecoder.decode(png.byteslice(0, 20)); ok2 = false; rescue RGSSError; ok2 = true; end; ok0 && ok1 && ok2 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'fileutils'; require 'zlib'; def qr_png_chunk(t, d); [d.bytesize].pack('N') + t + d + [Zlib.crc32(t + d)].pack('N'); end; sig = [137, 80, 78, 71, 13, 10, 26, 10].pack('C*'); ihdr = [2, 1].pack('NN') + [8, 6, 0, 0, 0].pack('C*'); raw = [0, 255, 0, 0, 255, 0, 255, 0, 128].pack('C*'); png = sig + qr_png_chunk('IHDR', ihdr) + qr_png_chunk('IDAT', Zlib::Deflate.deflate(raw)) + qr_png_chunk('IEND', ''); root = '${runtimeRoot.absolutePath}/questruby_bitmap_synthetic'; FileUtils.rm_rf(root); FileUtils.mkdir_p(root + '/Graphics/Pictures'); File.binwrite(root + '/Graphics/Pictures/Title.PNG', png); QuestRuby.game_root = root; b = Bitmap.new('graphics/pictures/title'); c0 = b.get_pixel(0, 0); c1 = b.get_pixel(1, 0); ok0 = b.width == 2 && b.height == 1 && c0.red == 255 && c0.alpha == 255 && c1.green == 255 && c1.alpha == 128; m = Bitmap.new('Graphics/Pictures/Missing'); ok1 = m.width == 32 && m.height == 32 && m.get_pixel(0, 0).alpha == 0; RPG::Cache.clear; cb = RPG::Cache.load_bitmap('Graphics/Pictures/', 'title'); ok2 = cb.width == 2 && cb.height == 1; RPG::Cache.clear; File.binwrite(root + '/Graphics/Pictures/Photo.jpg', 'notajpeg'); begin; Bitmap.new('Graphics/Pictures/Photo.jpg'); ok3 = false; rescue RGSSError; ok3 = true; end; QuestRuby.game_root = nil; FileUtils.rm_rf(root); ok0 && ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "api = Win32API.new('kernel32', 'GetTickCount', '', 'i'); a = api.call; b = api.call; other = Win32API.new('kernel32', 'NoSuchFunc', '', 'i'); a.is_a?(Integer) && a >= 0 && b >= a && other.call(1, 'x') == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "sm = Win32API.new('user32', 'GetSystemMetrics', 'i', 'i'); sm.call(0) == Graphics.width && sm.call(1) == Graphics.height && sm.call(9999) == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "QuestRuby.input_source = -> { 1 << Input::LEFT }; Input.update; gk = Win32API.new('user32', 'GetAsyncKeyState', 'i', 'i'); ok = gk.call(0x25) == -32768 && gk.call(0x27) == 0 && gk.call(0x41) == 0; QuestRuby.input_source = nil; Input.update; ok && gk.call(0x25) == 0 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "buf = [0, 0].pack('l<l<'); gp = Win32API.new('user32', 'GetCursorPos', 'p', 'i'); sp = Win32API.new('user32', 'SetCursorPos', 'ii', 'i'); ok1 = sp.call(12, 34) == 1 && gp.call(buf) == 1 && buf.unpack('l<l<') == [12, 34]; sc = Win32API.new('user32', 'ScreenToClient', 'ip', 'i'); fw = Win32API.new('user32', 'FindWindowA', 'pp', 'i').call(nil, 'Game'); ok2 = sc.call(fw, buf) == 1 && buf.unpack('l<l<') == [12, 34] && fw != 0; QuestRuby.cursor_pos = [0, 0]; ok1 && ok2 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Win32API.new('user32', 'MessageBoxA', 'ippi', 'i').call(0, 'Synthetic', 'QuestRuby', 0) == 1 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "buf = [0, 0, 0, 0].pack('l<l<l<l<'); wr = Win32API.new('user32', 'GetWindowRect', 'ip', 'i'); ok1 = wr.call(1, buf) == 1 && buf.unpack('l<l<l<l<') == [0, 0, Graphics.width, Graphics.height]; cr = Win32API.new('user32', 'GetClientRect', 'ip', 'i'); ok2 = cr.call(1, buf) == 1 && buf.unpack('l<l<l<l<') == [0, 0, Graphics.width, Graphics.height] && wr.call(1, nil) == 0; ok3 = Win32API.new('user32', 'ShowWindow', 'ii', 'i').call(1, 5) == 1 && Win32API.new('user32', 'IsWindowVisible', 'i', 'i').call(1) == 1 && Win32API.new('user32', 'SetWindowTextA', 'ip', 'i').call(1, 'Synthetic') == 1 && Win32API.new('kernel32', 'GetModuleHandleA', 'p', 'i').call(nil) != 0 && Win32API.new('kernel32', 'Sleep', 'i', 'i').call(1) == 0; ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "st = Win32API.new('user32', 'SetWindowTextA', 'ip', 'i'); gt = Win32API.new('user32', 'GetWindowTextA', 'ipi', 'i'); buf = 'x' * 32; ok1 = st.call(1, 'Synthetic Title') == 1 && gt.call(1, buf, 32) == 15 && buf == 'Synthetic Title' && Win32API.new('user32', 'GetWindowTextLengthA', 'i', 'i').call(1) == 15 && gt.call(1, nil, 32) == 0; swl = Win32API.new('user32', 'SetWindowLongA', 'iii', 'i'); gwl = Win32API.new('user32', 'GetWindowLongA', 'ii', 'i'); ok2 = swl.call(1, -16, 12345) == 0 && gwl.call(1, -16) == 12345 && swl.call(1, -16, 678) == 12345 && gwl.call(1, -20) == 0; ok3 = Win32API.new('user32', 'IsWindow', 'i', 'i').call(1) == 1 && Win32API.new('user32', 'GetDesktopWindow', '', 'i').call != 0 && Win32API.new('user32', 'MoveWindow', 'iiiiii', 'i').call(1, 0, 0, Graphics.width, Graphics.height, 1) == 1; QuestRuby.window_title = nil; QuestRuby.window_long = nil; ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "qbuf = [0].pack('q<'); qpc = Win32API.new('kernel32', 'QueryPerformanceCounter', 'p', 'i'); qpf = Win32API.new('kernel32', 'QueryPerformanceFrequency', 'p', 'i'); ok1 = qpf.call(qbuf) == 1 && qbuf.unpack1('q<') == 1000000 && qpc.call(qbuf) == 1 && qbuf.unpack1('q<') > 0 && qpc.call(nil) == 0; ok2 = Win32API.new('winmm', 'timeBeginPeriod', 'i', 'i').call(1) == 0 && Win32API.new('winmm', 'timeEndPeriod', 'i', 'i').call(1) == 0; tbuf = ([0] * 8).pack('v8'); ok3 = Win32API.new('kernel32', 'GetLocalTime', 'p', 'i').call(tbuf) == 1 && tbuf.unpack('v8')[0] >= 2026 && tbuf.unpack('v8')[1].between?(1, 12) && Win32API.new('kernel32', 'GetSystemTime', 'p', 'i').call(nil) == 0; ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "path = '${runtimeRoot.absolutePath}/questruby_ini_synthetic.ini'; File.write(path, \"[Game]\\nTitle=Synthetic\\n\"); buf = 'x' * 64; api = Win32API.new('kernel32', 'GetPrivateProfileStringA', 'ppppip', 'i'); n = api.call('game', 'title', 'Def', buf, 64, path); w = Win32API.new('kernel32', 'WritePrivateProfileStringA', 'pppp', 'i'); ok = w.call('Game', 'Title', 'Changed', path); buf2 = 'x' * 64; api.call('Game', 'Title', 'Def', buf2, 64, path); File.delete(path); n == 9 && buf == 'Synthetic' && ok == 1 && buf2 == 'Changed' ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "buf = 'x' * 512; gcd = Win32API.new('kernel32', 'GetCurrentDirectoryA', 'ip', 'i'); ok1 = gcd.call(512, buf) == Dir.pwd.length && buf == Dir.pwd && gcd.call(0, nil) == Dir.pwd.length + 1; ok2 = Win32API.new('kernel32', 'GetVersion', '', 'i').call == 10 && Win32API.new('kernel32', 'GetCurrentProcessId', '', 'i').call == Process.pid && Win32API.new('kernel32', 'GetCurrentThreadId', '', 'i').call > 0; Win32API.new('kernel32', 'SetLastError', 'i', 'i').call(87); ok3 = Win32API.new('kernel32', 'GetLastError', '', 'i').call == 87; QuestRuby.last_win32_error = nil; ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'fileutils'; root = '${runtimeRoot.absolutePath}/questruby_win32_synthetic'; FileUtils.rm_rf(root); cd = Win32API.new('kernel32', 'CreateDirectoryA', 'pp', 'i'); gfa = Win32API.new('kernel32', 'GetFileAttributesA', 'p', 'i'); ok1 = cd.call(root, nil) == 1 && gfa.call(root) == 0x10 && gfa.call(root + '/missing') == -1; File.write(root + '/a.txt', 'synthetic'); cp = Win32API.new('kernel32', 'CopyFileA', 'ppi', 'i'); ok2 = cp.call(root + '/a.txt', root + '/b.txt', 1) == 1 && cp.call(root + '/a.txt', root + '/b.txt', 1) == 0 && File.read(root + '/b.txt') == 'synthetic' && gfa.call(root + '/b.txt') == 0x20; mv = Win32API.new('kernel32', 'MoveFileA', 'pp', 'i'); del = Win32API.new('kernel32', 'DeleteFileA', 'p', 'i'); ok3 = mv.call(root + '/b.txt', root + '/c.txt') == 1 && del.call(root + '/a.txt') == 1 && del.call(root + '/c.txt') == 1 && Win32API.new('kernel32', 'RemoveDirectoryA', 'p', 'i').call(root) == 1; ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "buf = 'x' * 64; sev = Win32API.new('kernel32', 'SetEnvironmentVariableA', 'pp', 'i'); gev = Win32API.new('kernel32', 'GetEnvironmentVariableA', 'ppi', 'i'); ok1 = sev.call('QUESTRUBY_SYNTHETIC', 'yes') == 1 && gev.call('QUESTRUBY_SYNTHETIC', buf, 64) == 3 && buf == 'yes'; sev.call('QUESTRUBY_SYNTHETIC', nil); buf2 = 'x' * 64; ok1 = ok1 && gev.call('QUESTRUBY_SYNTHETIC', buf2, 64) == 0; ubuf = 'x' * 64; ok2 = Win32API.new('advapi32', 'GetUserNameA', 'pp', 'i').call(ubuf, nil) == 1 && ubuf == 'Player' && Win32API.new('shell32', 'ShellExecuteA', 'pppppi', 'i').call(0, 'open', 'https://example.invalid', nil, nil, 1) > 32; hbuf = [0].pack('l<'); ok3 = Win32API.new('advapi32', 'RegCreateKeyExA', 'ppippppp', 'i').call(0, 'Software\\\\QuestRubySynthetic', 0, nil, 0, 0, nil, hbuf) == 0 && hbuf.unpack1('l<') == 1; Win32API.new('advapi32', 'RegSetValueExA', 'ipiipp', 'i').call(1, 'Synthetic', 0, 1, 'stored', 7); vbuf = 'x' * 64; ok3 = ok3 && Win32API.new('advapi32', 'RegQueryValueExA', 'ippppp', 'i').call(1, 'Synthetic', nil, nil, vbuf, nil) == 0 && vbuf == 'stored' && Win32API.new('advapi32', 'RegQueryValueExA', 'ippppp', 'i').call(1, 'Missing', nil, nil, vbuf, nil) == 2; QuestRuby.registry_store = nil; ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "dst = 'x' * 8; Win32API.new('kernel32', 'RtlMoveMemory', 'ppi', 'i').call(dst, [513].pack('l<'), 4); ok1 = dst.unpack1('l<') == 513; zdst = 'x' * 4; Win32API.new('kernel32', 'RtlMoveMemory', 'pii', 'i').call(zdst, 12345, 4); ok1 = ok1 && zdst == \"\\x00\\x00\\x00\\x00\"; mdst = 'x' * 3; Win32API.new('msvcrt', 'memset', 'pii', 'i').call(mdst, 65, 3); ok2 = mdst == 'AAA' && Win32API.new('msvcrt', 'memcmp', 'ppi', 'i').call('abc', 'abd', 2) == 0 && Win32API.new('msvcrt', 'memcmp', 'ppi', 'i').call('abc', 'abd', 3) < 0; sbuf = 'x' * 16; ok3 = Win32API.new('kernel32', 'lstrcpyA', 'pp', 'i').call(sbuf, 'Syn') == 1 && Win32API.new('kernel32', 'lstrcatA', 'pp', 'i').call(sbuf, 'thetic') == 1 && sbuf == 'Synthetic' && Win32API.new('kernel32', 'lstrlenA', 'p', 'i').call(sbuf) == 9 && Win32API.new('kernel32', 'lstrcmpiA', 'pp', 'i').call('Game', 'game') == 0 && Win32API.new('kernel32', 'GetACP', '', 'i').call == 932 && Win32API.new('kernel32', 'IsDBCSLeadByte', 'i', 'i').call(0x82) == 1 && Win32API.new('kernel32', 'IsDBCSLeadByte', 'i', 'i').call(0x41) == 0; wbuf = 'x' * 16; n = Win32API.new('kernel32', 'MultiByteToWideChar', 'iippii', 'i').call(65001, 0, 'AB', -1, wbuf, 8); abuf = 'x' * 16; m = Win32API.new('kernel32', 'WideCharToMultiByte', 'iippiipp', 'i').call(65001, 0, wbuf, n, abuf, 16, nil, nil); ok4 = n == 2 && wbuf == \"A\\x00B\\x00\" && m == 2 && abuf == 'AB'; ok1 && ok2 && ok3 && ok4 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('gdi32', 'GetDeviceCaps', 'ii', 'i').call(1, 8) == Graphics.width && Win32API.new('gdi32', 'GetDeviceCaps', 'ii', 'i').call(1, 88) == 96 && Win32API.new('gdi32', 'GetDeviceCaps', 'ii', 'i').call(1, 9999) == 0; rbuf = [0, 0, 0, 0].pack('l<l<l<l<'); ok2 = Win32API.new('user32', 'SystemParametersInfoA', 'iipi', 'i').call(0x30, 0, rbuf, 0) == 1 && rbuf.unpack('l<l<l<l<') == [0, 0, Graphics.width, Graphics.height]; sbuf = 'x' * 64; ok3 = Win32API.new('kernel32', 'GetSystemDirectoryA', 'pi', 'i').call(sbuf, 64) == 7 && sbuf == '/system' && Win32API.new('kernel32', 'GetDriveTypeA', 'p', 'i').call('C:') == 3; fbuf = [0].pack('q<'); ok3 = ok3 && Win32API.new('kernel32', 'GetDiskFreeSpaceExA', 'pppp', 'i').call(nil, fbuf, nil, nil) == 1 && fbuf.unpack1('q<') > 0; cbuf = [1, 2, 30, 40].pack('l<l<l<l<'); Win32API.new('user32', 'ClipCursor', 'p', 'i').call(cbuf); gbuf = [0, 0, 0, 0].pack('l<l<l<l<'); ok4 = Win32API.new('user32', 'GetClipCursor', 'p', 'i').call(gbuf) == 1 && gbuf.unpack('l<l<l<l<') == [1, 2, 30, 40] && Win32API.new('user32', 'SetCapture', 'i', 'i').call(1) == 0 && Win32API.new('user32', 'GetCapture', '', 'i').call == 1 && Win32API.new('user32', 'ReleaseCapture', '', 'i').call == 1; h1 = Win32API.new('gdi32', 'CreateFontIndirectA', 'p', 'i').call(nil); h2 = Win32API.new('gdi32', 'CreateSolidBrush', 'i', 'i').call(255); ok5 = h1 > 0 && h2 > h1 && Win32API.new('gdi32', 'SelectObject', 'ii', 'i').call(1, h1) == 1 && Win32API.new('gdi32', 'SelectObject', 'ii', 'i').call(1, h2) == h1 && Win32API.new('gdi32', 'DeleteObject', 'i', 'i').call(h1) == 1; Win32API.new('gdi32', 'SetTextColor', 'ii', 'i').call(1, 0x112233); ok5 = ok5 && Win32API.new('gdi32', 'GetTextColor', 'i', 'i').call(1) == 0x112233; QuestRuby.clip_cursor = nil; QuestRuby.capture_window = nil; QuestRuby.gdi_selected = nil; QuestRuby.gdi_text_color = nil; ok1 && ok2 && ok3 && ok4 && ok5 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "r = [0, 0, 0, 0].pack('l<l<l<l<'); ok1 = Win32API.new('user32', 'SetRect', 'piiii', 'i').call(r, 10, 20, 110, 70) == 1 && r.unpack('l<l<l<l<') == [10, 20, 110, 70] && Win32API.new('user32', 'PtInRect', 'pii', 'i').call(r, 10, 20) == 1 && Win32API.new('user32', 'PtInRect', 'pii', 'i').call(r, 110, 70) == 0; Win32API.new('user32', 'OffsetRect', 'pii', 'i').call(r, 5, -5); Win32API.new('user32', 'InflateRect', 'pii', 'i').call(r, 5, 5); ok2 = r.unpack('l<l<l<l<') == [10, 10, 120, 70]; a = [0, 0, 50, 50].pack('l<l<l<l<'); b = [25, 25, 75, 75].pack('l<l<l<l<'); d = [0, 0, 0, 0].pack('l<l<l<l<'); ok3 = Win32API.new('user32', 'IntersectRect', 'ppp', 'i').call(d, a, b) == 1 && d.unpack('l<l<l<l<') == [25, 25, 50, 50] && Win32API.new('user32', 'UnionRect', 'ppp', 'i').call(d, a, b) == 1 && d.unpack('l<l<l<l<') == [0, 0, 75, 75]; e = [0, 0, 0, 0].pack('l<l<l<l<'); Win32API.new('user32', 'SetRectEmpty', 'p', 'i').call(e); ok4 = Win32API.new('user32', 'IsRectEmpty', 'p', 'i').call(e) == 1 && Win32API.new('user32', 'CopyRect', 'pp', 'i').call(e, a) == 1 && Win32API.new('user32', 'EqualRect', 'pp', 'i').call(e, a) == 1; kb = 'x' * 256; QuestRuby.input_source = -> { 1 << Input::LEFT }; Input.update; ok5 = Win32API.new('user32', 'GetKeyboardState', 'p', 'i').call(kb) == 1 && kb.getbyte(0x25) == 0x80 && kb.getbyte(0x27) == 0; QuestRuby.input_source = nil; Input.update; ok6 = Win32API.new('user32', 'SetFocus', 'i', 'i').call(1) == 0 && Win32API.new('user32', 'GetFocus', '', 'i').call == 1 && Win32API.new('user32', 'VkKeyScanA', 'i', 'i').call(65) == 65 && Win32API.new('user32', 'MapVirtualKeyA', 'ii', 'i').call(0x25, 0) == 0x25; QuestRuby.focus_window = nil; ok1 && ok2 && ok3 && ok4 && ok5 && ok6 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Win32API.new('kernel32', 'SetEnvironmentVariableA', 'pp', 'i').call('QUESTRUBY_SYNTHETIC', 'yes'); buf = 'x' * 64; ok1 = Win32API.new('kernel32', 'ExpandEnvironmentStringsA', 'ppi', 'i').call('%QUESTRUBY_SYNTHETIC%/x', buf, 64) == 6 && buf == 'yes/x'; Win32API.new('kernel32', 'SetEnvironmentVariableA', 'pp', 'i').call('QUESTRUBY_SYNTHETIC', nil); pbuf = 'x' * 64; ok2 = Win32API.new('kernel32', 'GetShortPathNameA', 'ppi', 'i').call('Graphics/Pictures', pbuf, 64) == 17 && pbuf == 'Graphics/Pictures' && Win32API.new('kernel32', 'GetLongPathNameA', 'ppi', 'i').call('Graphics/Pictures', nil, 0) == 18; ok3 = Win32API.new('kernel32', 'GetLogicalDrives', '', 'i').call == 4 && Win32API.new('user32', 'GetDoubleClickTime', '', 'i').call == 500 && Win32API.new('user32', 'GetCaretBlinkTime', '', 'i').call == 530; ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "cm = Win32API.new('kernel32', 'CreateMutexA', 'pip', 'i'); h1 = cm.call(nil, 0, 'QuestRubySynthetic'); ok1 = h1 > 0 && Win32API.new('kernel32', 'GetLastError', '', 'i').call == 0 && cm.call(nil, 0, 'QuestRubySynthetic') == h1 && Win32API.new('kernel32', 'GetLastError', '', 'i').call == 183 && Win32API.new('kernel32', 'OpenMutexA', 'pip', 'i').call(0, 0, 'QuestRubySynthetic') == h1 && Win32API.new('kernel32', 'OpenMutexA', 'pip', 'i').call(0, 0, 'MissingSynthetic') == 0 && Win32API.new('kernel32', 'ReleaseMutex', 'i', 'i').call(h1) == 1; ev = Win32API.new('kernel32', 'CreateEventA', 'piip', 'i').call(nil, 0, 0, 'QuestRubyEvent'); ok2 = ev > 0 && Win32API.new('kernel32', 'SetEvent', 'i', 'i').call(ev) == 1 && Win32API.new('kernel32', 'WaitForSingleObject', 'ii', 'i').call(ev, 0) == 0 && Win32API.new('kernel32', 'CloseHandle', 'i', 'i').call(ev) == 1; ok3 = Win32API.new('kernel32', 'LoadLibraryA', 'p', 'i').call('synthetic.dll') != 0 && Win32API.new('kernel32', 'GetProcAddress', 'ip', 'i').call(1, 'Synthetic') != 0 && Win32API.new('kernel32', 'FreeLibrary', 'i', 'i').call(1) == 1; ok4 = Win32API.new('user32', 'SetTimer', 'iiip', 'i').call(1, 7, 100, nil) == 7 && Win32API.new('user32', 'KillTimer', 'ii', 'i').call(1, 7) == 1 && Win32API.new('user32', 'PostMessageA', 'iiii', 'i').call(1, 0, 0, 0) == 1; ok5 = Win32API.new('user32', 'IsWindowEnabled', 'i', 'i').call(1) == 1 && Win32API.new('user32', 'EnableWindow', 'ii', 'i').call(1, 0) == 1 && Win32API.new('user32', 'IsWindowEnabled', 'i', 'i').call(1) == 0 && Win32API.new('user32', 'EnableWindow', 'ii', 'i').call(1, 1) == 0 && Win32API.new('kernel32', 'GetUserDefaultLCID', '', 'i').call == 1033; QuestRuby.mutex_store = nil; QuestRuby.event_store = nil; QuestRuby.window_enabled = nil; QuestRuby.last_win32_error = nil; ok1 && ok2 && ok3 && ok4 && ok5 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "require 'fileutils'; root = 'questruby_find_synthetic'; FileUtils.rm_rf(root); Dir.mkdir(root); File.write(root + '/a.txt', 'x'); File.write(root + '/b.txt', 'y'); buf = 'x' * 320; h = Win32API.new('kernel32', 'FindFirstFileA', 'pp', 'i').call(root + '/*.txt', buf); ok1 = h > 0 && buf.unpack1('V') == 0x20 && buf[44, 260].split(\"\\x00\")[0] == 'a.txt'; ok2 = Win32API.new('kernel32', 'FindNextFileA', 'ip', 'i').call(h, buf) == 1 && buf[44, 260].split(\"\\x00\")[0] == 'b.txt' && Win32API.new('kernel32', 'FindNextFileA', 'ip', 'i').call(h, buf) == 0 && Win32API.new('kernel32', 'FindClose', 'i', 'i').call(h) == 1 && Win32API.new('kernel32', 'FindFirstFileA', 'pp', 'i').call(root + '/*.missing', buf) == -1; FileUtils.rm_rf(root); QuestRuby.find_store = nil; ok1 && ok2 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "path = 'questruby_file_synthetic.bin'; File.delete(path) if File.exist?(path); cf = Win32API.new('kernel32', 'CreateFileA', 'piiipii', 'i'); h = cf.call(path, 0x40000000, 0, nil, 2, 0, 0); nbuf = [0].pack('V'); ok1 = h > 0 && Win32API.new('kernel32', 'WriteFile', 'ipipp', 'i').call(h, 'Synthetic', 9, nbuf, nil) == 1 && nbuf.unpack1('V') == 9 && Win32API.new('kernel32', 'GetFileSize', 'ip', 'i').call(h, nil) == 9; ok2 = Win32API.new('kernel32', 'SetFilePointer', 'ipii', 'i').call(h, 0, nil, 0) == 0; buf = 'x' * 16; ok2 = ok2 && Win32API.new('kernel32', 'ReadFile', 'ipipp', 'i').call(h, buf, 9, nbuf, nil) == 1 && buf == 'Synthetic' && nbuf.unpack1('V') == 9; ok3 = Win32API.new('kernel32', 'FlushFileBuffers', 'i', 'i').call(h) == 1 && Win32API.new('kernel32', 'CloseHandle', 'i', 'i').call(h) == 1 && cf.call('questruby_missing_synthetic.bin', 0x80000000, 0, nil, 3, 0, 0) == -1; File.delete(path); QuestRuby.file_handle_store = nil; ok4 = Win32API.new('user32', 'PeekMessageA', 'ipiii', 'i').call(nil, 0, 0, 0, 0) == 0 && Win32API.new('user32', 'RegisterClassA', 'p', 'i').call(nil) != 0; cbuf = 'x' * 32; ok4 = ok4 && Win32API.new('user32', 'GetClassNameA', 'ipi', 'i').call(1, cbuf, 32) == 15 && cbuf == 'QuestRubyWindow'; pbuf = [0].pack('V'); ok5 = Win32API.new('user32', 'GetWindowThreadProcessId', 'ip', 'i').call(1, pbuf) == Process.pid && pbuf.unpack1('V') == Process.pid && Win32API.new('user32', 'IsWindowUnicode', 'i', 'i').call(1) == 0; ok1 && ok2 && ok3 && ok4 && ok5 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('user32', 'OpenClipboard', 'i', 'i').call(0) == 1 && Win32API.new('user32', 'EmptyClipboard', '', 'i').call == 1 && Win32API.new('user32', 'IsClipboardFormatAvailable', 'i', 'i').call(1) == 0 && Win32API.new('user32', 'SetClipboardData', 'ip', 'i').call(1, 'Synthetic') == 1 && Win32API.new('user32', 'IsClipboardFormatAvailable', 'i', 'i').call(1) == 1 && Win32API.new('user32', 'GetClipboardData', 'i', 'p').call(1) == 'Synthetic' && Win32API.new('user32', 'CountClipboardFormats', '', 'i').call == 1; ga = Win32API.new('kernel32', 'GlobalAlloc', 'ii', 'i'); h = ga.call(0, 16); ok2 = h > 0 && Win32API.new('kernel32', 'GlobalSize', 'i', 'i').call(h) == 16; gbuf = Win32API.new('kernel32', 'GlobalLock', 'i', 'p').call(h); gbuf.replace('Hello'); ok2 = ok2 && Win32API.new('user32', 'SetClipboardData', 'ii', 'i').call(1, h) == 1 && Win32API.new('user32', 'GetClipboardData', 'i', 'p').call(1) == 'Hello' && Win32API.new('kernel32', 'GlobalUnlock', 'i', 'i').call(h) == 1 && Win32API.new('kernel32', 'GlobalFree', 'i', 'i').call(h) == 0 && Win32API.new('kernel32', 'GlobalSize', 'i', 'i').call(h) == 0; QuestRuby.clipboard_text = nil; QuestRuby.global_memory_store = nil; buf = 'x' * 512; n = Win32API.new('kernel32', 'GetFullPathNameA', 'pipp', 'i').call('synthetic.txt', 512, buf, nil); ok3 = n == buf.length && buf.end_with?('/synthetic.txt'); abuf = 'x' * 36; ok4 = Win32API.new('kernel32', 'GetFileAttributesExA', 'pip', 'i').call('.', 0, abuf) == 1 && abuf.unpack1('V') == 0x10 && Win32API.new('kernel32', 'GetFileAttributesExA', 'pip', 'i').call('questruby_missing_synthetic', 0, abuf) == 0; ok5 = Win32API.new('kernel32', 'SearchPathA', 'pppipp', 'i').call(nil, 'questruby_missing_synthetic', '.txt', 512, buf, nil) == 0; dbuf = 'x' * 16; ok5 = ok5 && Win32API.new('kernel32', 'GetLogicalDriveStringsA', 'ip', 'i').call(16, dbuf) == 4 && dbuf.start_with?('C:\\\\'); vbuf = 'x' * 64; sbuf = [0].pack('V'); mbuf = [0].pack('V'); fbuf = [0].pack('V'); fsbuf = 'x' * 64; ok5 = ok5 && Win32API.new('kernel32', 'GetVolumeInformationA', 'pipppppi', 'i').call(nil, vbuf, 64, sbuf, mbuf, fbuf, fsbuf, 64) == 1 && vbuf == 'QuestRuby' && fsbuf == 'QuestRubyFS' && mbuf.unpack1('V') == 255; ok6 = Win32API.new('kernel32', 'FormatMessageA', 'ipiiipi', 'i').call(0, nil, 5, 0, buf, 64, nil) == 7 && buf == 'Error 5' && Win32API.new('kernel32', 'IsDebuggerPresent', '', 'i').call == 0; sibuf = 'x' * 64; Win32API.new('kernel32', 'GetSystemInfo', 'p', 'i').call(sibuf); ok6 = ok6 && sibuf.unpack1('v') == 12; gmbuf = 'x' * 64; ok6 = ok6 && Win32API.new('kernel32', 'GlobalMemoryStatusEx', 'p', 'i').call(gmbuf) == 1 && gmbuf[8, 8].unpack1('Q') > 0; dhbuf = [0].pack('V'); ebuf = [0].pack('V'); ok7 = Win32API.new('kernel32', 'DuplicateHandle', 'iiiipiii', 'i').call(1, 1, 1, 1, dhbuf, 0, 0, 0) == 1 && Win32API.new('kernel32', 'GetExitCodeProcess', 'ip', 'i').call(1, ebuf) == 1 && ebuf.unpack1('V') == 259 && Win32API.new('kernel32', 'TerminateProcess', 'ii', 'i').call(1, 0) == 0 && Win32API.new('kernel32', 'OpenProcess', 'iii', 'i').call(0, 0, 1) > 0; ok1 && ok2 && ok3 && ok4 && ok5 && ok6 && ok7 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('kernel32', 'GetTickCount64', '', 'i').call > 0 && Win32API.new('kernel32', 'GetCurrentProcess', '', 'i').call == -1 && Win32API.new('kernel32', 'GetCurrentThread', '', 'i').call == -2 && Win32API.new('kernel32', 'GetPriorityClass', 'i', 'i').call(-1) == 0x20 && Win32API.new('kernel32', 'SetPriorityClass', 'ii', 'i').call(-1, 0x20) == 1; s = 'Synthetic'; ok2 = Win32API.new('user32', 'CharUpperA', 'p', 'p').call(s) == 'SYNTHETIC' && Win32API.new('user32', 'CharLowerBuffA', 'pi', 'i').call(s, 3) == 3 && s == 'synTHETIC'; st = [2020, 1, 6, 2, 13, 0, 0, 0].pack('v8'); ft = 'x' * 8; st2 = 'x' * 16; ok3 = Win32API.new('kernel32', 'SystemTimeToFileTime', 'pp', 'i').call(st, ft) == 1 && ft.unpack1('Q<') > 0 && Win32API.new('kernel32', 'FileTimeToSystemTime', 'pp', 'i').call(ft, st2) == 1 && st2.unpack('v8')[0, 4] == [2020, 1, 4, 2]; nowft = 'x' * 8; Win32API.new('kernel32', 'GetSystemTimeAsFileTime', 'p', 'i').call(nowft); ok3 = ok3 && nowft.unpack1('Q<') > ft.unpack1('Q<'); path = 'questruby_sem_synthetic.bin'; File.write(path, '12345'); h = Win32API.new('kernel32', 'CreateFileA', 'piiipii', 'i').call(path, 0x80000000, 0, nil, 3, 0, 0); sz = [0].pack('q<'); ok4 = h > 0 && Win32API.new('kernel32', 'GetFileSizeEx', 'ip', 'i').call(h, sz) == 1 && sz.unpack1('q<') == 5 && Win32API.new('kernel32', 'CloseHandle', 'i', 'i').call(h) == 1; File.delete(path); QuestRuby.file_handle_store = nil; sem = Win32API.new('kernel32', 'CreateSemaphoreA', 'piip', 'i').call(nil, 1, 2, 'QuestRubySem'); prev = [0].pack('l<'); ok5 = sem > 0 && Win32API.new('kernel32', 'OpenSemaphoreA', 'pip', 'i').call(0, 0, 'QuestRubySem') == sem && Win32API.new('kernel32', 'ReleaseSemaphore', 'iip', 'i').call(sem, 1, prev) == 1 && prev.unpack1('l<') == 1; QuestRuby.semaphore_store = nil; dbuf = 'x' * 32; ok6 = Win32API.new('kernel32', 'GetDateFormatA', 'iippip', 'i').call(0, 0, nil, nil, dbuf, 32) == 11 && dbuf.match?(/\\A\\d{4}-\\d{2}-\\d{2}\\z/) && Win32API.new('kernel32', 'GetLocaleInfoA', 'iipi', 'i').call(0, 0, dbuf, 32) == 6 && dbuf == 'en-US'; ok1 && ok2 && ok3 && ok4 && ok5 && ok6 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('kernel32', 'GetModuleHandleA', 'p', 'i').call(nil) == 0x400000 && Win32API.new('kernel32', 'GetModuleHandleA', 'p', 'i').call('kernel32') > 0 && Win32API.new('kernel32', 'GetCommandLineA', '', 'p').call == 'QuestRuby'; vbuf = [156].pack('V') + ('x' * 152); ok2 = Win32API.new('kernel32', 'GetVersionExA', 'p', 'i').call(vbuf) == 1 && vbuf.unpack('V5')[1, 3] == [6, 1, 7601]; cbuf = 'x' * 32; sz = [32].pack('V'); ok3 = Win32API.new('kernel32', 'GetComputerNameA', 'pp', 'i').call(cbuf, sz) == 1 && cbuf == 'QuestRuby' && sz.unpack1('V') == 9 && Win32API.new('kernel32', 'GetWindowsDirectoryA', 'pi', 'i').call(cbuf, 32) == 10 && cbuf == 'C:\\\\Windows'; ok4 = Win32API.new('kernel32', 'MulDiv', 'iii', 'i').call(10, 3, 4) == 8 && Win32API.new('kernel32', 'MulDiv', 'iii', 'i').call(1, 1, 0) == -1; fa = [132223104000000000].pack('Q<'); fb = [132223104010000000].pack('Q<'); ok5 = Win32API.new('kernel32', 'CompareFileTime', 'pp', 'i').call(fa, fb) == -1 && Win32API.new('kernel32', 'CompareFileTime', 'pp', 'i').call(fb, fa) == 1 && Win32API.new('kernel32', 'CompareFileTime', 'pp', 'i').call(fa, fa) == 0; lt = 'x' * 8; ut = 'x' * 8; ok6 = Win32API.new('kernel32', 'LocalFileTimeToFileTime', 'pp', 'i').call(fb, lt) == 1 && Win32API.new('kernel32', 'FileTimeToLocalFileTime', 'pp', 'i').call(lt, ut) == 1 && ut.unpack1('Q<') == 132223104010000000; tz = 'x' * 172; ok7 = Win32API.new('kernel32', 'GetTimeZoneInformation', 'p', 'i').call(tz) == 1 && tz.length == 172; dst = 'x' * 16; ok8 = Win32API.new('kernel32', 'lstrcpynA', 'ppi', 'p').call(dst, 'Synthetic', 4) == 'Syn' && dst == 'Syn'; (ok1 ? 1 : 0) + (ok2 ? 2 : 0) + (ok3 ? 4 : 0) + (ok4 ? 8 : 0) + (ok5 ? 16 : 0) + (ok6 ? 32 : 0) + (ok7 ? 64 : 0) + (ok8 ? 128 : 0)",
                255L,
            )
            assertEval(
                engine,
                "tbuf = 'x' * 260; uniq = Win32API.new('kernel32', 'GetTempFileNameA', 'ppip', 'i').call('.', 'qr', 777, tbuf); ok1 = uniq == 777 && File.exist?(tbuf) && tbuf.end_with?('qr777.tmp'); File.delete(tbuf) if File.exist?(tbuf); ok1 = ok1 && Win32API.new('shlwapi', 'PathFileExistsA', 'p', 'i').call('.') == 1 && Win32API.new('shlwapi', 'PathFileExistsA', 'p', 'i').call('questruby_missing_synthetic') == 0 && Win32API.new('shlwapi', 'PathIsDirectoryA', 'p', 'i').call('.') == 0x10; path = 'questruby_ft_synthetic.bin'; File.write(path, 'x'); h = Win32API.new('kernel32', 'CreateFileA', 'piiipii', 'i').call(path, 0x80000000, 0, nil, 3, 0, 0); cb = 'x' * 8; ab = 'x' * 8; wb = 'x' * 8; ok2 = h > 0 && Win32API.new('kernel32', 'GetFileTime', 'ippp', 'i').call(h, cb, ab, wb) == 1 && wb.unpack1('Q<') > 0; st = [2020, 1, 2, 4, 3, 4, 6, 0].pack('v8'); ft = 'x' * 8; Win32API.new('kernel32', 'SystemTimeToFileTime', 'pp', 'i').call(st, ft); db = 'x' * 2; tb = 'x' * 2; ok3 = Win32API.new('kernel32', 'FileTimeToDosDateTime', 'ppp', 'i').call(ft, db, tb) == 1; ft2 = 'x' * 8; ok3 = ok3 && Win32API.new('kernel32', 'DosDateTimeToFileTime', 'iip', 'i').call(db.unpack1('v'), tb.unpack1('v'), ft2) == 1 && ft2.unpack1('Q<') == ft.unpack1('Q<'); ok2 = ok2 && Win32API.new('kernel32', 'SetFileTime', 'ippp', 'i').call(h, nil, nil, ft) == 1 && Win32API.new('kernel32', 'CloseHandle', 'i', 'i').call(h) == 1; File.delete(path); QuestRuby.file_handle_store = nil; ok4 = Win32API.new('kernel32', 'GetStdHandle', 'i', 'i').call(-11) == 0x11 && Win32API.new('kernel32', 'GetStdHandle', 'i', 'i').call(99) == 0 && Win32API.new('kernel32', 'AllocConsole', '', 'i').call == 1 && Win32API.new('kernel32', 'SetConsoleTitleA', 'p', 'i').call('Synthetic') == 1; cbuf = 'x' * 32; ok4 = ok4 && Win32API.new('kernel32', 'GetConsoleTitleA', 'pi', 'i').call(cbuf, 32) == 9 && cbuf == 'Synthetic' && Win32API.new('kernel32', 'GetConsoleOutputCP', '', 'i').call == 65001; QuestRuby.console_title = nil; sib = 'x' * 68; ok5 = Win32API.new('kernel32', 'GetStartupInfoA', 'p', 'i').call(sib) == 1 && sib.unpack1('V') == 68 && sib.length == 68; Win32API.new('kernel32', 'SetEnvironmentVariableA', 'pp', 'i').call('QUESTRUBY_SYNTHETIC', 'yes'); ok5 = ok5 && Win32API.new('kernel32', 'GetEnvironmentStringsA', '', 'p').call.include?('QUESTRUBY_SYNTHETIC=yes') && Win32API.new('kernel32', 'FreeEnvironmentStringsA', 'p', 'i').call(nil) == 1; Win32API.new('kernel32', 'SetEnvironmentVariableA', 'pp', 'i').call('QUESTRUBY_SYNTHETIC', nil); pb = 'x' * 8; ok6 = Win32API.new('kernel32', 'GetProcessTimes', 'ipppp', 'i').call(-1, pb, pb, pb, pb) == 1 && Win32API.new('kernel32', 'GetSystemTimes', 'ppp', 'i').call(pb, pb, pb) == 1 && Win32API.new('kernel32', 'CreateProcessA', 'pp', 'i').call(nil, 'synthetic') == 0; ok1 && ok2 && ok3 && ok4 && ok5 && ok6 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "p = 'Graphics/Pictures/Photo.png'; ok1 = Win32API.new('shlwapi', 'PathFindExtensionA', 'p', 'p').call(p) == '.png' && Win32API.new('shlwapi', 'PathFindFileNameA', 'p', 'p').call(p) == 'Photo.png'; q = p.dup; ok1 = ok1 && Win32API.new('shlwapi', 'PathRemoveExtensionA', 'p', 'i').call(q) == 1 && q == 'Graphics/Pictures/Photo' && Win32API.new('shlwapi', 'PathRemoveFileSpecA', 'p', 'i').call(q) == 1 && q == 'Graphics/Pictures'; buf = 'x' * 64; ok2 = Win32API.new('shlwapi', 'PathCombineA', 'ppp', 'p').call(buf, 'Graphics', 'Pictures') == 'Graphics/Pictures' && Win32API.new('shlwapi', 'PathAppendA', 'pp', 'i').call(buf, 'Photo.png') == 1 && buf == 'Graphics/Pictures/Photo.png'; Win32API.new('shlwapi', 'PathStripPathA', 'p', 'i').call(buf); ok2 = ok2 && buf == 'Photo.png'; ok3 = Win32API.new('user32', 'IsCharAlphaA', 'i', 'i').call(65) == 1 && Win32API.new('user32', 'IsCharAlphaA', 'i', 'i').call(53) == 0 && Win32API.new('user32', 'IsCharAlphaNumericA', 'i', 'i').call(53) == 1 && Win32API.new('user32', 'IsCharLowerA', 'i', 'i').call(97) == 1 && Win32API.new('user32', 'IsCharUpperA', 'i', 'i').call(97) == 0; ok3 = ok3 && Win32API.new('user32', 'CharNextA', 'p', 'p').call('abc') == 'bc' && Win32API.new('user32', 'CharPrevA', 'pp', 'p').call('a', 'abc') == 'ab'; ok1 && ok2 && ok3 ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "ok1 = Win32API.new('user32', 'SetDoubleClickTime', 'i', 'i').call(400) == 1 && Win32API.new('user32', 'GetDoubleClickTime', '', 'i').call == 400 && Win32API.new('user32', 'SetCaretBlinkTime', 'i', 'i').call(600) == 1 && Win32API.new('user32', 'GetCaretBlinkTime', '', 'i').call == 600; QuestRuby.double_click_time = nil; QuestRuby.caret_blink_time = nil; m1 = Win32API.new('user32', 'RegisterWindowMessageA', 'p', 'i').call('QuestRubySynthetic'); ok2 = m1 >= 0xC000 && Win32API.new('user32', 'RegisterWindowMessageA', 'p', 'i').call('QuestRubySynthetic') == m1 && Win32API.new('user32', 'GetMessageTime', '', 'i').call >= 0 && Win32API.new('user32', 'GetQueueStatus', 'i', 'i').call(0) == 0; QuestRuby.window_message_store = nil; QuestRuby.cursor_pos = [3, 4]; ok2 = ok2 && Win32API.new('user32', 'GetMessagePos', '', 'i').call == ((4 << 16) | 3); QuestRuby.cursor_pos = nil; ok3 = Win32API.new('user32', 'SwapMouseButton', 'i', 'i').call(1) == 0 && Win32API.new('user32', 'SwapMouseButton', 'i', 'i').call(0) == 1; QuestRuby.mouse_swapped = nil; cbuf = [0, 0].pack('l<l<'); ok3 = ok3 && Win32API.new('user32', 'SetCaretPos', 'ii', 'i').call(7, 9) == 1 && Win32API.new('user32', 'GetCaretPos', 'p', 'i').call(cbuf) == 1 && cbuf.unpack('l<l<') == [7, 9] && Win32API.new('user32', 'ShowCaret', 'i', 'i').call(1) == 1; QuestRuby.caret_pos = nil; buf = 'x' * 64; ok4 = Win32API.new('kernel32', 'WriteProfileStringA', 'ppp', 'i').call('Game', 'Level', '7') == 1 && Win32API.new('kernel32', 'GetProfileIntA', 'ppi', 'i').call('game', 'level', 3) == 7 && Win32API.new('kernel32', 'GetProfileStringA', 'ppppi', 'i').call('Game', 'Title', 'Def', buf, 64) == 3 && buf == 'Def'; QuestRuby.profile_store = nil; path = 'questruby_section_synthetic.ini'; File.delete(path) if File.exist?(path); sec = ['Title=Synthetic', 'Level=7'].join(0.chr) + 0.chr; ok5 = Win32API.new('kernel32', 'WritePrivateProfileSectionA', 'ppp', 'i').call('Game', sec, path) == 1; sbuf = 'x' * 128; n = Win32API.new('kernel32', 'GetPrivateProfileSectionA', 'ppip', 'i').call('Game', sbuf, 128, path); ok5 = ok5 && n > 0 && sbuf.include?('Title=Synthetic') && sbuf.include?('Level=7'); File.delete(path); ok1 && ok2 && ok3 && ok4 && ok5 ? 1 : 0",
                1L,
            )
            // Structured error reporting: a broken synthetic script
            // surfaces kind/script/class/message through evalResult,
            // and a plain success stays Success.
            val failure = engine.evalResult(
                "require 'zlib'; QuestRuby::ScriptBundle.load_entries(" +
                    "[[13, 'BrokenRec', Zlib::Deflate.deflate(\"raise 'rec boom'\")]])"
            ).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            assertEquals(
                EngineResult.Failure("BrokenRec", "RuntimeError", "rec boom"),
                failure,
            )
            assertEquals(
                EngineResult.Success(42L),
                engine.evalResult("40 + 2").get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
            )
            // BitmapFactory bridge: a synthetic JPEG written by
            // Bitmap.compress loads through Bitmap.new with size and
            // approximate colour; a corrupt .jpg raises RGSSError.
            val jpegRoot = File(runtimeRoot, "questruby_jpeg_synthetic")
            val picturesDir = File(jpegRoot, "Graphics/Pictures")
            assertTrue(picturesDir.mkdirs() || picturesDir.isDirectory)
            val synthetic = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            synthetic.eraseColor(Color.rgb(200, 30, 30))
            FileOutputStream(File(picturesDir, "Photo.jpg")).use { out ->
                assertTrue(synthetic.compress(Bitmap.CompressFormat.JPEG, 90, out))
            }
            synthetic.recycle()
            File(picturesDir, "Broken.jpg").writeText("notajpeg")
            assertEval(
                engine,
                "QuestRuby.game_root = '${jpegRoot.absolutePath}'; " +
                    "b = Bitmap.new('Graphics/Pictures/Photo'); " +
                    "c = b.get_pixel(1, 1); " +
                    "ok0 = b.width == 4 && b.height == 4 && " +
                    "(c.red - 200).abs <= 16 && (c.green - 30).abs <= 16 && " +
                    "c.alpha == 255; " +
                    "begin; Bitmap.new('Graphics/Pictures/Broken.jpg'); " +
                    "ok1 = false; rescue RGSSError; ok1 = true; end; " +
                    "QuestRuby.game_root = nil; ok0 && ok1 ? 1 : 0",
                1L,
            )
            // Chdir wiring: '.' resolves to the game dir, so a
            // game-relative require finds a synthetic marker file.
            val gameDir = File(context.filesDir, "questruby-game-test")
            assertTrue(gameDir.mkdirs() || gameDir.isDirectory)
            File(gameDir, "questruby_marker.rb")
                .writeText("module QuestRubyMarker; VALUE = 123; end\n")
            assertTrue(
                engine.chdir(gameDir.absolutePath)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            )
            assertEval(
                engine,
                "require 'questruby_marker'; QuestRubyMarker::VALUE",
                123L,
            )
        }
    }

    @Test
    fun canvasPresenterDrawsSyntheticScene() {
        // 2x2 framebuffer: red/green over blue/white, presented
        // letterboxed into a 4x4 bitmap canvas (exact 2x upscale).
        val renderer = SoftwareRenderer(2, 2)
        renderer.clear(0xFF000000.toInt())
        renderer.renderScene(
            listOf(
                SpriteSnapshot(
                    z = 0, order = 0, x = 0, y = 0, width = 2, height = 2,
                    rgba = intArrayOf(
                        255, 0, 0, 255, 0, 255, 0, 255,
                        0, 0, 255, 255, 255, 255, 255, 255,
                    ),
                ),
            ),
        )
        val target = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val presenter = CanvasPresenter()
        try {
            presenter.present(Canvas(target), renderer, Paint())
            assertEquals(0xFFFF0000.toInt(), target.getPixel(0, 0))
            assertEquals(0xFF00FF00.toInt(), target.getPixel(3, 0))
            assertEquals(0xFF0000FF.toInt(), target.getPixel(0, 3))
            assertEquals(0xFFFFFFFF.toInt(), target.getPixel(3, 3))
        } finally {
            presenter.release()
            target.recycle()
        }
    }

    @Test
    fun graphicsUpdatePublishesSceneToHostBridge() {
        HostBridge.publishScene("")
        sharedEngine().let { engine ->
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; " +
                    "b = Bitmap.new(2, 1); " +
                    "b.set_pixel(0, 0, Color.new(255, 0, 0, 255)); " +
                    "b.set_pixel(1, 0, Color.new(0, 255, 0, 255)); " +
                    "s = Sprite.new; s.bitmap = b; s.x = 3; s.y = 4; " +
                    "QuestRuby.last_error = nil; " +
                    "r = QuestRuby.scene_snapshot.size; " +
                    "class << QuestRuby; " +
                    "alias_method :orig_hps, :host_publish_scene; " +
                    "alias_method :orig_hpb, :host_publish_bitmap; " +
                    "def host_publish_scene(csv); \$pub_csv = csv; " +
                    "\$pub_need = orig_hps(csv); end; " +
                    "def host_publish_bitmap(*a); " +
                    "\$pub_bmp = orig_hpb(*a); end; end; " +
                    "Graphics.update; " +
                    "class << QuestRuby; " +
                    "remove_method :host_publish_scene; " +
                    "remove_method :host_publish_bitmap; " +
                    "alias_method :host_publish_scene, :orig_hps; " +
                    "alias_method :host_publish_bitmap, :orig_hpb; " +
                    "remove_method :orig_hps; " +
                    "remove_method :orig_hpb; end; " +
                    "\$pub_diag = \$pub_csv.to_s.split(',').size * 100 + " +
                    "\$pub_need.to_s.split(',').reject(&:empty?).size * 10 + " +
                    "(\$pub_bmp ? 1 : 0); " +
                    "(r == 1 && " +
                    "QuestRuby.respond_to?(:host_publish_scene) && " +
                    "QuestRuby.respond_to?(:host_publish_bitmap) && " +
                    "QuestRuby.last_error.nil?) ? 1 : 0",
                1L,
            )
            assertEval(engine, "\$pub_diag", 3111L)
            val sprites = HostBridge.latestSceneSprites()
            val heldRows = HostBridge.sceneHolder.latest()?.rows
            assertEquals(
                "sprites=${sprites.size} rows=${heldRows?.size} " +
                    "bitmapId=${heldRows?.firstOrNull()?.bitmapId} " +
                    "cacheHit=" + (heldRows?.firstOrNull()?.let {
                        HostBridge.bitmapCache.get(it.bitmapId) != null
                    }),
                1, sprites.size,
            )
            assertEquals(3, sprites[0].x)
            assertEquals(4, sprites[0].y)
            val renderer = SoftwareRenderer(6, 6)
            renderer.clear(0xFF000000.toInt())
            renderer.renderScene(sprites)
            assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[4 * 6 + 3])
            assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[4 * 6 + 4])
            assertEval(
                engine,
                "Sprite.registry.each(&:dispose); " +
                    "Sprite.clear_registry; Graphics.update; 1",
                1L,
            )
            assertTrue(HostBridge.latestSceneSprites().isEmpty())
        }
        HostBridge.publishScene("")
    }

    @Test
    fun questRubyViewPresenterFollowsSurfaceLifecycle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val view = QuestRubyView(context)
        assertFalse(view.isPresenting)
        // No real surface is attached in the test harness; the
        // presenter must still start/stop cleanly and never lock an
        // invalid surface.
        view.surfaceCreated(view.holder)
        assertTrue(view.isPresenting)
        view.surfaceChanged(view.holder, 0, 640, 480)
        assertTrue(view.isPresenting)
        view.surfaceDestroyed(view.holder)
        assertFalse(view.isPresenting)
        view.surfaceDestroyed(view.holder) // idempotent teardown
        assertFalse(view.isPresenting)
    }

    @Test
    fun windowContentsPublishesSceneToHostBridge() {
        HostBridge.publishScene("")
        sharedEngine().let { engine ->
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; " +
                    "c = Bitmap.new(2, 1); " +
                    "c.set_pixel(0, 0, Color.new(255, 0, 0, 255)); " +
                    "c.set_pixel(1, 0, Color.new(0, 255, 0, 255)); " +
                    "w = Window.new(10, 20, 100, 80); w.z = 7; " +
                    "w.contents = c; Graphics.update; 1",
                1L,
            )
            val sprites = HostBridge.latestSceneSprites()
            assertEquals(1, sprites.size)
            assertEquals(7, sprites[0].z)
            assertEquals(22, sprites[0].x)
            assertEquals(32, sprites[0].y)
            val renderer = SoftwareRenderer(32, 40)
            renderer.clear(0xFF000000.toInt())
            renderer.renderScene(sprites)
            assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[32 * 32 + 22])
            assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[32 * 32 + 23])
            assertEval(
                engine,
                "Window.registry.each(&:dispose); " +
                    "Window.clear_registry; Graphics.update; 1",
                1L,
            )
            assertTrue(HostBridge.latestSceneSprites().isEmpty())
        }
        HostBridge.publishScene("")
    }

    @Test
    fun windowFramePublishesSceneToHostBridge() {
        HostBridge.publishScene("")
        sharedEngine().let { engine ->
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; " +
                    "Plane.clear_registry; " +
                    "\$skin = Bitmap.new(128, 128); " +
                    "\$skin.fill_rect(0, 0, 64, 64, " +
                    "Color.new(255, 0, 0, 255)); " +
                    "\$skin.fill_rect(64, 0, 64, 64, " +
                    "Color.new(255, 255, 0, 255)); " +
                    "\$skin.fill_rect(64, 0, 16, 16, " +
                    "Color.new(255, 0, 255, 255)); " +
                    "\$w = Window.new(0, 0, 64, 48); " +
                    "\$w.windowskin = \$skin; Graphics.update; 1",
                1L,
            )
            val sprites = HostBridge.latestSceneSprites()
            assertEquals(1, sprites.size)
            assertEquals(64, sprites[0].width)
            assertEquals(48, sprites[0].height)
            val renderer = SoftwareRenderer(64, 48)
            renderer.clear(0xFF000000.toInt())
            renderer.renderScene(sprites)
            assertEquals(0xFFFF00FF.toInt(), renderer.framebuffer[0])
            assertEquals(
                0xFFFFFF00.toInt(), renderer.framebuffer[8 * 64 + 40],
            )
            assertEquals(
                0xFFFF0000.toInt(), renderer.framebuffer[24 * 64 + 32],
            )
            assertEval(
                engine,
                "\$skin.fill_rect(88, 16, 16, 8, " +
                    "Color.new(0, 255, 0, 255)); " +
                    "\$skin.fill_rect(88, 40, 16, 8, " +
                    "Color.new(0, 0, 255, 255)); " +
                    "\$skin.fill_rect(96, 64, 16, 16, " +
                    "Color.new(255, 255, 255, 255)); " +
                    "\$w.contents = Bitmap.new(10, 200); \$w.oy = 10; " +
                    "Graphics.frame_count = 0; \$w.pause = true; " +
                    "f = \$w.frame_bitmap; " +
                    "px = ->(x, y) { p = f.get_pixel(x, y); " +
                    "[p.red.to_i, p.green.to_i, p.blue.to_i] }; " +
                    "px.(32, 7) == [0, 255, 0] && " +
                    "px.(32, 40) == [255, 255, 255] ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Window.registry.each(&:dispose); " +
                    "Window.clear_registry; Graphics.update; 1",
                1L,
            )
            assertTrue(HostBridge.latestSceneSprites().isEmpty())
        }
        HostBridge.publishScene("")
    }

    @Test
    fun planeTilesPublishSceneToHostBridge() {
        HostBridge.publishScene("")
        sharedEngine().let { engine ->
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; " +
                    "Plane.clear_registry; " +
                    "vp = Viewport.new(0, 0, 5, 1); " +
                    "b = Bitmap.new(2, 1); " +
                    "b.set_pixel(0, 0, Color.new(255, 0, 0, 255)); " +
                    "b.set_pixel(1, 0, Color.new(0, 255, 0, 255)); " +
                    "plane = Plane.new(vp); plane.bitmap = b; " +
                    "plane.ox = 1; Graphics.update; 1",
                1L,
            )
            val sprites = HostBridge.latestSceneSprites()
            assertEquals(3, sprites.size)
            assertEquals(-1, sprites[0].x)
            val renderer = SoftwareRenderer(5, 1)
            renderer.clear(0xFF000000.toInt())
            renderer.renderScene(sprites)
            // ox=1 shifts the red/green tile left: G R G R G.
            assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[0])
            assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[1])
            assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[4])
            assertEval(
                engine,
                "Plane.registry.each(&:dispose); " +
                    "Plane.clear_registry; Graphics.update; 1",
                1L,
            )
            assertTrue(HostBridge.latestSceneSprites().isEmpty())
        }
        HostBridge.publishScene("")
    }

    @Test
    fun tilemapLayersPublishSceneToHostBridge() {
        HostBridge.publishScene("")
        sharedEngine().let { engine ->
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; " +
                    "Plane.clear_registry; Tilemap.clear_registry; " +
                    "Graphics.resize_screen(64, 32); " +
                    "ts = Bitmap.new(256, 64); " +
                    "ts.fill_rect(0, 0, 32, 32, Color.new(255, 0, 0, 255)); " +
                    "ts.fill_rect(32, 0, 32, 32, Color.new(0, 255, 0, 255)); " +
                    "md = Table.new(2, 1, 3); md[0, 0, 0] = 384; " +
                    "md[1, 0, 0] = 385; pr = Table.new(400); pr[385] = 1; " +
                    "tm = Tilemap.new; tm.tileset = ts; tm.map_data = md; " +
                    "tm.priorities = pr; Graphics.update; 1",
                1L,
            )
            val sprites = HostBridge.latestSceneSprites()
            assertEquals(2, sprites.size)
            assertEquals(0, sprites[0].z)
            assertEquals(100, sprites[1].z)
            val renderer = SoftwareRenderer(64, 32)
            renderer.clear(0xFF000000.toInt())
            renderer.renderScene(sprites)
            assertEquals(0xFFFF0000.toInt(), renderer.framebuffer[0])
            assertEquals(0xFF00FF00.toInt(), renderer.framebuffer[32])
            assertEval(
                engine,
                    "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry" +
                    "; s = Sprite.new; s.bitmap = Bitmap.new(10, 40); s.bush_depth = 12; rows = QuestRuby.sce" +
                    "ne_snapshot; ok = rows.size == 2 && rows[0][7] == 28 && rows[0][17] == 28 && rows[0][8] =" +
                    "= 255 && rows[1][3] == 28 && rows[1][5] == 28 && rows[1][7] == 12 && rows[1][17] == 12 &&" +
                    " rows[1][8] == 128; s.bush_depth = 99; rows = QuestRuby.scene_snapshot; ok = ok && rows.si" +
                    "ze == 1 && rows[0][8] == 128 && rows[0][7] == 40; s.bush_depth = 0; ok = ok && QuestRuby." +
                    "scene_snapshot.size == 1; s.dispose; Sprite.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                    "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry" +
                    "; s = Sprite.new; s.bitmap = Bitmap.new(4, 8); s.wave_amp = 4; s.wave_length = 8; rows =" +
                    " QuestRuby.scene_snapshot; ok = rows.size == 8 && rows.map { |r| r[2] } == [0, 3, 4, 3, 0" +
                    ", -3, -4, -3] && rows[2][3] == 2 && rows[2][7] == 1; s.wave_phase = 90; rows = QuestRuby" +
                    ".scene_snapshot; ok = ok && rows[0][2] == 4 && rows[2][2] == 0; s.wave_amp = 0; ok = ok &" +
                    "& QuestRuby.scene_snapshot.size == 1; s.wave_phase = 90; s.wave_speed = 360; s.update; ok =" +
                    " ok && s.wave_phase == 96; s.wave_speed = 120; s.update; ok = ok && s.wave_phase == 98; s.wa" +
                    "ve_phase = 359; s.wave_speed = 360; s.update; ok = ok && s.wave_phase == 5; s.wave_speed = 0;" +
                    " s.update; ok = ok && s.wave_phase == 5; s.dispose; Sprite.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                    "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; \$pub = [" +
                    "]; \$had_hps = QuestRuby.respond_to?(:host_publish_scene); class << QuestRuby; alias_method :orig_hps" +
                    ", :host_publish_scene if QuestRuby.respond_to?(:host_publish_scene); end; def QuestRuby.host_publish" +
                    "_scene(payload); \$pub << payload; nil; end; s = Sprite.new; s.bitmap = Bitmap.new(2, 2); QuestRuby.p" +
                    "ublish_scene; Graphics.freeze; s.x = 50; QuestRuby.publish_scene; ok = QuestRuby.frozen? && \$pub.siz" +
                    "e == 2 && \$pub[0] == \$pub[1]; fc = Graphics.frame_count; Graphics.transition(2); blended = \$pub[2]." +
                    "split(',').map(&:to_i); ok = ok && !QuestRuby.frozen? && \$pub.size == 4 && Graphics.frame_count ==" +
                    " fc + 2 && blended.size == 62 && blended[2] == 50 && blended[31] == 20000000 && blended[33] == 0 &" +
                    "& blended[39] == 128 && \$pub[3].split(',').size == 31; QuestRuby.publish_scene; ok = ok && \$pub.size" +
                    " == 5 && \$pub[4] == \$pub[3] && \$pub[4] != \$pub[1]; class << QuestRuby; if \$had_hps; alias_method :h" +
                    "ost_p" +
                    "ublish_scene, :orig_hps; remove_method :orig_hps; else; remove_method :host_publish_scene; end; end;" +
                    " s.dispose; Sprite.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                    "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Viewport.clear_reg" +
                    "istry; Graphics.resize_screen(4, 2); Graphics.brightness = 255; \$pub = []; \$had_hps = QuestRuby.respond_to?(" +
                    ":host_publish_scene); class << QuestRuby; alias_method :orig_hps, :host_publish_scene if QuestRuby.respond_to?" +
                    "(:host_publish_scene); end; def QuestRuby.host_publish_scene(payload); \$pub << payload; nil; end; s = Sprite." +
                    "new; s.bitmap = Bitmap.new(4, 2); s.bitmap.fill_rect(0, 0, 4, 2, Color.new(255, 0, 0, 255)); Graphics.freeze; " +
                    "s.dispose; Sprite.clear_registry; mask = Bitmap.new(4, 2); mask.fill_rect(2, 0, 2, 2, Color.new(255, 255, 255," +
                    " 255)); QuestRuby.transition_scene(2, mask, 0) {}; row = \$pub[0].split(',').map(&:to_i); px = QuestRuby.bitma" +
                    "p_rows(row[13])[2]; ok = !QuestRuby.frozen? && \$pub.size == 2 && row.size == 31 && row[0] == 20000000 && row[" +
                    "16] == 4 && row[17] == 2 && px[3] == 0 && px[8] == 255 && px[11] == 255 && \$pub[1] == ''; s2 = Sprite.new; s2" +
                    ".bitmap = Bitmap.new(4, 2); s2.bitmap.fill_rect(0, 0, 4, 2, Color.new(255, 0, 0, 255)); Graphics.freeze; s2.di" +
                    "spose; Sprite.clear_registry; \$pub.clear; QuestRuby.transition_scene(4, mask, 255) {}; row = \$pub[2].split('" +
                    ",').map(&:to_i); px = QuestRuby.bitmap_rows(row[13])[2]; ok = ok && \$pub.size == 4 && px[3] == 0 && px[11] ==" +
                    " 128; s3 = Sprite.new; s3.bitmap = Bitmap.new(2, 2); Graphics.freeze; \$pub.clear; Graphics.transition(2, 'no-" +
                    "such-mask', 40); ok = ok && !QuestRuby.frozen? && \$pub.size == 2 && \$pub[0].split(',').size == 62 && \$pub[1" +
                    "].split(',').size == 31; s3.dispose; Sprite.clear_registry; Graphics.resize_screen(640, 480); class << QuestRu" +
                    "by; if \$had_hps; alias_method :host_publish_scene, :orig_hps; remove_method :orig_hps; else; remove_method :h" +
                    "ost_publish_scene; end; end; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                    "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Viewport.clear_reg" +
                    "istry; w = Window.new(0, 0, 64, 64); w.windowskin = Bitmap.new(128, 128); w.contents = Bitmap.new(10, 10); w.t" +
                    "one = Tone.new(10, 20, 30, 40); rows = QuestRuby.scene_snapshot; ok = rows.size == 2 && rows[0][20, 4] == [10," +
                    " 20, 30, 40] && rows[1][20, 4] == [0, 0, 0, 0]; w.dispose; Window.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                    "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry" +
                    "; Graphics.resize_screen(64, 48); ok = QuestRuby.scene_snapshot.empty?; Graphics.bright" +
                    "ness = 128; rows = QuestRuby.scene_snapshot; r = rows[0]; fetched = QuestRuby.bitmap_rows" +
                    "(r[13]); ok = ok && rows.size == 1 && r.size == 31 && r[8] == 127 && r[16] == 64 && r[17]" +
                    " == 48 && r[11] == 64 && r[12] == 48 && fetched[2] == [0, 0, 0, 255]; Graphics.fadeout(1" +
                    "); ok = ok && QuestRuby.scene_snapshot[0][8] == 255; Graphics.fadein(1); ok = ok && Ques" +
                    "tRuby.scene_snapshot.empty?; Graphics.resize_screen(640, 480); ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Graphics.brightness = 255; seen = []; QuestRuby.frame_pump = ->(n) { seen << Graphics.brightness }; Graphics.fadeout(4); ok = seen == [191, 128, 64, 0] && Graphics.brightness == 0; seen = []; Graphics.fadein(2); QuestRuby.frame_pump = nil; ok = ok && seen == [128, 255] && Graphics.brightness == 255; Graphics.fadeout(0); ok = ok && Graphics.brightness == 0; Graphics.fadein(0); ok = ok && Graphics.brightness == 255; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; vp = Viewport.new(0, 0, 100, 100); vp.z = 2; s = Sprite.new(vp); s.bitmap = Bitmap.new(2, 2); s.z = 5; t = Sprite.new; t.bitmap = Bitmap.new(2, 2); t.z = 9999; rows = QuestRuby.scene_snapshot; ok = rows.size == 2 && rows[0][0] == 9999 && rows[1][0] == 20005; vp.z = 0; rows = QuestRuby.scene_snapshot; ok = ok && rows[0][0] == 5 && rows[1][0] == 9999; s.dispose; t.dispose; vp.dispose; Sprite.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Graphics.resize_screen(8, 6); Graphics.brightness = 255; s = Sprite.new; s.bitmap = Bitmap.new(2, 2); s.bitmap.fill_rect(0, 0, 2, 2, Color.new(255, 0, 0, 255)); s.x = 1; s.y = 1; snap = Graphics.snap_to_bitmap; ok = snap.width == 8 && snap.height == 6 && snap.get_pixel(1, 1) == Color.new(255, 0, 0, 255) && snap.get_pixel(0, 0).alpha == 0; Graphics.brightness = 128; snap2 = Graphics.snap_to_bitmap; ok = ok && snap2.get_pixel(1, 1) == Color.new(128, 0, 0, 255); Graphics.brightness = 255; Graphics.resize_screen(640, 480); s.dispose; Sprite.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry; Graphics.resize_screen(4, 2); Graphics.brightness = 255; m = Sprite.new; m.bitmap = Bitmap.new(2, 1); m.bitmap.set_pixel(0, 0, Color.new(255, 0, 0, 255)); m.bitmap.set_pixel(1, 0, Color.new(0, 255, 0, 255)); m.mirror = true; snap = Graphics.snap_to_bitmap; ok = snap.get_pixel(0, 0) == Color.new(0, 255, 0, 255) && snap.get_pixel(1, 0) == Color.new(255, 0, 0, 255); Sprite.clear_registry; t = Sprite.new; t.bitmap = Bitmap.new(1, 1); t.bitmap.fill_rect(0, 0, 1, 1, Color.new(100, 100, 100, 255)); t.tone = Tone.new(50, 0, 0, 0); ok = ok && Graphics.snap_to_bitmap.get_pixel(0, 0) == Color.new(150, 100, 100, 255); t.tone = Tone.new(0, 0, 0, 0); t.color = Color.new(0, 0, 255, 255); ok = ok && Graphics.snap_to_bitmap.get_pixel(0, 0) == Color.new(0, 0, 255, 255); Sprite.clear_registry; bg = Sprite.new; bg.bitmap = Bitmap.new(1, 1); bg.bitmap.fill_rect(0, 0, 1, 1, Color.new(0, 0, 255, 255)); fg = Sprite.new; fg.z = 1; fg.bitmap = Bitmap.new(1, 1); fg.bitmap.fill_rect(0, 0, 1, 1, Color.new(255, 0, 0, 255)); fg.blend_type = 1; ok = ok && Graphics.snap_to_bitmap.get_pixel(0, 0) == Color.new(255, 0, 255, 255); bg.bitmap.fill_rect(0, 0, 1, 1, Color.new(255, 255, 255, 255)); fg.bitmap.fill_rect(0, 0, 1, 1, Color.new(100, 0, 0, 255)); fg.blend_type = 2; ok = ok && Graphics.snap_to_bitmap.get_pixel(0, 0) == Color.new(155, 255, 255, 255); Graphics.resize_screen(6, 6); Sprite.clear_registry; a = Sprite.new; a.x = 3; a.y = 4; a.bitmap = Bitmap.new(2, 1); a.bitmap.set_pixel(0, 0, Color.new(255, 0, 0, 255)); a.bitmap.set_pixel(1, 0, Color.new(0, 255, 0, 255)); a.angle = 90; snap = Graphics.snap_to_bitmap; ok = ok && snap.get_pixel(3, 3) == Color.new(255, 0, 0, 255) && snap.get_pixel(3, 2) == Color.new(0, 255, 0, 255) && snap.get_pixel(3, 4).alpha == 0; Graphics.resize_screen(640, 480); Sprite.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Tilemap.registry.each(&:dispose); " +
                    "Tilemap.clear_registry; " +
                    "a5 = Bitmap.new(256, 64); " +
                    "a5.fill_rect(0, 32, 32, 32, Color.new(255, 0, 0, 255)); " +
                    "bs = Bitmap.new(288, 64); " +
                    "bs.fill_rect(256, 32, 32, 32, Color.new(0, 255, 0, 255)); " +
                    "md2 = Table.new(2, 1, 3); md2[0, 0, 0] = 1544; " +
                    "md2[1, 0, 2] = 136; tm2 = Tilemap.new; " +
                    "tm2.bitmaps[4] = a5; tm2.bitmaps[5] = bs; " +
                    "tm2.map_data = md2; Graphics.update; 1",
                1L,
            )
            val vxSprites = HostBridge.latestSceneSprites()
            assertEquals(2, vxSprites.size)
            val vxRenderer = SoftwareRenderer(64, 32)
            vxRenderer.clear(0xFF000000.toInt())
            vxRenderer.renderScene(vxSprites)
            assertEquals(0xFFFF0000.toInt(), vxRenderer.framebuffer[0])
            assertEquals(0xFF00FF00.toInt(), vxRenderer.framebuffer[32])
            assertEval(
                engine,
                "Tilemap.registry.each(&:dispose); " +
                    "Tilemap.clear_registry; " +
                    "Tilemap.clear_registry; a2 = Bitmap.new(512, 384); a2.fill_rect(32, 64, 16, 16, Color.new(" +
                    "255, 0, 0, 255)); a2.fill_rect(16, 64, 16, 16, Color.new(0, 255, 0, 255)); a2.fill_rect(32" +
                    ", 48, 16, 16, Color.new(0, 0, 255, 255)); a2.fill_rect(16, 48, 16, 16, Color.new(255, 255," +
                    " 0, 255)); a2.fill_rect(32, 0, 16, 16, Color.new(255, 0, 255, 255)); a2.fill_rect(0, 32, 1" +
                    "6, 16, Color.new(255, 255, 255, 255)); a2.fill_rect(48, 32, 16, 16, Color.new(0, 255, 255," +
                    " 255)); a2.fill_rect(0, 80, 16, 16, Color.new(255, 128, 0, 255)); a2.fill_rect(48, 80, 16," +
                    " 16, Color.new(128, 0, 255, 255)); a2.fill_rect(16, 32, 16, 16, Color.new(128, 128, 128, 2" +
                    "55)); a2.fill_rect(0, 48, 16, 16, Color.new(128, 64, 0, 255)); a2.fill_rect(0, 0, 32, 32, " +
                    "Color.new(0, 128, 128, 255)); check = lambda do |id| md = Table.new(1, 1, 3); md[0, 0, 0] " +
                    "= id; tm = Tilemap.new; tm.bitmaps[1] = a2; tm.map_data = md; g = tm.composed_layers(32, 3" +
                    "2)[0][1]; px = [g.get_pixel(40, 40), g.get_pixel(56, 40), g.get_pixel(40, 56), g.get_pixel" +
                    "(56, 56)]; tm.dispose; px end; red = Color.new(255, 0, 0, 255); green = Color.new(0, 255, " +
                    "0, 255); blue = Color.new(0, 0, 255, 255); yellow = Color.new(255, 255, 0, 255); ok = chec" +
                    "k.call(2816) == [red, green, blue, yellow]; ok = ok && check.call(2817) == [Color.new(255," +
                    " 0, 255, 255), green, blue, yellow]; ok = ok && check.call(2862) == [Color.new(255, 255, 2" +
                    "55, 255), Color.new(0, 255, 255, 255), Color.new(255, 128, 0, 255), Color.new(128, 0, 255," +
                    " 255)]; ok = ok && check.call(2850) == [Color.new(255, 255, 255, 255), Color.new(128, 128," +
                    " 128, 255), Color.new(128, 64, 0, 255), yellow]; teal = Color.new(0, 128, 128, 255); ok = " +
                    "ok && check.call(2863) == [teal, teal, teal, teal]; Tilemap.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Tilemap.registry.each(&:dispose); " +
                    "Tilemap.clear_registry; " +
                    "b = Bitmap.new(2, 2); s = Sprite.new; " +
                    "s.bitmap = b; s.blend_type = 2; " +
                    "s.tone = Tone.new(10, -20, 30, 40); " +
                    "s.color = Color.new(1, 2, 3, 4); " +
                    "r = QuestRuby.scene_snapshot[0]; " +
                    "s.angle = 90; r = QuestRuby.scene_snapshot[0]; " +
                    "ok = r.size == 31 && r[19] == 2 && r[20] == 10 && r[28] == 90000 && " +
                    "r[23] == 40 && r[27] == 4; s.dispose; " +
                    "Sprite.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                    "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry" +
                    "; Viewport.clear_registry; vp = Viewport.new(0, 0, 100, 100); vp.tone = Tone.new(1, 2, 3, " +
                    "4); vp.color = Color.new(0, 0, 255, 128); s = Sprite.new(vp); s.bitmap = Bitmap.new(2, 2);" +
                    " s.tone = Tone.new(10, 0, 0, 0); s.flash(Color.new(255, 0, 0, 200), 4); rows = QuestRuby.s" +
                    "cene_snapshot; r = rows[0]; ok = rows.size == 2 && r[20] == 11 && r[23] == 4 && r[24] == 2" +
                    "55 && r[25] == 0 && r[26] == 0 && r[27] == 200 && rows[1][0] == 4999 && rows[1][8] == 128 " +
                    "&& rows[1][16] == 100 && rows[1][17] == 100 && QuestRuby.bitmap_rows(rows[1][13])[2] == [0" +
                    ", 0, 255, 255]; s.update; s.update; vp.flash(Color.new(0, 255, 0, 255), 2); rows = QuestRu" +
                    "by.scene_snapshot; ok = ok && rows[0][24] == 255 && rows[0][27] == 100 && rows[1][8] == 25" +
                    "5 && QuestRuby.bitmap_rows(rows[1][13])[2] == [0, 255, 0, 255]; vp.update; vp.update; s.up" +
                    "date; s.update; rows = QuestRuby.scene_snapshot; ok = ok && rows.size == 2 && rows[0][27] " +
                    "== 0 && rows[1][8] == 128 && QuestRuby.bitmap_rows(rows[1][13])[2] == [0, 0, 255, 255] && " +
                    "s.flash_rgba.nil? && vp.flash_rgba.nil?; s.flash(Color.new(255, 0, 0, 255), 5); s.flash(ni" +
                    "l, 5); ok = ok && s.flash_rgba.nil?; s.dispose; ok = ok && QuestRuby.scene_snapshot.size =" +
                    "= 1; pl = Plane.new; pl.bitmap = Bitmap.new(4, 4); pl.flash(Color.new(10, 20, 30, 90), 3);" +
                    " pl.update; r = QuestRuby.scene_snapshot[0]; ok = ok && r[24] == 10 && r[25] == 20 && r[26" +
                    "] == 30 && r[27] == 60; pl.dispose; vp.dispose; ok = ok && QuestRuby.scene_snapshot.empty?" +
                    "; Sprite.clear_registry; Plane.clear_registry; Viewport.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                    "Sprite.clear_registry; Window.clear_registry; Plane.clear_registry; Tilemap.clear_registry" +
                    "; w = Window.new(0, 0, 64, 64); w.windowskin = Bitmap.new(128, 128); w.openness = 128; r =" +
                    " QuestRuby.scene_snapshot[0]; ok = r[3] == 16 && r[17] == 32 && r[10] == 16 && r[12] == 32" +
                    " && r[8] == 128; w.openness = 255; r = QuestRuby.scene_snapshot[0]; ok = ok && r[3] == 0 &" +
                    "& r[17] == 64; w.dispose; Window.clear_registry; ok ? 1 : 0",
                1L,
            )
            assertEval(
                engine,
                "Tilemap.registry.each(&:dispose); " +
                    "Tilemap.clear_registry; " +
                    "Graphics.resize_screen(640, 480); Graphics.update; 1",
                1L,
            )
            assertTrue(HostBridge.latestSceneSprites().isEmpty())
        }
        HostBridge.publishScene("")
    }

    @Test
    fun questRubyEngineBootsSyntheticGame() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = sharedEngine()
        // Archive-only synthetic VX Ace game: author the Scripts
        // bundle with the runtime itself (Marshal + zlib) in a
        // staging folder, encode it as Game.rgss3a with the small
        // test encoder below, and leave no loose Data/ in the game
        // root, so the engine must decrypt and extract the archive
        // to boot. Loose-folder boot stays covered by the host
        // smoke Boot.load_game_scripts check; the interpreter boots
        // once per process, so this is the one engine boot here.
        val staging = File(context.filesDir, "questruby-archive-staging")
        val gameRoot = File(context.filesDir, "questruby-engine-synthetic")
        assertEval(
            engine,
            "require 'fileutils'; require 'zlib'; " +
                "root = '" + staging.absolutePath + "'; " +
                "FileUtils.rm_rf(root); FileUtils.mkdir_p(root + '/Data'); " +
                "entries = [[1, 'Main', Zlib::Deflate.deflate(" +
                "'\$qr_engine_value = 7')]]; " +
                "save_data(entries, root + '/Data/Scripts.rvdata2'); 1",
            1L,
        )
        val bundle = File(staging, "Data/Scripts.rvdata2").readBytes()
        gameRoot.deleteRecursively()
        assertTrue(gameRoot.mkdirs())
        File(gameRoot, "Game.rgss3a").writeBytes(
            encodeVxAceArchive(
                "Data\\Scripts.rvdata2".toByteArray(Charsets.UTF_8),
                bundle,
            ),
        )
        assertFalse(File(gameRoot, "Data").exists())
        val latch = CountDownLatch(1)
        val outcome = AtomicReference<QuestRubyResult>()
        QuestRubyEngine(context).start(gameRoot) { result ->
            outcome.set(result)
            latch.countDown()
        }
        assertTrue(
            "engine boot timed out",
            latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS),
        )
        assertEquals(QuestRubyResult.Finished, outcome.get())
        assertEval(engine, "\$qr_engine_value", 7L)
        // VX Ace boot sets Font.default_name/Graphics defaults;
        // restore shared interpreter state for other tests.
        assertEval(
            engine,
            "Font.default_name = nil; " +
                "Graphics.resize_screen(640, 480); " +
                "Graphics.frame_rate = 60; 1",
            1L,
        )
    }

    /**
     * Test-only VX Ace archive encoder (one entry), implementing
     * the format in docs/ARCHIVE-FORMAT.md: header, seed, one table
     * record, terminating record, encrypted content.
     */
    private fun encodeVxAceArchive(
        name: ByteArray,
        content: ByteArray,
    ): ByteArray {
        val seed = 0x12345678L
        val tableKey = (seed * 9 + 3) and 0xFFFF_FFFFL
        val entryKey = 0x0BADF00DL
        val offset = 12 + 16 + name.size + 4
        val out = java.io.ByteArrayOutputStream()
        fun writeU32(value: Long) {
            for (i in 0 until 4) {
                out.write(((value shr (8 * i)) and 0xFF).toInt())
            }
        }
        out.write("RGSSAD".toByteArray(Charsets.US_ASCII))
        out.write(0)
        out.write(3)
        writeU32(seed)
        writeU32(offset.toLong() xor tableKey)
        writeU32(content.size.toLong() xor tableKey)
        writeU32(entryKey xor tableKey)
        writeU32(name.size.toLong() xor tableKey)
        for (i in name.indices) {
            out.write(
                name[i].toInt() xor
                    ((tableKey shr (8 * (i % 4))) and 0xFF).toInt(),
            )
        }
        writeU32(tableKey) // offset 0 XOR key ends the table
        var key = entryKey
        var i = 0
        while (i < content.size) {
            val block = minOf(4, content.size - i)
            for (j in 0 until block) {
                out.write(
                    content[i + j].toInt() xor
                        ((key shr (8 * j)) and 0xFF).toInt(),
                )
            }
            key = (key * 7 + 3) and 0xFFFF_FFFFL
            i += block
        }
        return out.toByteArray()
    }


    @Test
    fun syntheticSampleGameRunsEndToEndAllGenerations() {
        // Self-authored sample game (samples/synthetic-game/scripts.rb,
        // embedded verbatim below because the emulator has no checkout):
        // title -> map/events -> battle -> menu -> save/load, packaged
        // as a Scripts bundle and booted through the real boot path for
        // each RGSS generation. Result bitmask 4095 = all stages done
        // (slice 2 adds message/choices, switches/variables, transfer).
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtimeRoot = File(context.filesDir, "questruby-runtime")
        sharedEngine().let { engine ->
            assertEval(
                engine,
                """
require 'fileutils'; require 'zlib'
sample_src = <<'QUESTRUBY_SAMPLE_RUBY'
# Synthetic sample game for QuestRuby, written from scratch for this
# project (Apache-2.0). It simulates the structure of a default
# RGSS 1/2/3 game -- title scene, tile map with events, menu, a
# turn-based battle, save/load, RPG::* database files, an
# RTP-only picture, shop/equip/status scenes, looping BGM/BGS audio
# state, weather/fog/screen effects, an autonomous event move
# route with a conditional branch, a show/move/erase
# picture, a battle animation with damage/blink, a parallel
# common event gated by a switch, a balloon icon with a
# countdown timer HUD, party followers trailing the leader
# and boarding a boat vehicle, screen shake with a colour-tone
# change and map scroll, a name-input window driven by held-key
# repeat and diagonal input, a freeze/transition with a
# window opening and closing over gradient/blit contents, a
# wave/bush sprite over hue-shifted and blurred bitmaps,
# a scrolling parallax plane in its own viewport, font
# defaults with a resized data table, a tilemap with
# autotiles/priorities scrolling in its own viewport,
# colour/tone/rect value objects, a transformed sprite with
# cropped src_rect/flash/dup, window metrics with
# windowskin text colours, and an 1800-frame soak scene
# -- without
# any proprietary script,
# RTP, font, or game data. The test harness packages this file as a
# Data/Scripts.rxdata/.rvdata/.rvdata2 bundle, writes a synthetic
# Data/Map001, feeds scripted input through QuestRuby.input_source,
# and boots it through QuestRuby::Boot.load_game_scripts, so the
# whole flow runs on the real boot path on host and emulator.
# SampleGame.result is a bitmask of the stages that completed.

module SampleGame
  class Actor
    attr_accessor :name, :hp, :max_hp, :atk, :level, :exp, :gold,
      :inventory, :weapon_name, :weapon_atk
    def initialize
      @name = 'Hero'; @max_hp = 50; @hp = 50; @atk = 12
      @level = 1; @exp = 0; @gold = 0
      @inventory = {}; @weapon_name = nil; @weapon_atk = 0
    end
    def gain_exp(amount)
      @exp += amount
      if @exp >= 20 && @level == 1
        @level = 2; @max_hp += 10; @hp += 10; @atk += 3
      end
    end
    def effective_atk; @atk + @weapon_atk; end
    def to_h
      { 'name' => @name, 'hp' => @hp, 'max_hp' => @max_hp,
        'atk' => @atk, 'level' => @level, 'exp' => @exp,
        'gold' => @gold, 'inventory' => @inventory,
        'weapon_name' => @weapon_name,
        'weapon_atk' => @weapon_atk }
    end
    def self.from_h(h)
      a = new
      a.name = h['name']; a.hp = h['hp']; a.max_hp = h['max_hp']
      a.atk = h['atk']; a.level = h['level']; a.exp = h['exp']
      a.gold = h['gold']; a.inventory = h['inventory'] || {}
      a.weapon_name = h['weapon_name']
      a.weapon_atk = h['weapon_atk'] || 0; a
    end
  end

  class << self
    attr_reader :result, :actor, :player_x, :player_y, :log,
      :switches, :variables
    def mark(bit); @result |= bit; end
    def frame
      Input.update
      Graphics.update
      @frames += 1
      raise RGSSError, 'sample game frame cap' if @frames > 4000
    end
    def window_with_text(x, y, w, h, lines)
      win = Window.new(x, y, w, h)
      win.contents = Bitmap.new([w - 32, 32].max, [h - 32, 32].max)
      lines.each_with_index do |line, i|
        win.contents.draw_text(0, i * 24, w - 32, 24, line)
      end
      win
    end
    def run(root)
      @result = 0; @frames = 0; @log = []
      @actor = Actor.new
      @player_x = 1; @player_y = 1
      @chest_open = false; @enemy_defeated = false
      @switches = [false, false, false, false]
      @variables = [0, 0, 0, 0]
      RPG::BGM.new('Field', 80, 100).play
      scene_title
      map = load_data(File.join(root, 'Data', 'Map001'))
      mark(1) if map['width'] == 10 && map['tiles'].is_a?(Table)
      scene_map(map)
      mark(64) if @actor.level == 2 && @actor.gold == 45 &&
        @player_x == 5 && @player_y == 1
      scene_transfer(root)
      scene_message_choice
      scene_menu(root)
      mark(512) if @switches[1] && @switches[2] &&
        @variables[1] == 15 && @variables[2] == 3
      scene_data(root)
      scene_shop
      scene_equip
      scene_status
      scene_audio
      scene_weather
      scene_event_route
      scene_picture
      scene_animation
      scene_common_event
      scene_balloon_timer
      scene_followers_vehicle
      scene_screen_effects
      scene_name_input
      scene_transition_window
      scene_wave_bitmap
      scene_cache
      scene_database(root)
      scene_parallax
      scene_font_table
      scene_tilemap_scroll
      scene_value_objects
      scene_sprite_transform
      scene_window_metrics
      scene_audio_direct
      scene_soak
      @log << 'done'
      @result
    end
    def scene_title
      win = window_with_text(120, 140, 280, 120,
        ['QuestRuby Sample', 'New Game', 'Continue'])
      win.cursor_rect = Rect.new(0, 24, 200, 24)
      loop do
        frame
        if Input.trigger?(Input::C)
          mark(2)
          break
        end
      end
      win.dispose
    end
    def passable?(map, x, y)
      return false if x < 0 || y < 0 || x >= map['width'] ||
        y >= map['height']
      map['pass'][y * map['width'] + x] == 1
    end
    def scene_map(map)
      tilemap = Tilemap.new
      tilemap.tileset = Bitmap.new(256, 256)
      tilemap.map_data = map['tiles']
      player = Sprite.new
      player.bitmap = Bitmap.new(32, 32)
      player.bitmap.fill_rect(0, 0, 32, 32, Color.new(200, 60, 60))
      loop do
        frame
        player.x = @player_x * 32; player.y = @player_y * 32
        player.update
        if Input.trigger?(Input::B)
          mark(32) if @enemy_defeated
          break
        end
        dx = 0; dy = 0
        case Input.dir4
        when Input::DOWN then dy = 1
        when Input::LEFT then dx = -1
        when Input::RIGHT then dx = 1
        when Input::UP then dy = -1
        end
        next if dx == 0 && dy == 0
        nx = @player_x + dx; ny = @player_y + dy
        next unless passable?(map, nx, ny)
        @player_x = nx; @player_y = ny
        mark(4) if @player_x >= 2
        if @player_x == 3 && @player_y == 1 && !@chest_open
          @chest_open = true
          @switches[1] = true
          @variables[1] += 15
          @actor.gold += 15
          RPG::SE.new('Chest', 90, 100).play
          mark(8)
        end
        if @player_x == 5 && @player_y == 1 && !@enemy_defeated
          scene_battle
          @enemy_defeated = true
        end
      end
      player.dispose
      tilemap.dispose
    end
    def scene_battle
      enemy_hp = 30; enemy_atk = 4; turns = 0
      win = window_with_text(40, 280, 360, 110,
        ['Slime appeared!', 'Attack'])
      loop do
        frame
        next unless Input.trigger?(Input::C)
        turns += 1
        enemy_hp -= @actor.atk
        RPG::SE.new('Hit', 90, 100).play
        if enemy_hp <= 0
          @switches[2] = true
          @variables[2] = turns
          @actor.gain_exp(25)
          @actor.gold += 30
          mark(16) if turns == 3 && @actor.hp == 52
          break
        end
        @actor.hp -= enemy_atk
      end
      win.dispose
    end
    def scene_transfer(root)
      map2 = load_data(File.join(root, 'Data', 'Map002'))
      return unless map2['width'] == 8 && map2['height'] == 6 &&
        map2['tiles'].is_a?(Table)
      @player_x = 2; @player_y = 2
      @log << 'transferred'
      mark(1024)
    end
    def scene_message_choice
      win = window_with_text(60, 300, 420, 110,
        ['Village elder: welcome, hero.', 'Rest here', 'Keep going'])
      stage = 0; cursor = 0
      loop do
        frame
        if stage == 0
          if Input.trigger?(Input::C)
            stage = 1
            mark(256)
          end
        elsif Input.trigger?(Input::DOWN)
          cursor = [cursor + 1, 1].min
          win.cursor_rect = Rect.new(0, (cursor + 1) * 24, 200, 24)
        elsif Input.trigger?(Input::C)
          @variables[3] = cursor + 1
          @switches[3] = true
          mark(2048) if cursor == 1 && @variables[3] == 2
          break
        end
      end
      win.dispose
    end
    def scene_menu(root)
      win = window_with_text(360, 40, 180, 150,
        ['Items', 'Save', 'End'])
      cursor = 0
      loop do
        frame
        if Input.trigger?(Input::DOWN)
          cursor = [cursor + 1, 2].min
          win.cursor_rect = Rect.new(0, cursor * 24, 140, 24)
        elsif Input.trigger?(Input::C) && cursor == 1
          save_game(root)
          loaded = load_game(root)
          mark(128) if loaded
          break
        elsif Input.trigger?(Input::B)
          break
        end
      end
      win.dispose
    end
    def load_database(root, name)
      %w[rxdata rvdata rvdata2].each do |ext|
        path = File.join(root, 'Data', name + '.' + ext)
        return load_data(path) if File.exist?(path)
      end
      nil
    end
    def scene_data(root)
      actors = load_database(root, 'Actors')
      classes = load_database(root, 'Classes')
      skills = load_database(root, 'Skills')
      items = load_database(root, 'Items')
      enemies = load_database(root, 'Enemies')
      weapons = load_database(root, 'Weapons')
      armors = load_database(root, 'Armors')
      system = load_database(root, 'System')
      return unless actors && classes && skills && items &&
        enemies && weapons && armors && system
      @shop_items = [items[2], weapons[1]]
      @armor = armors[1]
      mark(4096) if actors[1].name == 'Hero' &&
        actors[1].parameters[0, 1] == 50 &&
        classes[1].name == 'Fighter' &&
        classes[1].learnings[0].skill_id == 1 &&
        skills[1].name == 'Spark' && skills[1].sp_cost == 3 &&
        items[1].name == 'Potion' && items[1].price == 50 &&
        enemies[1].name == 'Slime' && enemies[1].maxhp == 30 &&
        system.party_members == [1] &&
        system.start_map_id == 1 && system.words.gold == 'Gold' &&
        items[2].name == 'Herb' && items[2].price == 10 &&
        weapons[1].name == 'Sword' && weapons[1].atk == 5 &&
        armors[1].name == 'Shield' && armors[1].pdef == 3
      before = @actor.hp
      @actor.hp = [@actor.hp + items[1].recover_hp,
        @actor.max_hp].min
      mark(8192) if before == 52 && @actor.hp == 60
      marker = Bitmap.new('Graphics/Pictures/rtp_marker')
      mark(16384) if marker.loaded? && marker.width == 2 &&
        marker.height == 2 &&
        marker.get_pixel(0, 0) == Color.new(0, 255, 0, 255)
      marker.dispose
    end
    def scene_shop
      return unless @shop_items
      lines = @shop_items.map { |i| i.name + ' ' + i.price.to_s }
      win = window_with_text(80, 120, 320, 140, lines + ['Leave'])
      cursor = 0; bought = []
      loop do
        frame
        if Input.trigger?(Input::DOWN)
          cursor = [cursor + 1, 2].min
          win.cursor_rect = Rect.new(0, cursor * 24, 200, 24)
        elsif Input.trigger?(Input::C) && cursor < 2
          item = @shop_items[cursor]
          if @actor.gold >= item.price &&
              !@actor.inventory.key?(item.name)
            @actor.gold -= item.price
            @actor.inventory[item.name] = item
            bought << item.name
            RPG::SE.new('Buy', 90, 100).play
          end
        elsif Input.trigger?(Input::B) || Input.trigger?(Input::C)
          break
        end
      end
      mark(32768) if bought == %w[Herb Sword] &&
        @actor.gold == 5 &&
        @actor.inventory['Herb'].recover_hp == 5
      win.dispose
    end
    def scene_equip
      sword = @actor.inventory['Sword']
      return unless sword
      win = window_with_text(80, 120, 320, 110,
        ['Equip ' + sword.name, 'ATK ' + @actor.effective_atk.to_s])
      loop do
        frame
        if Input.trigger?(Input::C)
          @actor.weapon_name = sword.name
          @actor.weapon_atk = sword.atk
          break
        end
      end
      mark(65536) if @actor.weapon_name == 'Sword' &&
        @actor.effective_atk == 20 && @armor.pdef == 3
      win.dispose
    end
    def scene_status
      lines = [@actor.name + ' Lv' + @actor.level.to_s,
        'HP ' + @actor.hp.to_s + '/' + @actor.max_hp.to_s,
        'ATK ' + @actor.effective_atk.to_s + ' ' +
          @actor.weapon_name.to_s,
        'Gold ' + @actor.gold.to_s]
      win = window_with_text(80, 100, 340, 160, lines)
      loop do
        frame
        break if Input.trigger?(Input::C)
      end
      mark(131072) if lines[0] == 'Hero Lv2' &&
        lines[2] == 'ATK 20 Sword' && lines[3] == 'Gold 5'
      win.dispose
    end

    def scene_audio
      # BGM/BGS are the looping kinds (host player loops them,
      # ME/SE play once); exercise state, last, fade/stop, replay.
      RPG::BGM.new('Field', 80, 100).play(1200)
      RPG::BGS.new('Rain', 60, 90).play
      RPG::ME.new('Fanfare', 70, 100).play
      mark(262144) if Audio.state(:bgm) == ['Field', 80, 100] &&
        Audio.state(:bgs) == ['Rain', 60, 90] &&
        Audio.state(:me) == ['Fanfare', 70, 100] &&
        RPG::BGM.last.name == 'Field' &&
        RPG::BGS.last.name == 'Rain' &&
        RPG::ME.last.name == 'Fanfare'
      RPG::BGS.fade(500)
      RPG::ME.stop
      faded = Audio.state(:bgs).nil? && Audio.state(:me).nil?
      RPG::BGM.new('Town', 75, 105).play
      mark(524288) if faded &&
        Audio.state(:bgm) == ['Town', 75, 105] &&
        RPG::BGM.last.name == 'Town'
      RPG::BGM.stop
    end
    def scene_weather
      # Weather + fog plane + viewport flash + screen fade, the
      # screen-effect surface a map scene drives every frame.
      viewport = Viewport.new(0, 0, Graphics.width, Graphics.height)
      weather = RPG::Weather.new(viewport)
      weather.type = 99
      clamped_type = weather.type == 3
      weather.type = 1
      weather.max = 99
      fog = Plane.new(viewport)
      fog.bitmap = Bitmap.new(64, 64)
      fog.bitmap.fill_rect(0, 0, 64, 64, Color.new(180, 190, 200, 90))
      fog.opacity = 64
      fog.zoom_x = 2.0; fog.zoom_y = 2.0
      fog.blend_type = 1
      viewport.flash(Color.new(255, 255, 255, 128), 10)
      flash_mid = nil
      30.times do |i|
        weather.ox = i; weather.oy = i * 2
        fog.ox = i * 3; fog.oy = i
        weather.update; fog.update; viewport.update
        flash_mid = viewport.flash_rgba if i == 4
        frame
      end
      flash_done = viewport.flash_rgba.nil?
      Graphics.fadeout(10)
      dark = Graphics.brightness == 0
      Graphics.fadein(10)
      mark(2097152) if clamped_type && weather.type == 1 &&
        weather.max == 40 && weather.ox == 29 && weather.oy == 58 &&
        fog.opacity == 64 && fog.zoom_x == 2.0 &&
        fog.blend_type == 1 && fog.ox == 87 && fog.oy == 29 &&
        !flash_mid.nil? && flash_mid[3] > 0 && flash_mid[3] < 128 &&
        flash_done && dark && Graphics.brightness == 255
      fog.dispose; weather.dispose; viewport.dispose
    end
    def scene_event_route
      # Autonomous NPC event: scripted move route (right x3, down
      # x2, left, wait, turn) on an 8x6 grid with passability, plus
      # a conditional branch on switch/variable state.
      npc = Sprite.new
      npc.bitmap = Bitmap.new(32, 32)
      npc.bitmap.fill_rect(0, 0, 32, 32, Color.new(60, 160, 80))
      x = 1; y = 1; direction = 2; steps = 0; waited = 0
      route = [:right, :right, :right, :down, :down, :left,
               :wait, :wait, :turn_up, :up]
      route.each do |cmd|
        frame
        case cmd
        when :wait then waited += 1
        when :turn_up then direction = 8
        else
          dx = cmd == :left ? -1 : cmd == :right ? 1 : 0
          dy = cmd == :up ? -1 : cmd == :down ? 1 : 0
          direction = cmd == :down ? 2 : cmd == :left ? 4 :
            cmd == :right ? 6 : 8
          nx = x + dx; ny = y + dy
          if nx > 0 && ny > 0 && nx < 7 && ny < 5
            x = nx; y = ny; steps += 1
          end
        end
        npc.x = x * 32; npc.y = y * 32; npc.update
      end
      branch = if @switches[1] && @variables[1] >= 15
                 @variables[3] += 10; :rich
               else
                 :poor
               end
      mark(4194304) if x == 3 && y == 2 && steps == 7 &&
        waited == 2 && direction == 8 && branch == :rich &&
        @variables[3] == 12 && npc.x == 96 && npc.y == 64
      npc.dispose
    end
    def scene_picture
      # Show/move/erase picture surface: a sprite interpolated over
      # 60 frames (position, zoom, opacity, angle) with tone, blend
      # and mirror, the way a picture event command drives it.
      pic = Sprite.new
      pic.bitmap = Bitmap.new(64, 48)
      pic.bitmap.fill_rect(0, 0, 64, 48, Color.new(200, 120, 40))
      pic.ox = 32; pic.oy = 24; pic.z = 100
      pic.tone = Tone.new(20, -10, 0, 30)
      pic.blend_type = 1
      pic.mirror = true
      60.times do |i|
        t = (i + 1) / 60.0
        pic.x = (40 + 120 * t).round
        pic.y = (30 + 60 * t).round
        pic.zoom_x = 1.0 + t
        pic.zoom_y = 1.0 + 0.5 * t
        pic.opacity = (255 * t).round
        pic.angle = 90 * t
        pic.update
        frame
      end
      shown = pic.x == 160 && pic.y == 90 && pic.zoom_x == 2.0 &&
        pic.zoom_y == 1.5 && pic.opacity == 255 && pic.angle == 90.0 &&
        pic.tone.red == 20 && pic.tone.gray == 30 &&
        pic.blend_type == 1 && pic.mirror && pic.width == 64 &&
        pic.height == 48
      pic.visible = false
      mark(8388608) if shown && !pic.visible
      pic.dispose
    end
    def scene_animation
      # Battle animation surface: RPG::Animation data (frames and a
      # timing) played on an RPG::Sprite with damage digits and
      # blink, the way a battle scene drives effects per frame.
      anim = RPG::Animation.new
      anim.id = 1; anim.name = 'Spark'
      anim.animation_name = 'Spark'; anim.position = 1
      anim.frame_max = 4
      anim.frames = Array.new(4) do
        f = RPG::Animation::Frame.new
        f.cell_max = 1; f.cell_data = Table.new(1, 8); f
      end
      timing = RPG::Animation::Timing.new
      timing.frame = 2; timing.flash_scope = 1
      timing.flash_duration = 5
      anim.timings = [timing]
      battler = RPG::Sprite.new
      battler.bitmap = Bitmap.new(48, 48)
      battler.bitmap.fill_rect(0, 0, 48, 48, Color.new(80, 160, 200))
      battler.animation(anim, true)
      battler.damage(37, true)
      battler.blink_on
      started = battler.effect? && battler.blink?
      45.times { battler.update; frame }
      battler.animation(nil, false)
      battler.blink_off
      battler.whiten
      16.times { battler.update; frame }
      mark(16777216) if started && !battler.effect? &&
        !battler.blink? && anim.frames.size == 4 &&
        anim.timings[0].frame == 2 && anim.frame_max == 4
      battler.dispose
    end
    def scene_common_event
      # Parallel common event: runs every frame while its switch
      # is on, ticks a counter every 15 active frames, patrols a
      # sprite and redraws a status window; pausing the switch
      # freezes it, the way a parallel-process common event does.
      patrol = Sprite.new
      patrol.bitmap = Bitmap.new(24, 24)
      patrol.bitmap.fill_rect(0, 0, 24, 24, Color.new(160, 80, 200))
      win = window_with_text(16, 16, 220, 72, ['Common event: 0'])
      @switches[3] = true
      active = 0; ticks = 0; paused = 0
      120.times do |i|
        @switches[3] = false if i == 90
        if @switches[3]
          active += 1
          patrol.x = active * 2
          patrol.y = 200 + (active % 20)
          if active % 15 == 0
            ticks += 1
            win.contents = Bitmap.new(188, 40)
            win.contents.draw_text(0, 0, 188, 24,
              'Common event: ' + ticks.to_s)
          end
        else
          paused += 1
        end
        patrol.update
        frame
      end
      mark(67108864) if active == 90 && paused == 30 &&
        ticks == 6 && patrol.x == 180 && patrol.y == 210 &&
        !@switches[3]
      patrol.dispose
      win.dispose
    end
    def scene_balloon_timer
      # Balloon icon + countdown timer HUD, the way a map event
      # shows an emote over a character while a timed objective
      # runs: an 8-pattern balloon sheet cycles above an NPC for
      # 64 frames, and a 3-second timer (frame-rate aware, so XP
      # at 40fps and VX/VX Ace at 60fps both count real seconds)
      # redraws its HUD window each second and expires once.
      npc = Sprite.new
      npc.bitmap = Bitmap.new(32, 48)
      npc.bitmap.fill_rect(0, 0, 32, 48, Color.new(60, 160, 90))
      npc.x = 160; npc.y = 160
      balloon = Sprite.new
      balloon.bitmap = Bitmap.new(256, 32)
      8.times do |i|
        balloon.bitmap.fill_rect(i * 32, 0, 32, 32,
          Color.new(240, 240 - i * 20, 80))
      end
      balloon.x = npc.x; balloon.y = npc.y - 40; balloon.z = 200
      rate = Graphics.frame_rate
      total = 3 * rate
      remaining = total
      shown_seconds = 3
      redraws = 0
      expired = 0
      patterns = []
      win = window_with_text(400, 16, 128, 64, ['0:03'])
      total.times do |i|
        if i < 64
          pattern = (i / 4) % 8
          balloon.src_rect = Rect.new(pattern * 32, 0, 32, 32)
          patterns << pattern if patterns.last != pattern
          balloon.visible = true
        else
          balloon.visible = false
        end
        remaining -= 1
        seconds = (remaining + rate - 1) / rate
        if seconds != shown_seconds
          shown_seconds = seconds
          redraws += 1
          win.contents = Bitmap.new(96, 32)
          win.contents.draw_text(0, 0, 96, 24,
            '0:0' + seconds.to_s)
        end
        expired += 1 if remaining == 0
        balloon.update
        npc.update
        frame
      end
      mark(134217728) if patterns == [0, 1, 2, 3, 4, 5, 6, 7, 0, 1,
          2, 3, 4, 5, 6, 7] && !balloon.visible &&
        balloon.src_rect.x == 224 && balloon.width == 32 &&
        remaining == 0 && shown_seconds == 0 && redraws == 3 &&
        expired == 1 && total == 3 * rate
      balloon.dispose
      npc.dispose
      win.dispose
    end
    def scene_followers_vehicle
      # Party followers + boat vehicle, the way a map scene trails
      # party members behind the leader along the walked path,
      # hides them on boarding, sails the boat over water tiles
      # with a fading wake, then disembarks the party on shore.
      leader = Sprite.new
      leader.bitmap = Bitmap.new(32, 32)
      leader.bitmap.fill_rect(0, 0, 32, 32, Color.new(200, 60, 60))
      followers = Array.new(3) do |i|
        f = Sprite.new
        f.bitmap = Bitmap.new(32, 32)
        f.bitmap.fill_rect(0, 0, 32, 32,
          Color.new(60 + i * 60, 120, 200 - i * 40))
        f
      end
      boat = Sprite.new
      boat.bitmap = Bitmap.new(32, 32)
      boat.bitmap.fill_rect(0, 24, 32, 8, Color.new(140, 90, 40))
      boat.bitmap.fill_rect(14, 4, 4, 20, Color.new(240, 240, 240))
      boat.x = 5 * 32; boat.y = 5 * 32; boat.z = 90
      wake = Sprite.new
      wake.bitmap = Bitmap.new(32, 8)
      wake.bitmap.fill_rect(0, 0, 32, 8, Color.new(180, 220, 255))
      wake.visible = false
      pos = [2, 2]
      trail = [[2, 2], [1, 2], [0, 2]]
      frames = 0
      place = lambda do
        leader.x = pos[0] * 32; leader.y = pos[1] * 32
        followers.each_with_index do |f, i|
          f.x = trail[i][0] * 32; f.y = trail[i][1] * 32
        end
      end
      place.call
      [[1, 0], [1, 0], [0, 1], [1, 0], [0, 1]].each do |step|
        trail = [pos.dup, trail[0], trail[1]]
        pos = [pos[0] + step[0], pos[1] + step[1]]
        8.times do
          place.call
          leader.update
          followers.each { |f| f.update }
          frames += 1
          frame
        end
      end
      walked = pos == [5, 4] &&
        trail == [[5, 3], [4, 3], [4, 2]] &&
        followers[0].x == 160 && followers[2].y == 64
      boarded = 0
      leader.visible = false
      followers.each { |f| f.visible = false }
      boarded += 1 if !leader.visible &&
        followers.none? { |f| f.visible }
      boat_pos = [5, 5]
      sailed = 0
      [[1, 0], [1, 0], [0, 1], [-1, 0]].each do |step|
        wake.x = boat_pos[0] * 32
        wake.y = boat_pos[1] * 32 + 24
        wake.visible = true
        wake.opacity = 200
        boat_pos = [boat_pos[0] + step[0], boat_pos[1] + step[1]]
        sailed += 1
        8.times do
          boat.x = boat_pos[0] * 32; boat.y = boat_pos[1] * 32
          wake.opacity -= 20
          boat.update; wake.update
          frames += 1
          frame
        end
      end
      wake.visible = false
      pos = [6, 4]
      trail = [[6, 3], [6, 2], [6, 1]]
      leader.visible = true
      followers.each { |f| f.visible = true }
      place.call
      mark(536870912) if walked && boarded == 1 && sailed == 4 &&
        boat_pos == [6, 6] && boat.x == 192 && boat.y == 192 &&
        !wake.visible && wake.opacity == 40 && frames == 72 &&
        leader.visible && leader.x == 192 && leader.y == 128 &&
        followers.all? { |f| f.visible } &&
        followers[2].x == 192 && followers[2].y == 32
      leader.dispose
      followers.each { |f| f.dispose }
      boat.dispose
      wake.dispose
    end
    def scene_screen_effects
      # Shake Screen + Change Screen Color Tone + Scroll Map:
      # viewport offset oscillates with decaying amplitude while
      # its tone interpolates to a target and back, then the
      # viewport scrolls two tiles right and one down.
      viewport = Viewport.new(0, 0, Graphics.width, Graphics.height)
      bg = Sprite.new(viewport)
      bg.bitmap = Bitmap.new(64, 64)
      bg.bitmap.fill_rect(0, 0, 64, 64, Color.new(90, 120, 70))
      bg.x = 160; bg.y = 128
      target = Tone.new(-68, 34, 17, 85)
      offsets = []
      tone_mid = nil
      40.times do |i|
        amp = (40 - i) / 4
        offset = (i % 4 < 2) ? amp : -amp
        offsets << offset
        viewport.ox = offset
        bg.x = 160 + offset
        if i < 20
          t = (i + 1) / 20.0
          viewport.tone.set(target.red * t, target.green * t,
            target.blue * t, target.gray * t)
        else
          t = (40 - i) / 20.0
          viewport.tone.set(target.red * t, target.green * t,
            target.blue * t, target.gray * t)
        end
        tone_mid = viewport.tone.dup if i == 19
        viewport.update; bg.update
        frame
      end
      viewport.ox = 0; bg.x = 160
      scroll_x = 0; scroll_y = 0
      32.times do |i|
        scroll_x += 2
        scroll_y += 1 if i < 32
        viewport.ox = scroll_x; viewport.oy = scroll_y
        viewport.update; bg.update
        frame
      end
      mark(33554432) if offsets.first == 10 && offsets[2] == -9 &&
        offsets.max == 10 && offsets.min == -9 &&
        tone_mid == target &&
        viewport.tone.red.abs < 4 && viewport.tone.gray < 5 &&
        viewport.ox == 64 && viewport.oy == 32 &&
        bg.x == 160 && bg.y == 128 && bg.viewport.equal?(viewport)
      bg.dispose; viewport.dispose
    end
    def scene_name_input
      # Name-input window: a character grid cursor moved by
      # Input.repeat? (held RIGHT moves on trigger, then after
      # the repeat delay at the repeat interval), a diagonal
      # DOWN+RIGHT step (Input.dir8 == 3), C to append the
      # highlighted character and B to erase it. Held keys are
      # fed through QuestRuby.input_source for this scene only;
      # the harness source is restored afterwards.
      rows = ['ABCDEFGHIJ', 'KLMNOPQRST', 'UVWXYZabcd']
      win = window_with_text(70, 60, 360, 180,
        ['Enter name'] + rows)
      name = ''
      cx = 0; cy = 0; moves = 0; diagonal = 0; frames = 0
      masks = []
      masks.concat(Array.new(37) { 1 << Input::RIGHT }); masks << 0
      masks << (1 << Input::DOWN) << 0
      masks << (1 << Input::C) << 0
      masks << ((1 << Input::DOWN) | (1 << Input::RIGHT)) << 0
      masks << (1 << Input::C) << 0
      masks << (1 << Input::B) << 0
      masks << (1 << Input::C) << 0
      original = QuestRuby.input_source
      begin
        QuestRuby.input_source = proc { masks.shift || 0 }
        50.times do
          frame
          frames += 1
          diagonal += 1 if Input.dir8 == 3
          if Input.repeat?(Input::RIGHT)
            cx = [cx + 1, 9].min; moves += 1
          end
          if Input.repeat?(Input::LEFT)
            cx = [cx - 1, 0].max; moves += 1
          end
          if Input.repeat?(Input::DOWN)
            cy = [cy + 1, 2].min; moves += 1
          end
          if Input.repeat?(Input::UP)
            cy = [cy - 1, 0].max; moves += 1
          end
          win.cursor_rect = Rect.new(cx * 32, 24 + cy * 24, 32, 24)
          name += rows[cy][cx, 1] if Input.trigger?(Input::C)
          name = name[0...-1] if Input.trigger?(Input::B)
        end
      ensure
        QuestRuby.input_source = original
      end
      mark(268435456) if name == 'NY' && cx == 4 && cy == 2 &&
        moves == 6 && diagonal == 1 && frames == 50 &&
        !Input.press?(Input::RIGHT) && Input.dir8 == 0 &&
        win.cursor_rect.x == 128 && win.cursor_rect.y == 72
      win.dispose
    end
    def scene_transition_window
      # Scene transition + window open/close, the way a map
      # change freezes the old scene, transitions to the new
      # one, and a message window animates its openness over
      # contents painted with gradient and blits.
      win = window_with_text(90, 90, 360, 180, ['Transition'])
      win.openness = 0
      win.open
      opened_at = nil
      10.times do |i|
        win.update
        opened_at = i + 1 if opened_at.nil? && win.open?
        frame
      end
      contents = win.contents
      contents.gradient_fill_rect(0, 0, 32, 8,
        Color.new(255, 0, 0), Color.new(0, 0, 255))
      src = Bitmap.new(4, 4)
      src.fill_rect(0, 0, 4, 4, Color.new(0, 255, 0))
      contents.blt(40, 0, src, Rect.new(0, 0, 4, 4), 128)
      contents.stretch_blt(Rect.new(48, 0, 8, 8), src,
        Rect.new(0, 0, 4, 4))
      text = contents.text_size('Hero')
      painted = contents.get_pixel(0, 0) == Color.new(255, 0, 0, 255) &&
        contents.get_pixel(31, 0) == Color.new(0, 0, 255, 255) &&
        contents.get_pixel(41, 1) == Color.new(0, 128, 0, 128) &&
        contents.get_pixel(55, 7) == Color.new(0, 255, 0, 255) &&
        text.width > 0 && text.height > 0
      src.dispose
      Graphics.freeze
      frozen = QuestRuby.frozen?
      before = Graphics.frame_count
      Graphics.transition(12)
      transitioned = frozen && !QuestRuby.frozen? &&
        Graphics.frame_count - before == 12
      win.close
      closed_at = nil
      10.times do |i|
        win.update
        closed_at = i + 1 if closed_at.nil? && win.close?
        frame
      end
      mark(1073741824) if opened_at == 6 && painted &&
        transitioned && closed_at == 6 && win.openness == 0 &&
        !win.opening? && !win.closing?
      win.dispose
    end
    def scene_wave_bitmap
      # Wave/bush sprite + bitmap effects: a water sprite with
      # wave amplitude/length/speed and bush depth/opacity (the
      # tall-grass/water surface), over bitmaps run through
      # hue_change, blur and radial_blur with exact pixel math.
      water = Sprite.new
      water.bitmap = Bitmap.new(64, 32)
      water.bitmap.fill_rect(0, 0, 64, 32, Color.new(40, 90, 200))
      water.wave_amp = -5
      clamped = water.wave_amp == 0
      water.wave_amp = 8
      water.wave_length = 90
      water.wave_speed = 180
      water.wave_phase = 400
      clamped = clamped && water.wave_phase == 360.0
      water.wave_phase = 0
      water.bush_depth = 12
      water.bush_opacity = 999
      clamped = clamped && water.bush_opacity == 255
      water.bush_opacity = 200
      30.times { water.update; frame }
      waved = clamped && water.wave_amp == 8 &&
        water.wave_length == 90 && water.wave_speed == 180 &&
        water.wave_phase == 90.0 && water.bush_depth == 12 &&
        water.bush_opacity == 200
      hue = Bitmap.new(2, 2)
      hue.fill_rect(0, 0, 2, 2, Color.new(255, 0, 0))
      hue.hue_change(120)
      green = hue.get_pixel(0, 0) == Color.new(0, 255, 0, 255)
      hue.hue_change(120)
      blue = hue.get_pixel(1, 1) == Color.new(0, 0, 255, 255)
      soft = Bitmap.new(3, 3)
      soft.fill_rect(0, 0, 3, 3, Color.new(0, 0, 0))
      soft.set_pixel(1, 1, Color.new(255, 255, 255))
      soft.blur
      blurred = soft.get_pixel(1, 1) == Color.new(28, 28, 28, 255) &&
        soft.get_pixel(0, 0) == Color.new(64, 64, 64, 255) &&
        soft.get_pixel(1, 0) == Color.new(43, 43, 43, 255)
      radial = Bitmap.new(5, 5)
      radial.fill_rect(0, 0, 5, 5, Color.new(10, 20, 30))
      radial.radial_blur(30, 4)
      spun = radial.get_pixel(2, 2) == Color.new(10, 20, 30, 255) &&
        radial.get_pixel(0, 0) == Color.new(10, 20, 30, 255)
      mark(4294967296) if waved && green && blue && blurred && spun
      water.dispose; hue.dispose; soft.dispose; radial.dispose
    end
    def scene_cache
      # RPG::Cache: the bitmap cache every default script
      # loads through. Same kind/name/hue returns the identical
      # Bitmap, a different hue or load_bitmap folder key is a
      # separate entry, an empty name yields the shared 32x32
      # empty bitmap, and clear disposes entries so the next
      # fetch reloads from the RTP root.
      RPG::Cache.clear
      first = RPG::Cache.picture('Graphics/Pictures/rtp_marker')
      again = RPG::Cache.picture('Graphics/Pictures/rtp_marker')
      hued = RPG::Cache.picture('Graphics/Pictures/rtp_marker', 120)
      loaded = RPG::Cache.load_bitmap('Graphics/Pictures/',
        'rtp_marker')
      empty = RPG::Cache.picture('')
      sprite = Sprite.new
      sprite.bitmap = first
      sprite.x = 64; sprite.y = 64
      30.times { sprite.update; frame }
      cached = first.equal?(again) && !first.equal?(hued) &&
        !first.equal?(loaded) && first.loaded? &&
        first.width == 2 && first.height == 2 &&
        first.get_pixel(0, 0) == Color.new(0, 255, 0, 255) &&
        hued.loaded? && loaded.loaded? &&
        empty.equal?(RPG::Cache.empty_bitmap) &&
        empty.width == 32 && empty.height == 32 &&
        sprite.bitmap.equal?(first) && !first.disposed?
      sprite.dispose
      RPG::Cache.clear
      refetched = RPG::Cache.picture('Graphics/Pictures/rtp_marker')
      mark(8589934592) if cached && first.disposed? &&
        hued.disposed? && loaded.disposed? && empty.disposed? &&
        !refetched.equal?(first) && refetched.loaded? &&
        !refetched.disposed? &&
        refetched.get_pixel(1, 1) == Color.new(0, 255, 0, 255)
    end
    def scene_database(root)
      # Database round-trip: the RPG::* data classes a real
      # game loads from Data/*.rxdata (Map with event pages,
      # Tileset, Troop, State, MapInfo, CommonEvent) survive
      # save_data/load_data with nested Tables and command
      # lists intact, and dup copies are independent.
      map = RPG::Map.new(10, 8)
      map.tileset_id = 3
      map.autoplay_bgm = true
      map.bgm = RPG::BGM.new('Field', 80, 100)
      map.encounter_list = [1, 2]
      map.encounter_step = 25
      map.data[1, 2, 0] = 101
      map.data[9, 7, 2] = 384
      event = RPG::Event.new(4, 5)
      event.id = 7; event.name = 'Chest'
      page = event.pages[0]
      page.condition.switch1_valid = true
      page.condition.switch1_id = 1
      page.condition.self_switch_ch = 'B'
      page.graphic.character_name = 'Chest01'
      page.graphic.direction = 8
      page.move_type = 3; page.move_speed = 4
      page.move_route.list = [RPG::MoveCommand.new(1),
        RPG::MoveCommand.new(0)]
      page.trigger = 1
      page.list = [RPG::EventCommand.new(101, 0, ['Gold!']),
        RPG::EventCommand.new(0, 0, [])]
      map.events = { 7 => event }
      tileset = RPG::Tileset.new
      tileset.id = 3; tileset.name = 'Field'
      tileset.autotile_names[0] = 'Water'
      tileset.passages[5] = 15
      tileset.priorities[5] = 2
      tileset.terrain_tags[5] = 1
      troop = RPG::Troop.new
      troop.id = 1; troop.name = 'Slimes'
      member = RPG::Troop::Member.new
      member.enemy_id = 1; member.x = 320; member.y = 240
      troop.members = [member]
      troop.pages[0].condition.turn_valid = true
      troop.pages[0].condition.turn_b = 2
      state = RPG::State.new
      state.id = 2; state.name = 'Poison'
      state.slip_damage = true; state.rating = 7
      state.plus_state_set = [3]
      info = RPG::MapInfo.new
      info.name = 'Field'; info.order = 1; info.expanded = true
      common = RPG::CommonEvent.new
      common.id = 1; common.name = 'Heal'; common.trigger = 1
      common.list = [RPG::EventCommand.new(314, 0, [0, 1]),
        RPG::EventCommand.new(0, 0, [])]
      bundle = { 'map' => map, 'tileset' => tileset,
        'troop' => troop, 'state' => state,
        'infos' => { 1 => info }, 'common' => [nil, common] }
      path = File.join(root, 'Data', 'DatabaseRoundTrip')
      save_data(bundle, path)
      loaded = load_data(path)
      File.delete(path)
      lm = loaded['map']
      le = lm.events[7]
      lp = le.pages[0]
      round_trip = lm.tileset_id == 3 && lm.width == 10 &&
        lm.height == 8 && lm.autoplay_bgm &&
        lm.bgm.name == 'Field' && lm.bgm.volume == 80 &&
        lm.encounter_list == [1, 2] && lm.encounter_step == 25 &&
        lm.data[1, 2, 0] == 101 && lm.data[9, 7, 2] == 384 &&
        le.name == 'Chest' && le.x == 4 && le.y == 5 &&
        lp.condition.switch1_valid &&
        lp.condition.self_switch_ch == 'B' &&
        lp.graphic.character_name == 'Chest01' &&
        lp.graphic.direction == 8 && lp.move_speed == 4 &&
        lp.move_route.list.map { |c| c.code } == [1, 0] &&
        lp.trigger == 1 &&
        lp.list[0].code == 101 &&
        lp.list[0].parameters == ['Gold!'] &&
        loaded['tileset'].autotile_names[0] == 'Water' &&
        loaded['tileset'].passages[5] == 15 &&
        loaded['tileset'].priorities[5] == 2 &&
        loaded['tileset'].terrain_tags[5] == 1 &&
        loaded['troop'].members[0].x == 320 &&
        loaded['troop'].pages[0].condition.turn_b == 2 &&
        loaded['state'].slip_damage &&
        loaded['state'].plus_state_set == [3] &&
        loaded['infos'][1].expanded &&
        loaded['common'][1].list[0].parameters == [0, 1]
      copy = map.dup
      copy.data[1, 2, 0] = 999
      copy.events[7].name = 'Changed'
      copy.events[7].pages[0].list[0].parameters = ['No']
      independent = map.data[1, 2, 0] == 101 &&
        map.events[7].name == 'Chest' &&
        map.events[7].pages[0].list[0].parameters == ['Gold!']
      30.times { frame }
      mark(2147483648) if round_trip && independent
    end
    def scene_parallax
      # Parallax plane + viewport: the scrolling background
      # surface map scenes drive with ox/oy every frame.
      # Rect copies clamp negative sizes, opacity/blend clamp,
      # flash fades linearly, dup colour/tone are independent,
      # and dispose unregisters without disposing the bitmap.
      planes_before = Plane.registry.size
      viewports_before = Viewport.registry.size
      src = Rect.new(16, 24, -5, 200)
      viewport = Viewport.new(src)
      src.x = 99
      rect_copied = viewport.rect == Rect.new(16, 24, 0, 200)
      viewport.rect = Rect.new(0, 0, 320, 240)
      viewport.z = 3; viewport.ox = 4; viewport.oy = -2
      viewport.tone = Tone.new(-10, 20, 30, 40)
      plane = Plane.new(viewport)
      defaults = plane.visible && plane.opacity == 255 &&
        plane.blend_type == 0 && plane.zoom_x == 1.0 &&
        plane.zoom_y == 1.0 && plane.color.alpha == 0 &&
        plane.tone.gray == 0 && plane.viewport.equal?(viewport) &&
        viewport.scene_order < plane.scene_order &&
        Plane.registry.size == planes_before + 1 &&
        Viewport.registry.size == viewports_before + 1
      plane.bitmap = Bitmap.new(64, 48)
      plane.bitmap.fill_rect(0, 0, 64, 48, Color.new(30, 60, 90))
      plane.opacity = 999
      clamped = plane.opacity == 255
      plane.opacity = -5
      clamped = clamped && plane.opacity == 0
      plane.opacity = 180
      plane.blend_type = 9
      clamped = clamped && plane.blend_type == 2
      plane.blend_type = -1
      clamped = clamped && plane.blend_type == 0
      plane.blend_type = 1
      plane.z = 5; plane.zoom_x = 1.5; plane.zoom_y = 0.5
      plane.visible = false
      hidden = !plane.visible
      plane.visible = true
      plane.color = Color.new(10, 20, 30, 40)
      plane.tone = Tone.new(-10, 20, 30, 40)
      copy = plane.dup
      copy.color.red = 99; copy.tone.gray = 99
      independent = plane.color.red == 10 &&
        plane.tone.gray == 40 &&
        Plane.registry.size == planes_before + 1
      60.times do
        plane.ox = (plane.ox + 2) % 64
        plane.oy = (plane.oy - 1) % 48
        plane.update; viewport.update; frame
      end
      scrolled = plane.ox == 56 && plane.oy == 36
      plane.flash(Color.new(255, 0, 0, 100), 10)
      5.times { plane.update; frame }
      flash_mid = plane.flash_rgba == [255, 0, 0, 50]
      5.times { plane.update; frame }
      flash_done = plane.flash_rgba.nil?
      bitmap = plane.bitmap
      plane.dispose; viewport.dispose
      mark(17179869184) if rect_copied && defaults && clamped &&
        hidden && independent && scrolled && flash_mid &&
        flash_done && plane.opacity == 180 &&
        plane.blend_type == 1 && plane.z == 5 &&
        plane.zoom_x == 1.5 && plane.zoom_y == 0.5 &&
        viewport.rect == Rect.new(0, 0, 320, 240) &&
        viewport.z == 3 && viewport.ox == 4 &&
        viewport.oy == -2 &&
        viewport.tone == Tone.new(-10, 20, 30, 40) &&
        plane.disposed? && viewport.disposed? &&
        !bitmap.disposed? &&
        Plane.registry.size == planes_before &&
        Viewport.registry.size == viewports_before
      bitmap.dispose
    end
    def scene_font_table
      # Font defaults + Table resize: Main scripts set Font
      # defaults once and every window inherits them; map
      # editors resize Table data keeping the overlap.
      saved = [Font.default_name, Font.default_size,
        Font.default_bold, Font.default_italic,
        Font.default_color, Font.default_out_color,
        Font.default_outline, Font.default_shadow]
      Font.default_name = ['Quest Sans', 'Quest Serif']
      Font.default_size = 28
      Font.default_bold = true
      Font.default_color = Color.new(10, 20, 30, 40)
      Font.default_out_color = Color.new(50, 60, 70, 80)
      Font.default_outline = false
      Font.default_shadow = true
      font = Font.new
      inherited = font.name == ['Quest Sans', 'Quest Serif'] &&
        font.size == 28 && font.bold && !font.italic &&
        font.color == Color.new(10, 20, 30, 40) &&
        font.out_color == Color.new(50, 60, 70, 80) &&
        !font.outline && font.shadow &&
        Font.exist?('Quest Serif') && !Font.exist?('Nope')
      font.color.red = 99
      independent = Font.default_color.red == 10
      Font.default_size = 0
      clamped = Font.default_size == 1
      Font.default_size = 5000
      clamped = clamped && Font.default_size == 1000
      explicit = Font.new('Mono', 12)
      explicit_ok = explicit.name == 'Mono' &&
        explicit.size == 12 && explicit.bold
      copy = font.dup
      copy.name[0] << 'X'; copy.color.red = 1
      dup_ok = font.name[0] == 'Quest Sans' &&
        font.color.red == 99
      table = Table.new(3, 2, 2)
      table[2, 1, 1] = 32767; table[0, 0, 0] = -32768
      table[1, 0, 0] = 40000
      saturated = table[1, 0, 0] == 32767 &&
        table[9, 9, 9].nil?
      table.resize(4, 3, 1)
      grown = table.xsize == 4 && table.ysize == 3 &&
        table.zsize == 1 && table[0, 0, 0] == -32768 &&
        table[3, 2, 0] == 0 && table[2, 1, 1].nil?
      table.resize(2, 1)
      shrunk = table.xsize == 2 && table[0, 0] == -32768 &&
        table[1, 0] == 32767
      loaded = Marshal.load(Marshal.dump(table))
      round_trip = loaded.xsize == 2 && loaded.ysize == 1 &&
        loaded[1, 0] == 32767
      Font.default_name, Font.default_size, Font.default_bold,
        Font.default_italic, Font.default_color,
        Font.default_out_color, Font.default_outline,
        Font.default_shadow = saved
      restored = Font.default_size == saved[1] &&
        Font.default_name == saved[0]
      30.times { frame }
      mark(34359738368) if inherited && independent &&
        clamped && explicit_ok && dup_ok && saturated &&
        grown && shrunk && round_trip && restored
    end
    def scene_tilemap_scroll
      # Tilemap scroll: map scenes assign tileset/autotiles/
      # map_data/priorities once, then scroll ox/oy per frame
      # inside a viewport and dispose on transfer.
      viewport = Viewport.new(0, 0, 320, 240)
      tilemap = Tilemap.new(viewport)
      defaults = tilemap.viewport.equal?(viewport) &&
        tilemap.visible && tilemap.ox == 0 && tilemap.oy == 0 &&
        tilemap.tileset.nil? && tilemap.map_data.nil? &&
        tilemap.autotiles.size == 7 &&
        tilemap.autotiles.all? { |a| a.nil? } &&
        tilemap.bitmaps.size == 9 &&
        Tilemap.registry.include?(tilemap)
      tilemap.tileset = Bitmap.new(256, 256)
      tilemap.tileset.fill_rect(0, 0, 32, 32, Color.new(90, 160, 90))
      tilemap.autotiles[0] = Bitmap.new(96, 128)
      tilemap.autotiles[1] = Bitmap.new(96, 128)
      data = Table.new(10, 8, 3)
      data[0, 0, 0] = 384; data[1, 0, 1] = 400; data[9, 7, 2] = 511
      tilemap.map_data = data
      tilemap.priorities = Table.new(1024)
      tilemap.priorities[384] = 0; tilemap.priorities[400] = 5
      tilemap.flags = Table.new(1024)
      tilemap.flags[400] = 1
      tilemap.flash_data = Table.new(10, 8)
      tilemap.flash_data[2, 3] = 7
      assigned = tilemap.map_data[9, 7, 2] == 511 &&
        tilemap.priorities[400] == 5 && tilemap.flags[400] == 1 &&
        tilemap.flash_data[2, 3] == 7 &&
        tilemap.autotiles[0].width == 96 &&
        tilemap.tileset.get_pixel(0, 0) == Color.new(90, 160, 90)
      masks = Tilemap.floor_shape_mask(0) == 255 &&
        Tilemap.floor_shape_mask(15) == 85 &&
        Tilemap.floor_shape_mask(32) == 17 &&
        Tilemap.floor_shape_mask(47) == 0
      other = Tilemap.new
      30.times do
        tilemap.ox += 2; tilemap.oy += 1
        tilemap.update
        frame
      end
      scrolled = tilemap.ox == 60 && tilemap.oy == 30 &&
        other.ox == 0 && other.oy == 0
      tilemap.visible = false
      hidden = !tilemap.visible && other.visible
      other.dispose
      tilemap.dispose
      viewport.dispose
      disposed = tilemap.disposed? && other.disposed? &&
        !Tilemap.registry.include?(tilemap) &&
        !Tilemap.registry.include?(other)
      mark(68719476736) if defaults && assigned && masks &&
        scrolled && hidden && disposed
    end
    def scene_value_objects
      # Color/Tone/Rect value objects: scripts copy them with
      # set(other), tweak channels with clamping, and Marshal
      # them inside save/database files.
      color = Color.new(300, -5, 128.5, 999)
      clamped = color.red == 255 && color.green == 0 &&
        color.blue == 128.5 && color.alpha == 255
      copy = Color.new(1, 2, 3, 4)
      copy.set(color)
      copied = copy == color && !copy.equal?(color)
      copy.red = 10
      independent = color.red == 255 && copy.red == 10
      loaded = Marshal.load(Marshal.dump(color))
      color_dump = color._dump.bytesize == 32 && loaded == color &&
        !loaded.equal?(color)
      tone = Tone.new(-300, 40, 300, 999)
      tone_clamped = tone.red == -255 && tone.green == 40 &&
        tone.blue == 255 && tone.gray == 255
      tone_copy = Tone.new(0, 0, 0)
      tone_copy.set(tone)
      tone_loaded = Marshal.load(Marshal.dump(tone))
      tone_ok = tone_copy == tone && tone_loaded == tone &&
        tone._dump.bytesize == 32 && Tone.new(1, 2, 3).gray == 0
      rect = Rect.new(4, 8, 32, 24)
      rect_copy = Rect.new
      rect_copy.set(rect)
      rect_copy.x = 9
      rect_ok = rect_copy == Rect.new(9, 8, 32, 24) &&
        rect.x == 4 && !rect.empty? && Rect.new.empty? &&
        Rect.new(0, 0, 0, 10).empty? &&
        Marshal.load(Marshal.dump(rect)) == rect
      dup_color = color.dup
      dup_color.blue = 1
      dup_ok = color.blue == 128.5 && dup_color.blue == 1
      30.times { frame }
      mark(137438953472) if clamped && copied && independent &&
        color_dump && tone_clamped && tone_ok && rect_ok && dup_ok
    end
    def scene_sprite_transform
      # Sprite transform: character/picture scripts crop src_rect
      # per animation frame, zoom/mirror/rotate, flash on hit, and
      # dup sprites for shadows; clamps keep bad values sane.
      viewport = Viewport.new(0, 0, 320, 240)
      sprite = Sprite.new(viewport)
      bitmap = Bitmap.new(96, 128)
      bitmap.fill_rect(0, 0, 96, 128, Color.new(30, 120, 200))
      sprite.bitmap = bitmap
      full = sprite.src_rect == Rect.new(0, 0, 96, 128) &&
        sprite.width == 96 && sprite.height == 128 &&
        sprite.viewport.equal?(viewport) && sprite.visible &&
        sprite.opacity == 255 && sprite.blend_type == 0 &&
        sprite.bush_depth == 0 && sprite.bush_opacity == 128 &&
        sprite.zoom_x == 1.0 && sprite.zoom_y == 1.0 &&
        sprite.angle == 0 && !sprite.mirror &&
        Sprite.registry.include?(sprite)
      sprite.src_rect = Rect.new(32, 64, 32, 32)
      sprite.x = 100; sprite.y = 80; sprite.z = 5
      sprite.ox = 16; sprite.oy = 32
      sprite.zoom_x = 2.0; sprite.zoom_y = 0.5
      sprite.angle = 45; sprite.mirror = true
      sprite.color = Color.new(10, 20, 30, 40)
      sprite.tone = Tone.new(-10, 20, 30, 40)
      cropped = sprite.width == 32 && sprite.height == 32 &&
        sprite.src_rect.x == 32 && sprite.src_rect.y == 64
      sprite.opacity = 999; sprite.blend_type = 9
      sprite.bush_depth = -4; sprite.bush_opacity = -1
      clamped = sprite.opacity == 255 && sprite.blend_type == 2 &&
        sprite.bush_depth == 0 && sprite.bush_opacity == 0
      sprite.opacity = -5; sprite.blend_type = -1
      clamped = clamped && sprite.opacity == 0 &&
        sprite.blend_type == 0
      sprite.opacity = 200; sprite.blend_type = 1
      sprite.bush_depth = 12; sprite.bush_opacity = 90
      sprite.flash(Color.new(255, 0, 0, 200), 10)
      flash_start = sprite.flash_rgba == [255, 0, 0, 200]
      5.times { sprite.update; frame }
      flash_mid = sprite.flash_rgba == [255, 0, 0, 100]
      copy = sprite.dup
      copy.src_rect.x = 0; copy.color.red = 99
      copy.tone.red = 99; copy.x = 1
      dup_ok = sprite.src_rect.x == 32 && sprite.color.red == 10 &&
        sprite.tone.red == -10 && sprite.x == 100 &&
        copy.bitmap.equal?(bitmap) &&
        copy.flash_rgba == [255, 0, 0, 100]
      5.times { sprite.update; frame }
      flash_done = sprite.flash_rgba.nil?
      sprite.flash(Color.new(0, 255, 0, 255), 0)
      flash_done = flash_done && sprite.flash_rgba.nil?
      copy.dispose
      sprite.bitmap = nil
      cleared = sprite.bitmap.nil? &&
        sprite.src_rect == Rect.new(0, 0, 0, 0) &&
        sprite.width == 0 && !bitmap.disposed?
      sprite.dispose
      viewport.dispose
      disposed = sprite.disposed? && copy.disposed? &&
        !Sprite.registry.include?(sprite) &&
        !Sprite.registry.include?(copy)
      bitmap.dispose
      mark(274877906944) if full && cropped && clamped &&
        flash_start && flash_mid && dup_ok && flash_done &&
        cleared && disposed
    end
    def scene_window_metrics
      # Window metrics: menu/message scripts size contents from
      # padding, fade opacity layers, move/resize windows, and
      # read text colours from the 128x128 windowskin palette.
      win = Window.new(10, 20, 200, 120)
      defaults = win.x == 10 && win.y == 20 && win.width == 200 &&
        win.height == 120 && win.padding == 12 &&
        win.padding_bottom == 12 && win.contents_width == 176 &&
        win.contents_height == 96 && win.opacity == 255 &&
        win.back_opacity == 255 && win.contents_opacity == 255 &&
        win.openness == 255 && win.open? && !win.close? &&
        win.active && win.visible && win.arrows_visible &&
        !win.pause && win.cursor_rect == Rect.new(0, 0, 0, 0) &&
        win.windowskin.nil? && win.contents.nil? &&
        Window.registry.include?(win)
      win.padding = 16; win.padding_bottom = 20
      padded = win.contents_width == 168 &&
        win.contents_height == 84
      win.padding = -5; win.padding_bottom = -1
      padded = padded && win.padding == 0 &&
        win.padding_bottom == 0 && win.contents_width == 200 &&
        win.contents_height == 120
      win.padding = 12; win.padding_bottom = 12
      win.opacity = 999; win.back_opacity = -3
      win.contents_opacity = 300; win.openness = -1
      clamped = win.opacity == 255 && win.back_opacity == 0 &&
        win.contents_opacity == 255 && win.openness == 0 &&
        win.close? && !win.open?
      win.opacity = 180; win.back_opacity = 200
      win.contents_opacity = 150; win.openness = 255
      clamped = clamped && win.opacity == 180 &&
        win.back_opacity == 200 && win.contents_opacity == 150 &&
        win.open?
      moved = win.move(30, 40, 160, 96).equal?(win) &&
        win.x == 30 && win.y == 40 && win.width == 160 &&
        win.height == 96 && win.contents_width == 136 &&
        win.contents_height == 72
      win.width = -10; win.height = -10
      moved = moved && win.width == 0 && win.height == 0 &&
        win.contents_width == 0 && win.contents_height == 0
      win.move(30, 40, 160, 96)
      win.padding = 100; win.padding_bottom = 100
      moved = moved && win.contents_width == 0 &&
        win.contents_height == 0
      win.padding = 12; win.padding_bottom = 12
      win.cursor_rect = Rect.new(4, 8, -10, 24)
      cursor = win.cursor_rect.x == 4 && win.cursor_rect.y == 8 &&
        win.cursor_rect.width == 0 && win.cursor_rect.height == 24
      win.cursor_rect = Rect.new(0, 0, 120, 24)
      cursor = cursor && win.cursor_rect.width == 120
      white = win.text_color(0)
      no_skin = white.red == 255 && white.green == 255 &&
        white.blue == 255 && white.alpha == 255 &&
        win.frame_bitmap.nil?
      small = Bitmap.new(64, 64)
      win.windowskin = small
      wrong_size = win.text_color(1).red == 255 &&
        win.frame_bitmap.nil?
      small.dispose
      skin = Bitmap.new(128, 128)
      skin.fill_rect(64, 96, 8, 8, Color.new(10, 20, 30))
      skin.fill_rect(72, 96, 8, 8, Color.new(40, 50, 60))
      skin.fill_rect(120, 120, 8, 8, Color.new(70, 80, 90))
      win.windowskin = skin
      c0 = win.text_color(0); c1 = win.text_color(1)
      c31 = win.text_color(31)
      palette = c0.red == 10 && c0.green == 20 && c0.blue == 30 &&
        c1.red == 40 && c1.green == 50 && c1.blue == 60 &&
        c31.red == 70 && c31.green == 80 && c31.blue == 90 &&
        win.text_color(99).red == 70 &&
        win.text_color(-3).red == 10
      frame = win.frame_bitmap
      framed = !frame.nil? && frame.width == 160 &&
        frame.height == 96 && win.frame_bitmap.equal?(frame)
      contents = Bitmap.new(win.contents_width, win.contents_height)
      contents.draw_text(0, 0, 136, 24, 'Metrics')
      win.contents = contents
      framed = framed && win.contents.equal?(contents)
      10.times { frame }
      skin.dispose
      after_dispose = win.text_color(0).red == 255 &&
        win.frame_bitmap.nil?
      win.dispose
      disposed = win.disposed? &&
        !Window.registry.include?(win) && !contents.disposed?
      contents.dispose
      mark(549755813888) if defaults && padded && clamped &&
        moved && cursor && no_skin && wrong_size && palette &&
        framed && after_dispose && disposed
    end
    def scene_audio_direct
      # Direct Audio module surface (not via RPG::BGM etc.):
      # volume/pitch clamps, start-position floor, fade/stop
      # clearing state and position, setup_midi no-op, plus a
      # screen-size Graphics.snap_to_bitmap.
      Audio.drain_commands
      Audio.bgm_play('DirectBgm', 250, 10, -50)
      Audio.bgs_play('DirectBgs', -5, 999, 700)
      Audio.me_play('DirectMe')
      Audio.se_play('DirectSe', 55, 130)
      playing = Audio.state(:bgm) == ['DirectBgm', 100, 50] &&
        Audio.state(:bgs) == ['DirectBgs', 0, 150] &&
        Audio.state(:me) == ['DirectMe', 100, 100] &&
        Audio.state(:se) == ['DirectSe', 55, 130] &&
        Audio.bgm_pos == 0 && Audio.bgs_pos == 700
      Audio.bgm_fade(-100)
      Audio.bgs_stop
      Audio.me_fade(250)
      Audio.se_stop
      stopped = Audio.state(:bgm).nil? && Audio.state(:bgs).nil? &&
        Audio.state(:me).nil? && Audio.state(:se).nil? &&
        Audio.bgm_pos == 0 && Audio.bgs_pos == 0
      Audio.setup_midi
      Audio.drain_commands
      snap = Graphics.snap_to_bitmap
      snapped = snap.is_a?(Bitmap) &&
        snap.width == Graphics.width &&
        snap.height == Graphics.height && !snap.disposed?
      snap.dispose
      mark(1099511627776) if playing && stopped && snapped &&
        snap.disposed?
    end
    def scene_soak
      # 1800 frames (30s at 60fps simulated) with moving sprites,
      # per-frame scene publishing, periodic Bitmap churn and
      # GC.start; registries must not leak disposed sprites.
      registry_before = Sprite.registry.size
      sprites = []
      8.times do |j|
        s = Sprite.new
        s.bitmap = Bitmap.new(32, 32)
        s.bitmap.fill_rect(0, 0, 32, 32, Color.new(40 + j * 20, 80, 160))
        sprites << s
      end
      start_count = Graphics.frame_count
      gc_before = GC.count
      churn = 0
      1800.times do |i|
        sprites.each_with_index do |s, j|
          s.x = (i * (j + 1)) % 400
          s.y = (i + j * 16) % 300
          s.opacity = 128 + ((i + j) % 128)
          s.update
        end
        if i % 60 == 59
          tmp = Bitmap.new(64, 64)
          tmp.fill_rect(0, 0, 64, 64, Color.new(i % 256, 64, 64))
          tmp.dispose
          churn += 1
          GC.start
        end
        frame
      end
      sprites.each { |s| s.dispose }
      mark(1048576) if Graphics.frame_count - start_count == 1800 &&
        churn == 30 && GC.count > gc_before &&
        sprites.all? { |s| s.disposed? } &&
        Sprite.registry.size == registry_before
    end
    def save_game(root)
      data = { 'actor' => @actor.to_h, 'x' => @player_x,
        'y' => @player_y, 'chest' => @chest_open,
        'enemy' => @enemy_defeated }
      save_data(data, File.join(root, 'Save01'))
    end
    def load_game(root)
      data = load_data(File.join(root, 'Save01'))
      restored = Actor.from_h(data['actor'])
      ok = restored.gold == @actor.gold &&
        restored.level == @actor.level &&
        data['x'] == @player_x && data['y'] == @player_y &&
        data['chest'] == true && data['enemy'] == true
      @actor = restored
      ok
    end
  end
end

SampleGame.run(QuestRuby.game_root)
QUESTRUBY_SAMPLE_RUBY
keys = [Input::C, Input::RIGHT, Input::RIGHT, Input::RIGHT,
  Input::RIGHT, Input::C, Input::C, Input::C, Input::B,
  Input::C, Input::DOWN, Input::C, Input::DOWN, Input::C,
  Input::C, Input::DOWN, Input::C, Input::B, Input::C, Input::C]
# No presenter on the emulator: a no-op frame pump bypasses the
# host_await_frame real-time pacing in Graphics.update, which
# otherwise burns the 30s eval timeout across three generations.
QuestRuby.frame_pump = proc { |n| }
# No presenter: stub host_publish_scene (counting, returns nil so
# no bitmap fetch) - publishing screen-size tilemap layers as CSV
# per frame is the emulator timeout, not game logic. Restored after.
${'$'}sample_publish_calls = 0
${'$'}sample_had_hps = QuestRuby.respond_to?(:host_publish_scene)
class << QuestRuby; alias_method :sample_orig_hps, :host_publish_scene if QuestRuby.respond_to?(:host_publish_scene); end
def QuestRuby.host_publish_scene(payload); ${'$'}sample_publish_calls += 1; nil; end
# Diagnostic encoding: each generation code is SampleGame.result
# (stage bitmask, 34359738367 = all stages incl. parallax
# + soak) plus 34359738368 when every other harness check also passes. Any
# mismatch raises with the three codes, so a failure shows exactly
# which generation and which stages completed; success returns
# Long.MAX_VALUE.
codes = []
[['rxdata', 640, 480, 40], ['rvdata', 544, 416, 60],
 ['rvdata2', 544, 416, 60]].each do |ext, w, h, rate|
  root = '${runtimeRoot.absolutePath}/questruby_sample_game_' + ext
  FileUtils.rm_rf(root)
  FileUtils.mkdir_p(root + '/Data')
  tiles = Table.new(10, 8)
  pass = []
  8.times do |y|
    10.times do |x|
      tiles[x, y] = (x + y) % 4
      pass << ((x == 0 || y == 0 || x == 9 || y == 7) ? 0 : 1)
    end
  end
  save_data({ 'width' => 10, 'height' => 8, 'tiles' => tiles,
    'pass' => pass }, root + '/Data/Map001')
  save_data({ 'width' => 8, 'height' => 6,
    'tiles' => Table.new(8, 6), 'pass' => Array.new(48, 1) },
    root + '/Data/Map002')
  actor = RPG::Actor.new
  actor.id = 1; actor.name = 'Hero'; actor.class_id = 1
  actor.parameters[0, 1] = 50
  klass = RPG::Class.new
  klass.id = 1; klass.name = 'Fighter'
  klass.learnings << RPG::Class::Learning.new
  skill = RPG::Skill.new
  skill.id = 1; skill.name = 'Spark'; skill.sp_cost = 3
  skill.power = 20
  item = RPG::Item.new
  item.id = 1; item.name = 'Potion'; item.price = 50
  item.recover_hp = 10; item.consumable = true
  herb = RPG::Item.new
  herb.id = 2; herb.name = 'Herb'; herb.price = 10
  herb.recover_hp = 5; herb.consumable = true
  weapon = RPG::Weapon.new
  weapon.id = 1; weapon.name = 'Sword'; weapon.price = 30
  weapon.atk = 5
  armor = RPG::Armor.new
  armor.id = 1; armor.name = 'Shield'; armor.price = 25
  armor.pdef = 3
  enemy = RPG::Enemy.new
  enemy.id = 1; enemy.name = 'Slime'; enemy.maxhp = 30
  enemy.atk = 4; enemy.exp = 25; enemy.gold = 30
  system = RPG::System.new
  system.party_members = [1]; system.start_map_id = 1
  system.start_x = 1; system.start_y = 1
  system.words.gold = 'Gold'
  system.switches = [nil, 'Chest', 'Slime beaten']
  system.variables = [nil, 'Gold found', 'Turns']
  save_data([nil, actor], root + '/Data/Actors.' + ext)
  save_data([nil, klass], root + '/Data/Classes.' + ext)
  save_data([nil, skill], root + '/Data/Skills.' + ext)
  save_data([nil, item, herb], root + '/Data/Items.' + ext)
  save_data([nil, enemy], root + '/Data/Enemies.' + ext)
  save_data([nil, weapon], root + '/Data/Weapons.' + ext)
  save_data([nil, armor], root + '/Data/Armors.' + ext)
  save_data(system, root + '/Data/System.' + ext)
  rtp_root = root + '_rtp'
  FileUtils.rm_rf(rtp_root)
  FileUtils.mkdir_p(rtp_root + '/Graphics/Pictures')
  png_chunk = lambda do |type, data|
    [data.bytesize].pack('N') + type + data +
      [Zlib.crc32(type + data)].pack('N')
  end
  ihdr = [2, 2, 8, 6, 0, 0, 0].pack('NNCCCCC')
  raw = [0, 0, 255, 0, 255, 0, 255, 0, 255,
    0, 0, 255, 0, 255, 0, 255, 0, 255].pack('C*')
  png = [137, 80, 78, 71, 13, 10, 26, 10].pack('C*') +
    png_chunk.call('IHDR', ihdr) +
    png_chunk.call('IDAT', Zlib::Deflate.deflate(raw)) +
    png_chunk.call('IEND', '')
  File.binwrite(rtp_root + '/Graphics/Pictures/rtp_marker.png', png)
  entries = [[1, 'SampleGame', Zlib::Deflate.deflate(sample_src)]]
  save_data(entries, root + '/Data/Scripts.' + ext)
  queue = []
  keys.each { |k| queue << (1 << k); queue << 0 }
  QuestRuby.input_source = proc { queue.shift || 0 }
  begin
    ${'$'}sample_publish_calls = 0
    n = QuestRuby::Boot.load_game_scripts(root, [rtp_root])
    ok = n == 1 && ${'$'}sample_publish_calls > 0 &&
      SampleGame.player_x == 2 && SampleGame.player_y == 2 &&
      Graphics.width == w && Graphics.height == h &&
      Graphics.frame_rate == rate &&
      SampleGame.actor.level == 2 && SampleGame.actor.gold == 5 &&
      File.exist?(root + '/Save01')
    codes << (SampleGame.result + (ok ? 2199023255552 : 0))
  rescue => e
    codes << -1
    QuestRuby.last_error = ext + ': ' + e.class.to_s + ': ' + e.message
  end
  QuestRuby.input_source = nil
  FileUtils.rm_rf(root)
  FileUtils.rm_rf(rtp_root)
end
QuestRuby.frame_pump = nil
class << QuestRuby; if ${'$'}sample_had_hps; alias_method :host_publish_scene, :sample_orig_hps; remove_method :sample_orig_hps; else; remove_method :host_publish_scene; end; end
Graphics.resize_screen(640, 480); Graphics.frame_rate = 60
Font.default_name = nil
unless codes == [4398046511103, 4398046511103, 4398046511103]
  raise 'sample codes ' + codes.inspect
end
9223372036854775807
                """.trimIndent(),
                9223372036854775807L,
            )
        }
    }

    private fun assertEval(engine: RubyEngineThread, script: String, expected: Long) {
        val actual = engine.evalLong(script).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        assertEquals(
            "eval failed, lastError=" + NativeSmoke.lastError(),
            expected,
            actual,
        )
    }

    private companion object {
        const val TIMEOUT_SECONDS = 30L

        // The native interpreter is pinned to the first thread that
        // starts it, and a recycled pthread id can make a fresh
        // engine thread look like that thread to pthread_equal,
        // crashing the process (CI run 53082578762). All tests
        // therefore share one long-lived engine, configured once.
        private val engineInstance: RubyEngineThread by lazy {
            RubyEngineThread()
        }
        private var engineConfigured: Boolean = false

        @Synchronized
        fun sharedEngine(): RubyEngineThread {
            if (!engineConfigured) {
                val context =
                    InstrumentationRegistry.getInstrumentation().targetContext
                val runtimeRoot = File(context.filesDir, "questruby-runtime")
                StdlibExtractor.extractIfNeeded(context, runtimeRoot)
                // configure() is false when the interpreter already
                // runs on the shared thread; probe instead of failing.
                if (!engineInstance.configure(runtimeRoot.absolutePath)
                        .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                ) {
                    assertEquals(
                        42L,
                        engineInstance.evalLong("40 + 2")
                            .get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    )
                }
                engineConfigured = true
            }
            return engineInstance
        }
    }
}
