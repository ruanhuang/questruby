# Embedding QuestRuby in an Android app

QuestRuby is an embeddable Android library for running user-supplied
RGSS 1/2/3 games (RPG Maker XP/VX/VX Ace). It is an independent,
unofficial project, not affiliated with or endorsed by the makers of
RPG Maker. Games and any RTP assets are supplied by the user at
runtime; the library bundles none of them.

## The three pieces

1. `QuestRubyView` — the game surface. Place it full-screen; it
   presents the scene, plays BGM/BGS/ME/SE once `gameRoot` is set,
   and feeds hardware keys (d-pad/WASD, Enter/Space/Z = confirm,
   Esc/Back/X = cancel, Shift/Ctrl/Alt, F5-F9, gamepad) to the game.
2. `QuestRubyEngine` — boots a game folder (the folder containing
   `Data/`). It extracts the packaged Ruby stdlib on first run,
   starts the interpreter on its own thread and evaluates the game's
   `Data/Scripts.*` bundle. One engine per process.
3. `QuestRubyInput` — for on-screen controls: report the full set of
   held `QuestRubyButton`s whenever it changes.

```kotlin
val view = QuestRubyView(context)
view.gameRoot = gameDir
setContentView(view)
view.requestFocus()

QuestRubyEngine(context).start(gameDir) { result ->
    // Runs on a background thread; post to the UI thread for views.
    when (result) {
        QuestRubyResult.Finished -> { /* game ended */ }
        is QuestRubyResult.Reset -> { /* offer restart */ }
        is QuestRubyResult.Exit -> { /* result.status */ }
        is QuestRubyResult.Failure -> { /* show result.message */ }
    }
}

// On-screen confirm button:
confirmButton.setOnTouchListener { _, event ->
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN ->
            QuestRubyInput.setButtonsDown(setOf(QuestRubyButton.C))
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
            QuestRubyInput.clear()
    }
    true
}
```

If the game needs RTP assets, pass the user-supplied RTP folders to
both pieces: `QuestRubyEngine.start(gameDir, rtpRoots = listOf(rtpDir))`
for bitmap/script lookup and `view.rtpRoots = listOf(rtpDir)` for
audio. The game folder is always searched first, then RTP roots in
order, case-insensitively. The library bundles no RTP itself.

`RgssGameDetector` identifies which RGSS version a folder belongs to
before booting. Audio files resolve case-insensitively under
`Audio/BGM`, `Audio/BGS`, `Audio/ME` and `Audio/SE` in the game
folder. Save data written by games stays in the game folder, so give
the app a writable copy if the original location is read-only.
