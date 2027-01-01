# Scene snapshot: design

Status: slices A+B (shim registry + snapshot rows + bitmap version,
Kotlin holder/cache) pushed 2027-01-01; slice C (JNI publish hook:
`Graphics.update` -> `QuestRuby.publish_scene` ->
`HostBridge.publishScene/publishBitmap`, bitmap fetched only on
version change) written locally, CI proof pending. The JNI payload is
provisionally comma-joined integers so no new CRuby array exports are
needed; a packed binary encoding is a later optimization. Presenter
thread wiring is still to come. SoftwareRenderer +
CanvasPresenter exist host/emulator-side; nothing yet carries the
Ruby-side Sprite/Viewport state across to them.

## Problem

`Graphics.update` now paces through the host bridge, but presents
nothing: the shim's Sprite/Viewport/Bitmap objects live in Ruby, and
the renderer consumes Kotlin `SpriteSnapshot` values. A game loop
would run at frame rate over a blank surface.

## Planned shape

- Ruby side: the shim keeps a registry of live Sprites (weak
  references, pruned on dispose) in creation order. On
  `Graphics.update`, after pacing, it builds a flat snapshot array:
  per visible sprite with a bitmap, one row of
  `[z, order, x, y, src_x, src_y, src_w, src_h, opacity,
  clip_x, clip_y, clip_w, clip_h, bitmap_id, bitmap_version,
  bitmap_width]` (visible/disposed sprites are filtered out), where
  `bitmap_id`
  identifies the Bitmap object and clip comes from its viewport
  (full frame when none). Window/Plane/Tilemap join later slices;
  they are not claimed here.
- Bitmap pixels cross only when changed: each Bitmap carries a
  dirty flag + version counter bumped by set_pixel/blt/clear and
  friends. The snapshot lists `[bitmap_id, version]` pairs the host
  does not yet hold; pixel rows are fetched through a
  `QuestRuby.bitmap_rows(id)` hook only for those, so a static scene
  crosses as small integers per frame.
- Kotlin side: `SceneSnapshot` holder (latest wins, same pattern as
  InputSnapshotHolder) plus a bitmap cache keyed by id+version
  converting rows to the renderer's RGBA layout. The presenter
  thread renders the latest snapshot into the framebuffer and
  presents it; it never calls into Ruby.
- Threading: snapshot building happens on the Ruby thread inside
  `Graphics.update` (before the pacing wait, so the presenter can
  draw while Ruby sleeps); publishing is a single atomic reference
  swap. No locks cross the JNI boundary.

## Acceptance criteria for the first slice

- Host smoke: synthetic scene (two sprites, one invisible, one
  disposed, viewport clip) yields the exact snapshot rows in
  z/order; dirty bitmap reported once, clean bitmap not re-listed.
- Host JVM: holder latest-wins + stale rejection; row-to-snapshot
  conversion with exact pixels through SoftwareRenderer.
- Instrumented: Ruby scene -> snapshot -> renderer -> Canvas pixels
  on the emulator for one synthetic frame.

## Out of scope for the first slice

Zoom/angle/tone/blend modes, Window contents, Tilemap, Plane
scrolling, and any GPU path. Each is a later slice with its own
synthetic asserts before compatibility is claimed.

## Status 2027-01-01

Slices A+B (Ruby snapshot rows + Kotlin holder/cache) are verified
on host and emulator. Slice C (Graphics.update publish hook through
JNI to HostBridge), slice D (SceneFrameRenderer) and the presenter
loop were pushed 2027-01-01 (commit 3cda200) and await CI proof.
`QuestRubyView` (public SurfaceView presenting the latest scene,
presenter thread bound to the surface lifecycle) plus sample wiring
are prepared locally and ride the next push; no surface pixels are
claimed until the instrumented lifecycle test and a synthetic-scene
present are green on the emulator. Window rows are designed in
docs/WINDOW-SNAPSHOT.md, not implemented.

## Row fields update 2027-01-01

