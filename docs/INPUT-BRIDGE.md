# Input bridge: design

Status: shim mask logic + Kotlin holder + JNI wiring verified in CI
2027-01-01. Host side: `QuestRubyInput.setButtonsDown/clear` is the
public entry point for on-screen controls; `QuestRubyView` feeds
hardware keys itself (d-pad/WASD, Enter/Space/Z/gamepad A = C,
Esc/Back/X/gamepad B = B, Shift/Ctrl/Alt, F5-F9, L1/R1) and releases
held keys on focus loss or surface destruction.
Today `Input` in the compat shim
reports every button idle (`press?`/`trigger?`/`repeat?` false,
`dir4`/`dir8` zero), so a game loop can run but never react. This
note plans host-driven input (Phase 4) without a renderer or a new
component.

## Requirements

- The host (sample app / embedding app) owns Android input events;
  the Ruby thread must never be called from the UI thread. Input
  state crosses as an immutable snapshot the Ruby thread reads once
  per frame (aligned with `Graphics.update`, docs/GRAPHICS-FRAME-PUMP.md).
- RGSS semantics: `press?` is level (held now), `trigger?` is the
  press edge (down this frame, up last frame), `repeat?` fires on
  the press edge then repeats while held after an initial delay.
  `dir4`/`dir8` derive from the direction buttons with the usual
  numpad mapping (2/4/6/8, diagonals for dir8).
- Button set stays the shim's existing constants (DOWN/LEFT/RIGHT/
  UP, A/B/C/X/Y/Z/L/R, SHIFT/CTRL/ALT, F5-F9); the host maps touch
  controls / gamepad / keyboard onto them. Mapping UI is the
  embedding app's choice, not the library's.
- No proprietary assets; tests use synthetic snapshots only.

## Planned shape

- Kotlin: `InputSnapshot` (held button bitmask + frame timestamp)
  written by the host into a volatile/atomic holder; a JNI getter
  the Ruby thread calls from `Input.update` to fetch the latest
  mask. No queue: stale frames are dropped, latest wins.
- Shim: `Input.update` shifts current -> previous, installs the new
  mask, and maintains per-button held-frame counters for `repeat?`
  (edge, then every N frames after a delay; exact RGSS timing to be
  pinned by synthetic tests before claiming compatibility).
- Host smoke: a fake mask source installed Ruby-side proves
  press/trigger/repeat/dir4/dir8 transitions frame by frame.

## Acceptance criteria for the first slice

- Host smoke + instrumented: synthetic mask sequence (press C,
  hold, release; press LEFT+DOWN) yields expected
  trigger?/press?/repeat?/dir4/dir8 per frame.
- Idle behaviour unchanged when no host snapshot is installed.
