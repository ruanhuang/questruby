# Encrypted archive format and decrypter

User-supplied games may ship as a single encrypted archive instead of
loose files: `Game.rgssad` (XP), `Game.rgss2a` (VX), `Game.rgss3a`
(VX Ace). QuestRuby reads these with `RgssArchiveDecrypter`, an
original Apache-2.0 implementation written from the format facts
below. No code is copied from any existing decrypter or other
GPL-licensed implementation; the facts are format constants and
layout, gathered from public descriptions (see Sources).

RPG Maker and RGSS are trademarks of their respective owners. This is
an independent, unofficial project and is not affiliated with or
endorsed by them. No game, RTP, or other copyrighted asset is bundled;
the archive always comes from the user.

## Format

All multi-byte fields are unsigned 32-bit little-endian, and all key
arithmetic wraps at 32 bits. The key advance step is
`advance(k) = k * 7 + 3`.

Header: the 7-byte magic `RGSSAD\0`, then one engine byte: `1` for
the XP/VX layout, `3` for the VX Ace layout. Anything else is not a
known archive.

Content encryption is the same in both layouts: entry content is
XORed in 4-byte blocks against the entry key, key bytes in
little-endian order, advancing the key after every block. A final
partial block uses the low key bytes. XOR is its own inverse, so the
same transform encrypts and decrypts (`RgssArchiveCipher`).

### XP/VX layout (engine byte 1)

The table key starts at the fixed value `0xDEADCAFE`, and table and
content interleave in one stream. Per entry, in stream order:

1. Name length: `u32 XOR key`, then advance the key.
2. Name bytes: each byte XOR the low byte of the key, advancing the
   key after every byte.
3. Content size: `u32 XOR key`, then advance the key. The resulting
   key is the entry key.
4. Content follows immediately, encrypted as above. The table key
   does not advance over the content, so the next entry continues
   with the entry key.

The stream ends at end of file; there is no terminating record.

### VX Ace layout (engine byte 3)

A seed u32 follows the header at offset 8. The table key is
`seed * 9 + 3` and stays constant for the whole table. Records start
at offset 12. Each record is four u32 fields, each XOR the table
key — content offset, content size, entry key, name length —
followed by the name bytes XORed with the table-key bytes cycling in
little-endian order (no advance). A record whose decoded offset is
zero ends the table. Entry content lives at the recorded offsets,
past the end of the table.

### Entry paths

Entry paths are raw bytes in the game's encoding, stored with `\`
separators. The decrypter decodes a path as strict UTF-8 when the
bytes are valid UTF-8, otherwise as Shift-JIS (the XP/VX-era
encoding), and only then splits on `\`, because a Shift-JIS trail
byte can equal the backslash byte. Every decoded path passes
`RgssArchivePath` sanitization (traversal, absolute and
drive-qualified paths, control characters, Windows-reserved names,
and over-long segments are rejected) and the whole table passes
`RgssArchiveEntries` validation (at most 2^20 entries, paths unique
ignoring case, non-empty content ranges non-overlapping and, for
VX Ace, starting past the table, no file/folder path conflicts).
Raw name lengths are capped at 8192 bytes and an empty table is
rejected. Corrupt or truncated input raises `RgssArchiveException`
with a message naming the exact problem.

## Engine integration

`QuestRubyEngine` boots an archive-only game folder (an archive and
no loose `Data/Scripts.*`) by decrypting and extracting the archive
into an app-private cache folder, then booting from the extracted
root. A marker file records the archive size, modification time, and
entry count, so an unchanged archive is not re-extracted. Loose
scripts keep priority when both are present, and RTP roots are
unchanged. An archive with no `Data/Scripts.*` entry, or one that
fails validation, fails the boot with a precise message naming the
archive.

## Evidence level

Verified by automated tests:

- Synthetic round-trip for both layouts: a test-only encoder
  implementing the spec above produces archives (multiple entries,
  empty files, content larger than one key block, Shift-JIS and
  UTF-8 paths) that the decoder reads back byte-for-byte, including
  case-insensitive lookup with extension fallback and extraction to
  a directory.
- One published VX Ace table vector from a public write-up's hex
  dump of a test `Game.rgss3a`: seed bytes `34 12 ed 5e` give table
  key `0x5655A3D7`, and the first record decodes to offset 199,
  size 2913, name `Data\Scripts.rvdata2`. The test pins exactly
  this.
- Corrupt-input rejection: bad magic, truncated table and content,
  traversal paths, case-insensitive duplicate paths, absurd name
  lengths, and empty tables.
- Emulator: the instrumented engine boot test boots an archive-only
  synthetic VX Ace game (Scripts bundle authored by the runtime,
  encoded as `Game.rgss3a`, no loose `Data/` in the game root).
  Loose-folder boot remains covered by the host smoke
  `Boot.load_game_scripts` check.

Not yet verified: no real commercial game archive has been tested.
The XP/VX layout in particular rests on the synthetic round-trip and
the documented key schedule; the published vector covers the VX Ace
table. Treat archive support as pre-alpha until a real user-supplied
archive boots end to end.

## Sources of format facts

Public descriptions only; no decrypter source code was read or used
as code:

- ReverseEngineering.wiki, "Format:RGSSAD" — layout of both
  generations (v1 interleaves name length, name, size, and data
  sequentially to end of file; v3 starts with a u32 base value and
  records listing offset, size, per-file value, and name length,
  ending with a zero offset).
- file-extension.info, RGSS3A page — header, XOR rolling key,
  little-endian fields.
- andrewc.kim, game-modding write-up — prose description of the key
  schedule (4-byte blocks, `k * 7 + 3` advance, XP fixed start
  `0xDEADCAFE`, VX Ace key derived from the header seed as
  `seed * 9 + 3`) and the published hex dump used as the test
  vector above.
- docs.rs `rpgmad-lib` public API documentation (checked
  2027-01-01) — cross-check of header, table-key position, and
  record field order.
