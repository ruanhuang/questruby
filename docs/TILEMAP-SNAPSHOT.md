# Tilemap snapshot design

Status: XP regular tiles plus provisional A1/A2/A3/A4 and XP
autotile composition are implemented in the shim with synthetic
host-smoke asserts (sections below; A1 + XP first frame pushed
2027-01-02 in commit 6a09027, XP animation prepared locally
after it). All autotile quarter picks stay provisional until a
black-box check against a real game. The shim's `Tilemap` holds
state for all three generations (XP: `tileset`, `autotiles`,
`map_data`, `priorities`; VX/VX Ace: `bitmaps[9]`, `flags`)
and composes cached ground/priority layers for the scene
snapshot.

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

## VX/VX Ace sheet evidence (recorded 2027-01-01)

From public documentation (not from any GPL implementation):
nine sheets A1-A5 + B-E, 32x32 px tiles. Sheet sizes at
32 px: A1/A2 512x384, A3 512x256, A4 512x480, A5 256x512,
B-E 512x512 each. Tile-id ranges: B 0-255, C 256-511,
D 512-767, E 768-1023, A5 1536-1663, A1 2048-2815,
A2 2816-4351, A3 4352-5887, A4 5888-8191; ids 1024-1535
unused. Each A1-A4 autotile reserves 48 ids (shape
variants). A1 is animated water/waterfalls, A2 ground
autotiles (one autotile block is 2x3 tiles = 64x96, quarter
16x16), A3 building roofs/fronts, A4 walls with tops, A5
plain ground, B-E objects above ground. Map data layers in
VX Ace: ground, ground-over, object 1, object 2 (plus shadow
and region layers that are not tile layers). The flags table
is indexed by tile id; its low bits carry four-direction
passability and property bits (bush/counter/star-draw-above
among them), with terrain tag in the high bits - exact bit
positions still need a primary source before use. Sources:
gridwright.dev/blog/rpg-maker-tileset-size (sheet sizes,
roles), rpgmakerchat.com thread 91129 (tile-id ranges,
48 shapes), rpgmakerchat.com thread 133448 (layer order,
flag structure), forums.rpgmakerweb.com thread 104491
(Ace B-E id order starts top-left). NOT yet verified: the
within-sheet ordering of B-E/A5 plain tiles (row-major vs
two 8-column halves), autotile source-quarter tables per
sheet type, A1 animation frame layout/cadence, and exact
flag bit positions. VX (non-Ace) uses the same sheet family
with fixed tileset slots; per-generation differences are
not yet recorded.

## XP autotile shape + B-E palette evidence (recorded 2027-01-01)

Public conversion tutorial (rpgmaker.net thread 12175): XP/RM2000
autotiles are 3x4 tiles (96x128 at 32 px) versus VX/VX Ace 2x3,
subdivided into 16x16 quarters; the inside-corner tile is the
top-right 32x32 tile in both families. This fixes the XP source
block size and inside-corner position, but the full quarter table
per variant (which island quarters compose each of the 48
variants) is still NOT verified, so XP autotile composition
still skips autotile ids. B-E sheets (512x512) display in the Ace
editor palette as 8x32 with the right half below the left half
(rpgmakerchat.com thread 58454); tile ids DO follow that palette order: forums.rpgmakerweb.com
thread 2829 gives B-E id = 256*set + column + 8*row with
column 0..7, row 0..31, and A5 id = 1536 + column + 8*row
with column 0..7, row 0..15. VX/VX Ace plain-tile composition
(B-E + A5, autotiles skipped, bitmaps[0..8] = A1-A5/B-E)
was prepared locally on that evidence; star/priority flags
and autotile quarters remain unverified. Sprite zoom/mirror landed
in the scene row (fields 17-19: dest width/height, mirror flag)
the same day; Plane zoom and Sprite angle/tone/blend remain
unclaimed.

## A2 floor autotile quarters (derived 2027-01-01)

