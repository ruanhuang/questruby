# Tilemap snapshot design

Status: XP regular-tile composition pushed 2027-01-01 (commit 5e4b12b, registry, ground+priority cached layers, autotiles skipped); scene publish to HostBridge was blocked by Float color channels in rgba_rows, fixed in commit b0667a3, CI proof pending. Instrumented tilemap publish test prepared locally. XP tile-id evidence recorded 2027-01-01. The shim's `Tilemap` holds state for all three
generations (XP: `tileset`, `autotiles`, `map_data`, `priorities`;
VX/VX Ace: `bitmaps[9]`, `flags`) and renders nothing.

## Problem

The map itself is a Tilemap. Sprite/Window/Plane rows can present
characters, UI and parallax, but without tile layers there is no
ground to stand on.

## Constraints

- Clean-room: tile-id ranges, autotile layout and priority rules
  differ per generation and must be verified from public
  documentation or black-box tests before compatibility is claimed.
  Do not copy layout tables from GPL implementations.
- One publish per `Graphics.update`; bitmap pixels cross JNI only
  on version change; the presenter never calls into Ruby.
- Per-tile rows are too much: a 20x15 screen with 3 layers is ~900
  rows per frame as CSV integers, every frame, even when the camera
  is still.

## Planned shape

1. Compose in Ruby: each priority layer is rendered into a cached
   Bitmap with `Bitmap#blt` (already implemented) covering the
   visible tile range plus one tile of margin. The layer bitmaps
   then enter the scene as ordinary rows (z from priority), reusing
   the version-fetch path: a still camera re-sends only integers,
   a scrolling camera re-composes only when the tile origin changes
   (sub-tile scroll is just the row x/y offset).
2. Registry + shared scene order, same as Sprite/Window/Plane.
3. Generation split behind one interface: XP composition first
   (single tileset bitmap + autotiles + priorities table), then
   VX/VX Ace (bitmaps A1-A5/B-E + flags). Each generation gets its
   own verified layout notes in this file before code.
4. Autotiles: composed from their source bitmap by the verified
   neighbour rules; animated autotiles re-compose on their frame
   tick, not every frame.
5. `flash_data` and priority-vs-character interleaving (tiles above
   characters) are later slices; the first slice is ground layers
   below sprites.

## Acceptance criteria for the first slice

- Layout evidence recorded here (source + date) for the generation
  being implemented.
- Host smoke: synthetic map_data + tileset bitmap yields layer rows
  with exact positions; scrolling by one tile re-composes, sub-tile
  scroll only offsets rows; invisible/disposed tilemap yields none.
- Instrumented: synthetic tilemap -> Graphics.update -> HostBridge
  -> renderer exact pixels for two tiles and a priority layer.

## Out of scope

Autotile animation, flash_data, VX/VX Ace layouts (until XP is
proven), and any claim beyond the synthetic asserts.

## XP tile-id evidence (recorded 2027-01-01)

From public documentation of the XP data format (not from any
GPL implementation): tile id 0 is empty; ids 48-383 are
autotiles (slot = id/48 - 1, variant = id % 48, seven slots);
ids >= 384 are regular tiles in the tileset bitmap at
col = (id - 384) % 8, row = (id - 384) / 8, 32x32 px each.
Map data has three layers (z 0..2); the priorities table marks
tiles drawn above characters (priority > 0). Sources:
github.com/SerifeusStudio/rpgmaker-xp-mcp README (tile-id
ranges and layer roles) and vectree.io/c/rgss (XP single
tileset + seven autotiles + priorities vs VX sheets + flags).
The 48-variant autotile quadrant table is NOT yet verified:
the first composition slice draws regular tiles only and
skips autotile ids rather than guessing their layout.

## Autotile variant evidence (recorded 2027-01-01)

Public forum documentation (forums.rpgmakerweb.com thread 2829,
"Autotile Tile IDs") lists the 48 variants as 47 neighbour shapes
(centre, outside-corner edges, inside-corner edges, side edges)
plus variant 47 = the autotile display graphic. This confirms
variant semantics only; the XP autotile bitmap's source-quarter
layout (which 16x16 quarters compose each variant) is still NOT
verified from a public source, so composition still skips
autotile ids. MV/MZ quarter tables are a different source layout
and must not be assumed to match XP.
