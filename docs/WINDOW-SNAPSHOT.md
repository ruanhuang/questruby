# Window snapshot design

Status: contents + frame slices pushed 2027-01-01 (commits
2712f05, 07219d2); scene publish to HostBridge was blocked by
Float color channels in rgba_rows, fixed in b0667a3 with the
window-frame assert fix in 67ac041. Scroll arrows + pause sign
composition added after that (see evidence below); exact RGSS
placement still needs black-box confirmation. The frame is composed in Ruby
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
   back_opacity/padding/ox/oy/active/cursor change; window
   tone rides the frame row's tone fields, contents row
   excludes it, viewport tone still merges into both), reusing the bitmap-version fetch path.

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
produce no frame row rather than a guessed one. XP part roles
only (Steam guide 3198133891, read 2027-01-02): large background
box, frame top-right with scroll arrows, a 4-frame pause-arrow
animation of varying frame height, a stretched selection box
that fades while active, and two battle target arrows bottom-
right alternating as a 2-frame animation. No coordinates given,
so still nothing implemented for XP skins.
`Window#text_color` samples the centre of each 8x8 palette
cell (assumption, synthetic asserts only).

Scroll arrows + pause sign (added 2027-01-01): the arrow
cells sit in the centre 32x32 of the top-right quarter.
Their sizes (16x8 up/down) and the pause sign's placement
(bottom-centre, four 16x16 patterns in row-major order,
advancing every 16 frames) follow the same layout family
documented publicly for the later 192x192 skin, scaled by
2/3 (official RPG Maker blog windowskin breakdown;
rpgmakerweb.com/blog/what-makes-up-a-windowskin), plus the
VX/Ace quarter table above. Source cells used: up
(88,16,16,8), down (88,40,16,8), pause patterns from
(96,64) in 16px steps. Destination: up centred at y=4,
down centred at y=height-12, pause centred at
y=height-16. Arrows show only when `arrows_visible` and the
contents actually scroll that way (`oy > 0` for up,
`oy + contents_height < contents.height` for down); the
pause pattern index is `(Graphics.frame_count / 16) % 4`
and joins the frame cache key. Left/right arrow cells exist
in the skin family but no public source shows RGSS drawing
them, so they are not drawn. All of this is synthetic-assert
only until a black-box check against a real game confirms
placement and cadence.

XP 192x128 evidence so far is qualitative only (Steam
Community XP sprite guide, sharedfiles/filedetails/
?id=3198133891): a large background area on the left, the
frame with scroll arrows top-right, a four-frame bobbing
pause arrow below it, a stretched selection cursor, and
battle target arrows bottom-right. A German XP course
(dev.makerpendium.de/docs/kami_xpkurs/rpgxp_3.pdf, section
3.6) confirms the same part order in prose: large left
background, frame + four scroll arrows right of it, below
that the menu selection cursor field beside the wait-button
field (four 16x16 animation stages), and last two fields
holding the two-stage 32x32 battle target cursor. Still no
exact coordinates or frame corner thickness in text, so XP
skins still produce no frame row rather than a guessed one.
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

XP 192x128 skin coordinates, cursor
blink/inactive dimming, and black-box confirmation of arrow/
pause placement. Each waits for verified evidence and its
own synthetic asserts.

Openness height scaling implemented 2027-01-01: frame row
dest height and contents clip height scale by openness/255
around the window centre (opacity scaling kept, provisional).
