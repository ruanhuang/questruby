# Window snapshot design

Status: contents slice implemented locally 2027-01-01, awaiting
CI proof. No Window pixels are presented yet; the shim's
`Window` class holds state (position, size, z, opacity family,
openness, padding, cursor rect, tone, windowskin and contents
Bitmaps) and nothing renders it.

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
4. Frame second: only after the windowskin layout is verified, the
   frame (background + border + cursor + arrows + pause sign) is
   composed either in Ruby into a cached Bitmap (rebuilt on
   resize/skin/tone change) or as extra rows. Composing in Ruby
   reuses the existing bitmap-version fetch path and keeps the
   presenter dumb; that is the preferred route.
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

Windowskin frame rendering, cursor/arrows/pause, tone application,
and any claim about the proprietary skin layout. Each waits for
verified layout evidence and its own synthetic asserts.
