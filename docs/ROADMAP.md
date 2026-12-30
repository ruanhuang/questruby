# Roadmap

Each phase ends with CI green on GitHub Actions and a synthetic test that
proves the phase. No phase bundles proprietary material.

- **Phase 0 - Scaffold.** Repo layout, license policy, architecture,
  game-format detection, library + sample building in CI.
- **Phase 1 - Interpreter spike.** Cross-compile the chosen Ruby for Android
  (arm64-v8a, x86_64) in CI, run a script from the sample app, prove
  Marshal + zlib + encoding behavior with synthetic fixtures.
- **Phase 2 - Boot a synthetic game.** Game directory loading, case-insensitive
  lookup, `Scripts.*` evaluation, Ruby 1.8/1.9 compatibility shim, error
  reporting to the host.
- **Phase 3 - Graphics core.** `Bitmap`, `Sprite`, `Viewport`, `Graphics`
  frame pump on OpenGL ES; synthetic game draws and animates.
- **Phase 4 - Input and audio.** RGSS `Input` mapping, BGM/BGS/ME/SE playback
  with permissively licensed decoders.
- **Phase 5 - Windows, tilemaps, text.** `Window`, `Plane`, `Tilemap`
  (including autotiles), `Font` and text drawing for RGSS 1/2/3 variants.
- **Phase 6 - Data classes and saves.** Full `RPG::*` Marshal classes,
  save/load round-trips, RTP lookup.
- **Phase 7 - Archives and polish.** RGSSAD archive reading for user-supplied
  games, performance work, compatibility testing against synthetic games
  per RGSS version, first tagged release with embedding documentation.
