# Synthetic sample game

Self-authored sample game for QuestRuby (Apache-2.0), written from
scratch for this project. It simulates the structure of a default
RGSS 1/2/3 game without any proprietary script, RTP, font, or game
data:

- title scene with a command window,
- tile map (`Tilemap` + `Table` map data loaded with `load_data`)
  with player movement, collision, a chest event, and an encounter
  event,
- menu scene with cursor movement and a Save command,
- turn-based battle with EXP/level-up and gold,
- message window with a two-choice prompt, switches and
  variables set by events, transfer to a second map (`Map002`),
- save/load round-trip (`save_data`/`load_data`),
- BGM/SE playback calls through `RPG::BGM`/`RPG::SE`,
- `RPG::*` database files (`Actors`/`Classes`/`Skills`/`Items`/
  `Enemies`/`Weapons`/`Armors`/`System`) loaded with `load_data`,
  a potion heal from item data, and a picture resolved only
  through the RTP root,
- shop scene (buy a herb and a sword with earned gold), equip
  scene (weapon raises effective ATK), and status scene,
- looping-audio scene (BGM/BGS loop kinds + ME state/`last`,
  fade/stop, BGM replay),
- weather/fog scene (`RPG::Weather` clamps, fog `Plane`,
  viewport flash fade, `Graphics` fadeout/fadein),
- event-route scene (autonomous NPC move route with wait/turn
  and a switch/variable conditional branch),
- picture scene (show/move/erase with zoom, angle, opacity,
  tone, blend and mirror interpolated over 60 frames),
- screen-effects scene (shake with decaying viewport offset,
  colour-tone change and back, map scroll),
- name-input scene (character grid cursor moved by held-key
  `Input.repeat?`, diagonal `Input.dir8`, C appends, B erases),
- transition/window scene (`Graphics.freeze`/`transition`,
  window openness open/close, gradient/`blt`/`stretch_blt`
  contents, `text_size`),
- wave/bitmap scene (sprite wave/bush state, `hue_change`,
  `blur`, `radial_blur` pixel math),
- cache scene (`RPG::Cache` identity per kind/name/hue,
  `load_bitmap`, empty bitmap, `clear` + refetch from RTP),
- database scene (RPG::Map/Event/Tileset/Troop/State/
  MapInfo/CommonEvent save/load round-trip + dup independence),
- parallax scene (scrolling `Plane` in its own `Viewport`:
  rect copy/clamps, flash fade, dup independence, registry
  dispose without disposing the bitmap),
- soak scene (1800 frames with moving sprites, per-frame scene
  publishing, Bitmap churn and `GC.start`, no registry leak).

`scripts.rb` is the whole game. The test harness packages it as a
`Data/Scripts.rxdata` / `.rvdata` / `.rvdata2` bundle, writes a
synthetic `Data/Map001`/`Map002`, feeds scripted input through
`QuestRuby.input_source`, and boots it through
`QuestRuby::Boot.load_game_scripts` for each generation, asserting the full stage bitmask in `SampleGame.result`. It runs in
the host smoke (`native/questruby_host_smoke.c`, reading this file
from the checkout) and on the Android emulator (instrumented test,
source embedded verbatim because the emulator has no checkout; keep
the two copies in sync when editing).

Purpose: expose real compatibility gaps in the core runtime. New
Win32API functions are added only when this game (or a real
user-supplied game) proves one missing.

Next slices, in order: XP windowskin evidence. Each
slice extends the result bitmask and must stay green on host and
emulator before the next slice starts.
