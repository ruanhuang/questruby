# Graphics frame pump: design

Status: shim hook pushed 2027-01-01 (commit ae2132f,
QuestRuby.frame_pump called per Graphics.update/wait frame,
fake-pump asserts), CI proof pending; Kotlin FramePump pacing +
SoftwareRenderer framebuffer slices prepared locally, no
Canvas presenting yet.
Today `Graphics.update` in the
compat shim only increments `frame_count`; nothing is drawn and no
pacing happens, so a game loop would spin as fast as Ruby allows.
This note plans the first real frame pump (Phase 3) without
committing to a renderer yet.

## Requirements

- The game script owns the loop (`loop { Graphics.update; ... }`
  or `rgss_main`); the host must never call into Ruby from the UI
  thread. The Ruby thread stays the single interpreter thread.
- `Graphics.update` must pace to `frame_rate` (shim default 60,
  clamped 10..120; RGSS1 games expect a 40 FPS default per
  docs/COMPATIBILITY.md, so the boot path should set it per
  detected version), present one frame, and poll input state so
  `Input.update`/`press?` see a consistent snapshot per frame.
- `Graphics.wait(n)`, `fadeout`/`fadein`, `freeze`/`transition`
  keep their current observable semantics (frame_count, brightness)
  while gaining real pacing/presenting through the same pump.
- Surface loss (rotation, backgrounding) must not crash the game:
  frames are skipped or the pump blocks briefly, and drawing
  resumes when a surface returns. `RGSSReset`/`SystemExit` still
  propagate as control flow (docs/ERROR-REPORTING.md).
- No proprietary assets; test scenes are synthetic sprites/bitmaps
  authored in-repo. Apache-2.0 throughout; any renderer component
  needs a license entry first (none planned: Android Canvas/OpenGL
  ES are platform APIs).

## Planned shape

- Kotlin: `FramePump` interface with `awaitFrame(): Long`
  (monotonic frame timestamp) and `present(scene)`; the production
  implementation wraps a `SurfaceView`/`Choreographer` vsync on the
  UI side and hands timestamps to the Ruby thread through a
  blocking queue, so the Ruby thread blocks in `Graphics.update`
  until the next vsync instead of busy-waiting.
- Native/shim: `Graphics.update` calls a bridge hook
  (`QuestRuby.frame_pump`) when installed, falling back to the
  current counter-only behaviour on host smoke, so host tests keep
  proving logic without a surface.
- Rendering order stays data-driven: sprites/viewports register in
  z-order in Ruby; the pump presents a snapshot list. The first
  renderer is deliberately simple (software blit of CPU bitmaps to
  a Canvas) to prove pacing and ordering before any GL work.

## Acceptance criteria for the first slice

- Host JVM tests with a fake pump: `awaitFrame` pacing math
  (frame interval from frame_rate, late-frame catch-up capped),
  queue hand-off order, surface-loss skip.
- Host smoke: with a fake Ruby-side pump installed, `Graphics.wait`
  and `update` call it the expected number of times and
  `frame_count` still advances exactly as today.
- Instrumented test: synthetic scene (one coloured sprite bitmap)
  presented for N frames on the emulator; assert frame_count and
  that the pump delivered N vsync timestamps, without asserting
  exact wall-clock timing.