Public sources: forums.rpgmakerweb.com thread 2829 lists the 48
normal-autotile variants (0 centre; 1-15 diagonal-missing
combinations in TL,TR,BR,BL bit order; 16-31 one side edge plus
far-diagonal combinations; 32/33 opposite edges; 34-41 adjacent
side pairs with/without the opposite diagonal; 42-45 three
edges; 46 isolated; 47 display graphic) and the A2 id formula
2816 + 48*slot + shape. gridwright.dev/blog/
rpg-maker-autotile-sheets and gridwright.store/blog/
rpg-maker-autotiles-a2-sheet-explained describe the same 2x3
block for VX Ace (64x96, 16x16 quarters, 8x4 slots row-major):
top-left display tile, top-right inner corners, bottom 2x2
island (outer corners, edges, centre fill); each map quarter is
picked by its two side neighbours and the diagonal between them
(both sides missing = island outer corner, one missing = island
edge, both present but diagonal missing = inner corner, all
present = island centre), and a quarter always lands in the
same corner it came from. The shape-to-neighbour-mask table and
quarter picks in the shim are derived from those two public
descriptions, not copied from any implementation. Implemented
for A2 only (bitmaps[1]); A1 animated/waterfall, A3/A4 wall
types and XP 3x4 blocks remain unimplemented. VX pattern-layer
semantics and real-game rendering are not yet verified.

## A3/A4 wall autotile evidence (recorded 2027-01-01)

forums.rpgmakerweb.com thread 2829 (same source as the A2
variant list) gives A3 roofs/walls and A4 walls only 16
shape variants (ids 16-47 repeat): 0 centre, 1 left edge,
2 up, 3 left+up, 4 right, 5 left+right, 6 up+right,
7 up+left+right, 8 down, 9 left+down, 10 up+down,
11 left+up+down, 12 right+down, 13 left+right+down,
14 right+up+down, 15 all edges - i.e. edge bits
left=1, up=2, right=4, down=8, diagonals ignored.
A1 waterfall blocks likewise use 4 variants. Which A4
rows are wall-top (floor-type, 47 variants) versus wall
(16) and the wall quarter source layout in the 2x3 block
are still unverified for VX/VX Ace, so A3/A4 composition
still skips those ids rather than guessing.

Evidence conflict noted 2027-01-01: the official RPG Maker
blog autotile tutorial (rpgmakerweb.com/blog/
classic-tutorial-making-an-autotile) describes a 6-section
block where the editor tile's border corners are copied
into "inside corner sections in the lower 4 sections" and
the outside corners are assembled into the "upper right
section" - the opposite assignment from the gridwright
A2 description above (top-right inner corners, island
outer corners). The tutorial's tile size/version is not
stated in text (48px sections, images at 2x), so it may
describe a different RPG Maker generation. Until a
black-box check against a real game or a version-pinned
source resolves which assignment VX/VX Ace A2 uses, the
A2 quarter picks above stay provisional and XP autotiles
stay unimplemented.

A4 structure evidence (recorded 2027-01-01): public forum
descriptions (forums.rpgmakerweb.com threads 63592 and 22352) say
A4 pairs ceiling autotiles in the regular 64x96 block with wall
autotiles in 64x64 blocks, each shown as one editor tile; one
thread says wall autotiles are 96x96, conflicting with the 64x64
figure. The sheet is 512x480 and the A4 id range holds 48 slots,
which fits 24 ceiling+wall pairs, but the slot ordering (which
slots are ceiling vs wall, and their positions in the sheet) is
still NOT verified, so A3/A4 composition still skips those ids.

## A3/A4 composition (provisional, implemented 2027-01-02)

New evidence recorded 2027-01-02: the A4 sheet is one row of
ceiling tiles above one row of wall tiles, repeated three times
(forums.rpgmakerweb.com thread 182184); A3 and A4 rows alternate
tops (odd rows) and fronts (even rows) (threads 141750, 91637);
the A3 sheet divides into 64x64 sections and the A4 sheet into
64x160 ceiling+wall pair sections. With the id ranges above
(A3 4352-5887 = 32 slots, A4 5888-8191 = 48 slots) and the
8-slots-per-row geometry, slot order is: A3 slots row-major in
an 8x4 grid of 64x64 blocks; A4 slots 0-7/16-23/32-39 are
ceilings (64x96 floor type) at pair y = (slot/16)*160 and
slots 8-15/24-31/40-47 are walls (64x64 wall type) at
y = (slot/16)*160 + 96, x = (slot%8)*64 in both cases.

