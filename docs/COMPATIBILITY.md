# Compatibility targets

| | RGSS1 | RGSS2 | RGSS3 |
| --- | --- | --- | --- |
| Editor | RPG Maker XP | RPG Maker VX | RPG Maker VX Ace |
| Original Ruby | 1.8.1 | 1.8.1 | 1.9.2 |
| Default resolution | 640x480 | 544x416 | 544x416 |
| Default frame rate | 40 FPS | 60 FPS | 60 FPS |
| Script/data files | `Data/*.rxdata` | `Data/*.rvdata` | `Data/*.rvdata2` |
| Encrypted archive | `Game.rgssad` | `Game.rgss2a` | `Game.rgss3a` |
| Text encoding | untagged (Shift-JIS or UTF-8) | untagged | UTF-8 tagged |

Data and save files are Ruby Marshal streams. `Scripts.*` is a Marshal array
of `[id, name, zlib-compressed source]` entries, evaluated in order.

Known hard parts, in rough order of pain: exact `Tilemap` autotile behavior,
`Bitmap` text rendering and font fallback, frame timing/`Graphics.update`
semantics, audio loop points and MIDI, `Win32API`-dependent scripts (stubbed,
some games will not fully work), and Ruby 1.8/1.9 script quirks on a modern
interpreter.

Marshal binary types (publicly documented data-file format,
XP .rxdata research report, SerifeusStudio/rpgmaker-xp-mcp,
June 2026): `Color`/`Tone` serialize as 32 bytes, four
little-endian float64 channels; `Table` as a five-uint32
little-endian header (dim, x, y, z, items) followed by signed
int16 little-endian cells. Implemented locally 2027-01-02 with
synthetic round-trip asserts; not yet verified against real
game data. `Rect` has no such binary form in that documentation.
