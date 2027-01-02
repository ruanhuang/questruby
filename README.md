# QuestRuby

An embeddable Android library that runs user-supplied RPG Maker XP, VX, and
VX Ace games (RGSS 1, 2, and 3), built from scratch under the Apache License
2.0 so other Android apps can embed it.

> **Status: pre-alpha.** The embedded Ruby interpreter, script-bundle
> loader, scene rendering, input and audio bridges work in automated
> emulator tests with synthetic fixtures, and a host app can boot a
> game folder through `QuestRubyEngine` + `QuestRubyView` (see
> [docs/EMBEDDING.md](docs/EMBEDDING.md)). Encrypted archive games
> (`Game.rgssad` / `Game.rgss2a` / `Game.rgss3a`) are decrypted and
> extracted by the built-in archive decrypter (see
> [docs/ARCHIVE-FORMAT.md](docs/ARCHIVE-FORMAT.md) for the evidence
> level). No real commercial game has
> been verified yet, and the public API will change without notice
> until the first tagged release.

## Goals

- One Android library (AAR) a host app can embed, plus a small sample app.
- Run unmodified, user-supplied RGSS 1 (XP), RGSS 2 (VX), and RGSS 3
  (VX Ace) games: Ruby scripts, Marshal data, graphics, input, and audio.
- Apache-2.0 throughout. Third-party components are used only when their
  license is compatible with Apache-2.0 distribution (see
  [docs/LICENSE-POLICY.md](docs/LICENSE-POLICY.md)).
- Clean-room implementation. No code is copied from GPL-licensed RGSS
  implementations, and no proprietary runtime, scripts, RTP, or game assets
  are bundled. Host apps and users supply their own games and RTP files.

## Non-goals

- Shipping any game, RTP, font, or other copyrighted asset.
- Windows DLL compatibility (`Win32API` calls are stubbed, not emulated).
- RPG Maker MV/MZ (JavaScript) support.

## Layout

- `questruby/` - the embeddable Android library.
- `sample/` - a minimal sample host app.
- `docs/` - architecture, license policy, compatibility notes, roadmap.

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

RPG Maker and RGSS are trademarks of their respective owners. This is an
independent, unofficial project and is not affiliated with or endorsed by
them.
