# Window snapshot design

Status: contents + frame slices pushed 2027-01-01 (commits
2712f05, 07219d2); scene publish to HostBridge was blocked by
Float color channels in rgba_rows, fixed in commit b0667a3,
CI proof pending. The frame is composed in Ruby
into a cached Bitmap from a 128x128 windowskin and published as
a scene row before the contents row (same z/order, insertion
order breaks the tie).

## Problem

Menus and message boxes are Windows. The scene snapshot
(docs/SCENE-SNAPSHOT.md) carries only Sprite rows, so a game that
opens a window would show the map with no UI over it.

## Constraints

- Clean-room: the windowskin tile layout is engine behaviour that
  must be verified from public documentation or black-box tests
  before any compatibility is claimed. Until then, do not guess a
  tile layout and call it RGSS-compatible.
- Reuse the proven path: bitmap pixels cross JNI only on version
  change, the presenter never calls into Ruby, one publish per
  `Graphics.update`.
- Windows interleave with Sprites by z/order, so window rows must
  join the same ordering as sprite rows, not a separate layer.

## Planned shape

1. Registry: `Window` gains the same creation-order registry as
   `Sprite` (pruned on dispose), so snapshots can enumerate live
   windows in a stable order.
2. Row kind: not needed for contents. A contents row has exactly
   the sprite-row shape (bitmap at a position with clip/opacity),
   so it reuses the 16-field row unchanged; Sprite and Window share
   one scene-order counter so z/order interleaving is exact. A kind
   field is only reconsidered if the frame slice needs one.
3. Contents first: a window contributes its `contents` Bitmap as a
   row at `(x + padding - ox, y + padding - oy)` clipped to the
   window's inner rect, with `contents_opacity` and openness
   scaling. This needs no windowskin knowledge and already shows
   text/menus drawn into contents.
4. Frame second (implemented locally 2027-01-01): composed in
   Ruby into a cached Bitmap (rebuilt on resize/skin version/
   back_opacity/padding/ox/oy/active/cursor change; tone not yet
   applied), reusing the bitmap-version fetch path.

## Windowskin layout evidence (VX/VX Ace, 128x128)

Recorded 2027-01-01 from public documentation, not from any
implementation: the VX Ace windowskin is 128x128 in 64x64
quarters. Top-left: background, stretched to the window inset
by 2 px. Bottom-left: background pattern, tiled over it.
Top-right: frame and scroll arrows; 16x16 corners, sides tiled
at 16 px thickness. Bottom-right quarter split again: cursor
(32x32, 2 px periphery, rest stretched), pause sign (four
16x16 patterns), and text colors (four rows of eight 8x8
cells). Sources: community explanation of the default system
window image (rpgmakerchat.com thread 105382, quoting the
layout table) and an RGSS overview noting 192x128 XP vs
128x128 VX/Ace skins (vectree.io/c/rgss). XP's 192x128 layout
is NOT yet verified: skins that are not exactly 128x128
produce no frame row rather than a guessed one. Arrows and
the pause sign are not drawn yet; `Window#text_color` samples
the centre of each 8x8 palette cell (assumption, synthetic
asserts only).
5. Opacity family: `opacity` scales the frame, `back_opacity` the
   background, `contents_opacity` the contents; openness scales
   height around the window centre during open/close animation.

## Acceptance criteria for the contents slice

- Host smoke: synthetic window with contents bitmap yields the exact
  row (position with padding/ox/oy, clip, opacity); invisible,
  disposed and contents-less windows yield no row; z/order
  interleaves with a sprite row.
- Host JVM: row-kind parsing; malformed kind rejected; conversion
  to renderer sprites unchanged for kind 0.
- Instrumented: Ruby window + contents -> Graphics.update ->
  HostBridge -> renderer exact pixels on the emulator.

## Out of scope

Scroll arrows, pause sign, tone application, openness height
scaling (opacity scaling only, as for contents), XP 192x128
skin layout, and cursor blink/inactive dimming. Each waits for
verified evidence and its own synthetic asserts.