Rows are 31 integers: z, order, x, y, src x/y/w/h, opacity,
clip x/y/w/h, bitmap id/version/width, dest w/h (zoom), mirror,
blend_type (0 normal, 1 addition, 2 subtraction), tone
r/g/b/gray, colour r/g/b/a, angle (milli-degrees), pivot x/y.
Sprite and Plane rows carry their real blend/tone/colour;
Window rows carry window tone, Tilemap rows are neutral
apart from viewport effects (below). Plane tiling honours
zoom_x/zoom_y (dest size and tile step scale, scroll offset
scales with zoom). Renderer tone/colour formulas are
provisional: grey mixes toward luminance, tone channels add,
colour mixes by its alpha. Sprite angle rotates
counter-clockwise (RGSS manual: up to 360 degrees CCW) about
the sprite origin (x, y) with nearest-neighbour inverse
sampling. Flash (Sprite/Viewport/Plane: colour alpha fades linearly
over `duration` update calls, `flash(nil, d)` cancels).
Viewport tone merges into contained rows' tone fields
(tones add clamped), but viewport colour/flash is NOT
merged into rows: each visible viewport with a colour
or flash emits one overlay row over its whole rect
(cached 1x1 solid bitmap of the composited colour,
opacity = composited alpha, z at the top of the
viewport group), so it covers empty background (a
flash-only viewport still flashes the screen) and is
never applied twice. Object colour/flash still
alpha-composite into the object's own row. Graphics.brightness below
255 appends a full-screen black overlay row (opacity
255 - brightness, cached 1x1 bitmap stretched to the
screen, z 10000000) so fadeout/fadein darken the frame.
Graphics.fadeout(duration)/fadein(duration) step
brightness linearly to 0/255 over duration frames,
calling Graphics.update each step (provisional blocking
reading; duration 0 is instant);
at 255 no overlay row is emitted. Sprite bush_depth
splits the row: the bottom bush_depth source rows form
a second row at bush_opacity (scaled by sprite opacity,
zoom-aware dest split; skipped while angle is non-zero,
provisional). Sprite wave_amp above 0 splits the row
into horizontal bands (at most 128) offset by
round(wave_amp * sin(wave_phase + 2*pi*y/wave_length))
screen pixels, provisional; skipped with bush_depth or
a non-zero angle. Sprite#update advances wave_phase by
wave_speed / 60 degrees (provisional: the RGSS manual
states the phase updates each update call and the
default speed is 360, read here as one full cycle per
second at 60 fps), wrapping at 360. Graphics.freeze captures the
snapshot payload and publish_scene replays it until
Graphics.transition(duration, filename, vague) crossfades
over duration frames: each step publishes the current
scene with the frozen rows on top (z + 20000000) at
opacity scaled by the remaining fraction, increments
frame_count and paces like Graphics.update; the final
step publishes the current scene alone and clears the
frozen payload. With a filename that loads as a Bitmap
(`Bitmap#loaded?`), the transition is masked instead: freeze
also captures the composed scene bitmap, and each step
publishes one full-screen overlay row whose per-pixel alpha
is the frozen alpha scaled by the mask luminance (dark mask
areas clear first; vague is the luminance width of the
soft boundary, 0 = hard edge; mask stretched to the screen,
provisional). A missing/unloadable filename falls back to
the crossfade.

Row z for objects inside a viewport encodes the viewport
group first: row_z = clamp(vp.z, -900, 900) * 10000 +
clamp(object z, -5000, 4999), so viewport ordering
dominates object z (provisional encoding; objects
without a viewport keep their raw z, and the brightness
overlay at z 10000000 stays above every viewport row).

Graphics.snap_to_bitmap composes the current scene rows
into a screen-sized Bitmap per pixel with the same
formulas as the software renderer (source rect, dest
size, clip, opacity, mirror, tone, colour, blend_type,
angle (same inverse sampling about the pivot) and the
brightness overlay honoured).
