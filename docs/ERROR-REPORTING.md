# Error reporting to the host: design

Status: first slice implemented locally 2027-01-01 (structured
last-error record + EngineResult mapping; CI proof pending). Today the host sees failures through
two spike-era channels: `evalLong` returns `Long.MIN_VALUE` on native
start failure or a Ruby exception, and `NativeSmoke.lastError()` returns
the recorded stage + exception inspect text (empty when none). Inside
Ruby, `QuestRuby::ScriptBundle` already wraps script failures in
`RGSSError` naming the script, with the original exception as `cause`;
`RGSSReset` and `SystemExit` are re-raised unwrapped.

## Requirements

- The embedding app must be able to show the user a short, honest
  message (which script failed, what class of error) without exposing
  native internals or a raw backtrace by default.
- `RGSSReset` is control flow, not an error: the host loop restarts the
  game instead of reporting a failure. `SystemExit` ends the game
  cleanly with its status.
- No game content (script source, save data) may leak into logs or
  error reports beyond the script name the bundle itself carries.

## Planned host API

- A public engine entry point returns a sealed result instead of a
  sentinel: success value, `Reset` (restart requested), `Exit(status)`,
  or `Failure(scriptName, errorClass, message)` parsed from the
  `RGSSError` the shim raises.
- The native bridge gains a structured last-error record (kind, script
  name, class, message) filled by the shim before the exception crosses
  JNI; `lastError()` text stays as a diagnostic fallback.
- Kotlin unit tests cover result mapping with a fake backend (host JVM,
  no native lib); the instrumented test asserts a synthetic broken
  script surfaces its name through the real bridge on the emulator.

## Non-goals for the first slice

- No crash-report upload, no analytics, no retry policy: the host app
  decides what to do with a `Failure`.
- No localization of Ruby exception messages; they pass through as the
  game produced them.
