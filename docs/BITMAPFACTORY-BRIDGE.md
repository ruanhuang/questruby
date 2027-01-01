# BitmapFactory bridge for non-PNG images: design

Status: first slice prepared locally 2027-01-01 (BitmapBridge
decodeFileToRgba + JNI QuestRuby.decode_bitmap_rgba + shim extension
search, synthetic JPEG instrumented assert), pending CI proof.
PNG loading is proven through the
pure-Ruby decoder (docs/BITMAP-LOADING.md); a found JPEG/WebP file
currently raises `RGSSError` from `QuestRuby.load_bitmap_pixels`.
This note plans the Android-side fallback so that behaviour can
change without a new shipped component.

## Requirements

- Decode JPEG and WebP (and PNG as a fallback) from user-supplied
  game files, resolved case-insensitively under the game root with
  extension search `.png`, then `.jpg`, then `.webp`.
- No new third-party component or license entry: `BitmapFactory` is
  part of Android itself. Nothing proprietary is shipped; fixtures
  stay synthetic and generated in-repo.
- Pixels must land in the existing CPU buffer as `[r, g, b, a]` rows
  so `Bitmap#get_pixel` and later blitting behave identically
  regardless of source format. Alpha defaults to 255 for JPEG.
- A corrupt or unsupported file raises `RGSSError` naming the
  requested bitmap, never a raw Java exception across JNI.

## Planned bridge

- Kotlin: `internal object BitmapBridge` with
  `decodeToRgba(path: String): IntArray?` returning
  `[width, height, argb...]` via `BitmapFactory.decodeFile` +
  `getPixels`, recycling the intermediate bitmap. Unit-testable
  parts (extension order, ARGB-to-RGBA conversion) stay pure Kotlin
  with host JVM tests and a fake decoder.
- Native: a JNI entry the Ruby thread calls with the resolved path;
  it invokes the Kotlin bridge through JNI reflection, converts the
  `IntArray` to the Ruby pixel rows, and clears any pending Java
  exception before returning nil on failure so the shim can raise
  `RGSSError`.
- Shim: `load_bitmap_pixels` tries extensions in order; `.png`
  keeps the pure-Ruby path (host-provable), other extensions call
  the bridge when present and raise the current `RGSSError` when it
  is absent (host smoke), so host and Android behaviour differ only
  where the platform decoder genuinely exists.

## Acceptance criteria for the first slice

- Host JVM tests: extension search order, ARGB conversion incl.
  alpha, fake-decoder failure maps to nil.
- Instrumented test: a synthetic JPEG written by
  `Bitmap.compress` in the test itself loads through
  `Bitmap.new('Graphics/Pictures/Photo')` with expected size and
  approximate pixel colour (JPEG is lossy; assert within a
  tolerance), and a corrupt `.jpg` raises `RGSSError`.
- No change to PNG behaviour or to the missing-file placeholder.