Implemented provisionally, same status as A2: A4 ceilings reuse
the floor quarter picks; A3 roofs/fronts and A4 walls use
wall-type picks derived geometrically from the 16-shape edge
bits (left=1, up=2, right=4, down=8) and the mirrored-centre
convention the A2 picks already use - each destination quarter
comes from the block quarter selected by its two sides (both
edges = outer corner, one edge = that side's edge quarter, no
edge = centre quarter). Wall shapes 16-47 are NOT composed
(their repeat rule is unverified; editors emit only 0-15 for
wall types), and A1 animated/waterfall autotiles still skip.
Synthetic host-smoke asserts cover A3 centre/isolated/left-edge,
A4 ceiling centre, A4 wall isolated (slot 8), A4 second-pair
ceiling display tile (slot 16, shape 47) and wall shape 16
skipping. Real-game rendering and the exact slot order remain
unverified until a black-box check; do not claim compatibility
beyond these asserts.

## A1 animated/waterfall composition (provisional, implemented 2027-01-02)

Evidence: the VX Ace resource standards summary (public mirror)
divides A1 (512x384) into block A ocean, block B deep ocean
(transparent parts complemented by block A, no boat passage),
block C ocean embellishment (also complemented by block A),
block D water and block E waterfalls; A/B/D animate with three
basic-autotile blocks side by side, E is two tiles side by side
animated with three stacked vertically. forums.rpgmakerweb.com
thread 2829 lists the 16 A1 slots in id order (2048 + 48*slot):
A, B, C#1, C#2, then D/E pairs #1..#6, with D#4 below D#3,
D#5 across from D#3 and D#6 across from D#4 / below D#5; block
E shapes are 0 centre, 1 left edge, 2 right edge, 3 both
edges. A forum count of the sheet (8 animated full autotiles,
6 waterfalls, 2 non-animated overlay autotiles) matches C
being the two non-animated blocks. Water frames play
1,2,3,2 (gridwright.dev A1 description); waterfall frames
play 1,2,3 (MZ-era description, provisional for VX Ace).

Geometry derived from that: row y=0 holds A frames at
x=0/64/128, B frames at x=192/256/320 and C blocks at
x=384/448, each block 64x96. The six D/E pairs occupy
256x96 cells (D frames 3x64 wide, then E 64 wide) at
(0,96), (256,96), (0,192), (0,288), (256,192), (256,288)
for pairs #1..#6 - the only arrangement matching thread
2829's below/across notes. Waterfall shape composition is
derived geometrically: centre splices the two inner 16px
halves of the frame's two tiles, left/right edge take the
left/right tile whole, both-edges splices the outer halves;
shapes above 3 are not composed (repeat rule unverified,
same policy as wall shapes above 15). Deep ocean and
embellishment first draw the ocean block at the same shape
and animation frame underneath, per the complement rule.
Animation frame step is 30 Graphics frames (500 ms at
60 fps, from a public tileset-import description) and is
provisional; the composed-layer cache key includes the
30-frame bucket so water re-composes as it animates.
Synthetic host-smoke asserts cover ocean frames 0/1/2/1,
deep-ocean and embellishment complement through a
transparent quarter, D#6 position, waterfall shapes 0-3,
shape 4 skipping and waterfall frame advance. Real-game
rendering, exact cadence and slot order remain unverified
until a black-box check.

## XP autotile composition (provisional, prepared 2027-01-02)

Evidence: XP autotiles are separate 3x4-tile (96x128) bitmaps,
seven per tileset; the first row is special and the remaining
3x3 part contains the base edges, corners and centre
(rpgmakerchat.com chipset-composition tutorial, describing the
RM2000/XP family); the inside-corner tile is the top-right
32x32 tile in both XP and VX families (rpgmaker.net conversion
tutorial). Most XP autotiles are animated, usually three
frames (RPG Maker wiki auto-tile article); mini-autotile
tricks require every part to share one frame count
(forums.rpgmakerweb.com thread 138589), consistent with
frames laid side by side at 96 px each. Provisional
animation: frame count = width/96, three frames play
0,1,2,1 at the same 30-frame step as A1; cadence, other
frame counts and non-96-multiple widths remain unverified.

Derived quarter picks, same neighbour-mask logic as the A2
floor picks: each destination quarter comes from the island
quarter in the same corner - outer corner from the island
corner tile, straight edge from the island edge tile on the
missing side, inner corner from the top-right tile, centre
from the island centre tile. Variant 47 draws the top-left
display tile. Ids 48-383 map slot = id/48 - 1 into
Tilemap#autotiles[0..6], variant = id % 48, priority from the
priorities table as for regular tiles. Synthetic host-smoke
asserts cover centre, isolated, one inside corner, display
tile, slot 6 and the three-frame animation cycle.
Real-game rendering and cadence remain unverified.
