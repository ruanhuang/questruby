# Architecture

Draft, pre-alpha. Decisions marked "spike" are not settled yet.

## Shape

- `questruby` Android library (AAR): public Kotlin API for the host app, native
  core (C++) for the interpreter bindings, rendering, and audio.
- `sample` app: the smallest possible host, used for manual testing.
- The host app owns storage access, permissions, lifecycle, and any virtual
  controls. The library receives a game directory (or archive) plus optional
  RTP directories and a surface to render into.

## Layers

1. **Game source** - plain directory first; encrypted RGSSAD archives
   (`.rgssad`, `.rgss2a`, `.rgss3a`) later, reading only files the user
   supplied. Case-insensitive path lookup, because games were authored on
   Windows. Path traversal outside the game/RTP roots is rejected.
2. **Ruby interpreter** - spike: CRuby (BSD-2-Clause option) is the leading
   candidate because RGSS scripts need full MRI behavior: Marshal, zlib,
   encodings, `eval`. mruby (MIT) embeds easily but lacks too much of MRI
   for unmodified games. A compatibility shim written by this project will
   cover Ruby 1.8/1.9-isms (`Fixnum`, `File.exists?`, `$KCODE`, encoding
   tags) on top of a modern CRuby.
3. **RGSS API bindings** - written from scratch: `Graphics`, `Input`,
   `Audio`, `Bitmap`, `Sprite`, `Window`, `Plane`, `Tilemap`, `Viewport`,
   `Color`, `Tone`, `Rect`, `Table`, `Font`, the `RPG::*` data classes, and
   a `Win32API` stub. One codebase, versioned behavior for RGSS 1/2/3.
4. **Rendering** - OpenGL ES. `Bitmap` is a CPU RGBA buffer uploaded as a
   texture; sprites/windows/planes/tilemaps composite in z-order with
   viewport clipping, opacity, blend modes, tone, and color.
5. **Audio** - BGM/BGS/ME/SE mixing on Android audio output (Oboe is the
   Apache-2.0 candidate). Decoders must be permissively licensed
   (stb_vorbis, dr_libs, minimp3 class). MIDI is a later phase.
6. **Input** - host feeds keyboard/gamepad/touch events; the library maps
   them to RGSS `Input` constants and frame-accurate trigger/repeat state.

## Threading

The Ruby script runs on a dedicated engine thread. `Graphics.update` is the
frame pump: it presents, waits for the frame budget (40 FPS RGSS1, 60 FPS
RGSS2/3 by default), and polls input. Host lifecycle events (pause/resume/
surface loss) are delivered to the engine thread as messages; the script is
never touched from the UI thread.

## Testing

- Unit tests for pure logic (detection, path lookup, Marshal fixtures).
- Synthetic test games written by this project (our own Ruby scripts and
  generated data), never commercial games or extracted default scripts.
- CI builds the AAR and sample APK and runs unit tests on every push.
  Emulator smoke tests join once a synthetic game can boot.

## Packaged Ruby runtime layout (decided 2026-12-30, emulator slice b)

- Native: `libquestruby.so` + `libruby.so` in `jniLibs/<abi>/` (SONAME /
  DT_NEEDED patched to `libruby.so`, CI-verified). CRuby extensions
  (zlib, encodings/transcoding, ...) are to be static-linked into
  libruby (`--with-static-linked-ext`, to verify next) instead of
  shipping extension `.so` files: that avoids per-extension DT_NEEDED
  patching and dlopen from the app data directory.
- Stdlib: CRuby 3.4.0 `.rb` files ship as AAR assets under
  `assets/questruby/ruby/3.4.0/`; the host extracts them once to
  `<filesDir>/questruby-runtime/` so the tree is
  `<runtimeRoot>/lib/ruby/3.4.0/...`, then calls
  `NativeSmoke.configure(runtimeRoot)` before the first eval. Native
  init passes `-I<runtimeRoot>/lib/ruby/3.4.0` and
  `-I<runtimeRoot>/lib/ruby/3.4.0/<arch>-linux-android` to
  `ruby_options`, which fixes `$LOAD_PATH` at startup; there is no
  installed prefix on Android to derive it from.
- Not yet proven: static-linked extensions build/load, asset extraction,
  and any on-device execution (emulator slice d).
