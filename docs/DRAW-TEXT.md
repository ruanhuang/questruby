# Bitmap#draw_text design

Status: implemented 2027-01-01 (TextBridge + JNI render_text /
measure_text + shim parsing/blending); awaiting CI proof on the
Android emulator. Without the host hook, draw_text stays a no-op
and text_size keeps the length estimate.

## Constraints

- No bundled font files (proprietary RTP fonts are never shipped;
  game-supplied fonts in the game directory may be loaded at
  runtime by the embedding app later).
- Rendering must happen on the Ruby thread synchronously: scripts
  draw then immediately read pixels or publish the frame.
- Reuse the bridge pattern: JNI reflection into a Kotlin object,
  failure degrades to the current no-op, no Java exception crosses
  into Ruby.

## Planned shape

1. Kotlin `TextBridge.render(text, size, bold, italic, argb,
   width, height, align)` draws with Android `Paint`/`Canvas`
   (system typeface, fake bold/italic via paint flags) into an
   ARGB bitmap of exactly the requested rect size and returns the
   RGBA channels comma-joined, same provisional encoding as scene
   bitmaps. `TextBridge.measure(text, size, bold, italic)`
   returns the measured width for `text_size`.
2. JNI registers `QuestRuby.render_text` / `QuestRuby.measure_text`
   next to the BitmapBridge/HostBridge hooks.
3. Shim `Bitmap#draw_text` parses both RGSS call shapes
   (x, y, width, height, str, align=0) and (rect, str, align=0),
   asks the host for the rendered rect, and alpha-blends it into
   the pixel buffer at (x, y) with the font color already baked
   in; outline/shadow are later slices. Without the host hook
   (host smoke) it stays a no-op, so host asserts cover parsing
   and blending via a fake hook, instrumented asserts cover real
   Android rendering (non-transparent pixels inside the rect,
   transparent outside, measured width > 0).
4. Vertical placement: text is centred vertically in the rect
   (RGSS behaviour to verify against public docs before claiming;
   synthetic asserts only until then).

## Out of scope

Game-supplied font files, outline/shadow rendering, and any
pixel-exact match with the original engine's text rasterizer.

`Font.exist?` also reports true when a `.ttf`/`.otf`/`.ttc` file
with a case-insensitively matching base name sits in the game
root's `Fonts/` folder (prepared locally 2027-01-02, synthetic
assert; matching a font's internal family name to a differently
named file is not claimed, and rendering still uses the system
typeface).

Boot version defaults: a VX Ace (`.rvdata2`) bundle sets
`Font.default_name = ['VL Gothic']` before game scripts run,
matching the publicly documented built-in default font family
for that version (multiple public forum/help sources, checked
2027-01-02). No font file is bundled and rendering still uses
the system typeface; a VX (`.rvdata`) bundle sets
`Font.default_name = ['UmePlus Gothic']` (public feature-list
evidence for that version's adopted message font, checked
2027-01-02; prepared locally). XP font defaults remain unset: public evidence is
locale-dependent (English XP games need Arial, Japanese XP
games MS PGothic), so no single XP default name is claimed;
the default size per version is still not claimed either.
