# Bitmap filename loading: design

Status: first slice implemented (2027-01-01). The pure-Ruby PNG
decoder is pushed and in CI; `Bitmap.new(filename)` wiring (resolve
under `QuestRuby.game_root`, name then name + `.png`, missing file
keeps the 32x32 transparent placeholder, found non-PNG raises
`RGSSError`) is prepared locally and pushes after the decoder CI is
green. This note records the route and why it was chosen.

## Requirements

- Games are user-supplied at runtime; paths are Windows-authored and
  must resolve case-insensitively under the game root
  (`QuestRuby::GameFiles.resolve`), usually without an extension
  (e.g. `Graphics/Pictures/Title` -> `Title.png`).
- No proprietary assets, RTP, or extracted material is ever shipped.
  Test fixtures are synthetic, generated in-repo.
- Apache-2.0 throughout; any third-party component needs its exact
  version and license recorded in `docs/LICENSE-POLICY.md` first.

## Options considered

1. **Pure-Ruby PNG decoder (chosen for the first slice).** PNG
   decoding needs only zlib inflate (already proven on host and
   emulator) plus scanline unfiltering, which is small enough to
   write clean-room from the PNG specification. It runs identically
   in the host smoke test and on Android, needs no new component or
   license entry, and fills the existing CPU pixel buffer directly.
   Limits: PNG only; interlaced (Adam7) and 16-bit images can be
   rejected with `RGSSError` in the first slice.
2. **Android `BitmapFactory` bridge.** Decodes PNG/JPEG/WebP with no
   shipped component, but needs a Kotlin/JNI bridge, a configured
   game root on the native side, and pixel transfer back into Ruby;
   host smoke cannot exercise it. Better as a later fallback for
   non-PNG files once the host API exists.
3. **Vendored libpng.** Permissive license, but adds a native
   component, build wiring for both ABIs, and license bookkeeping
   for no benefit over option 1 at this stage. Rejected for now.

## First slice acceptance criteria

- `QuestRuby::PngDecoder.decode(bytes)` returns
  `[width, height, pixels]` with pixels as `[r, g, b, a]` rows for
  8-bit RGB/RGBA/grayscale/palette PNGs, all five filter types.
- Synthetic PNGs are built in the test itself (zlib deflate of raw
  scanlines + CRC), so no binary fixture is committed.
- Host smoke and instrumented test assert exact pixels for at least
  one RGBA image using Sub/Up/Average/Paeth filters, and that a
  truncated file raises `RGSSError`.
- `Bitmap.new(filename)` wiring (game-root resolution, extension
  search `.png` first) is a separate slice after the decoder is
  proven; JPEG/WebP stay unclaimed until the BitmapFactory bridge.
