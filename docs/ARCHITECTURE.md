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
2. **Ruby interpreter** - decided 2026-12-30 (see decision record below):
   CRuby 3.4.13 under its BSD-2-Clause option, because RGSS scripts need
   full MRI behavior: Marshal, zlib, encodings, `eval`. mruby (MIT) is
   not used; reconsider only on new evidence with a written gap list. A compatibility shim written by this project will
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
  libruby (`--with-static-linked-ext`, symbol-verified in CI) instead of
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
- Not yet proven: stdlib asset extraction, `require` of static-linked
  extensions on Android, and arm64-v8a runtime execution (x86_64
  emulator execution is proven; see decision record).

## Interpreter decision record (Phase 1 spike step 6, 2026-12-30)

Decision: **CRuby 3.4.13** (BSD-2-Clause option; pin, SHA-256, and license
exceptions in `docs/LICENSE-POLICY.md`, attribution in `NOTICE`).

Evidence, all from GitHub Actions on the pinned source (no prebuilt
binaries committed):

- Cross-builds for arm64-v8a and x86_64 at API 26 with pinned NDK
  27.2.12479018; `libquestruby.so` + `libruby.so` packaged into the AAR
  and sample APK for both ABIs (SONAME/DT_NEEDED patched to `libruby.so`).
- Extensions static-linked into libruby (`--with-static-linked-ext`):
  ~191 `Init_` symbols per ABI including zlib, enc/encdb, Shift_JIS and
  Japanese transcoding, socket, stringio, digest, json. libruby.so is
  ~16.6 MB per ABI before stripping/size work.
- Host embedded smoke passes eval, GC.start, Marshal round-trips,
  UTF-8/Shift_JIS handling, and zlib Deflate/Inflate on synthetic data.
- Android x86_64 emulator instrumented test passes: loadLibrary,
  configure(runtimeRoot), and evalLong("40 + 2") == 42 on the dedicated
  Ruby thread (toolchain run 52723053374 and build run 52723053365,
  commit 1ff272b, both completed/success).

Known gaps: openssl, psych, bigdecimal, readline, and dbm/gdbm
extensions are absent (missing dependencies; add only if a phase needs
them, with license records first). Stdlib `.rb` asset extraction and
on-Android `require` are the next slice; arm64-v8a runtime execution
still needs a device/emulator proof.

Phase 2 Ruby 1.8/1.9 shim list (initial): `Fixnum`/`Bignum` aliases,
`File.exists?` and other removed `*.exists?` forms, `$KCODE`, string
encoding tags/default external encoding, `require` load-path behavior
for game scripts, and Marshal compatibility for user-supplied data.

