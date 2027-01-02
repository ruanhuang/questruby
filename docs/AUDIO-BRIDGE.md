# Audio bridge

RGSS `Audio` calls in the compat shim now produce an ordered command
queue for the host player, instead of only recording state:

- `Audio.bgm_play/bgs_play(filename, volume, pitch, pos)`,
  `me_play/se_play(filename, volume, pitch)` enqueue
  `[:play, kind, filename, volume, pitch, pos]` with volume clamped
  to 0-100, pitch to 50-150 and pos at least 0. `RPG::BGM/BGS/ME/SE`
  delegate here, so they are covered too.
- `*_stop` enqueues `[:stop, kind]`; `bgm_fade/bgs_fade/me_fade(t)`
  enqueues `[:fade, kind, t]` (milliseconds, at least 0) as its own
  command rather than a plain stop, so the player can ramp volume.
  Shim state is cleared immediately for both, as before.

Each command tries to publish at once through
`QuestRuby.host_publish_audio` (JNI to `HostBridge.publishAudio`),
using a provisional text encoding like the scene snapshot: commands
joined by `;`, each `action,kind,volume,pitch,value,filenameHex`
(filename as UTF-8 hex so commas/newlines survive; value is the
start position for play and the fade time for fade). The host
validates every field and queues nothing on a malformed payload.
With no host hook (host smoke), commands stay queued and
`Audio.drain_commands` returns and clears them.

Playback slice: `AudioPlayerController` consumes the drained
commands in order. BGM/BGS loop, ME/SE play once (SE voices stack,
capped at 16), volume maps linearly from RGSS 0-100, and fades ramp
linearly to silence then stop, advanced by `tick(nowMs)` from the
host frame loop. Files resolve under the game root through the
candidate paths, matching each component case-insensitively; a
missing file starts nothing and is recorded, later commands still
apply. `MediaPlayerAudioBackend` decodes with the platform
MediaPlayer (no bundled component); pitch uses PlaybackParams
speed, which also shifts tempo, provisional until a resampling
decoder slice. `QuestRubyView.gameRoot` wires this up: while its surface is
alive the presenter loop drains commands into a
`MediaPlayerAudioBackend` controller each frame and ticks fades,
registering it as `HostBridge.audioPlayer`; `Audio.bgm_pos`/`bgs_pos` then read the
live player position through `QuestRuby.host_audio_pos`, falling
back to the stored start position when no player is registered.

Loop points: VX/VX Ace Ogg BGM/BGS files may carry
`LOOPSTART`/`LOOPLENGTH` Vorbis comments in samples (public
convention: intro plays once, then playback jumps from
start+length back to start; e.g. the RPG Maker forum tutorial
"Make Looping BGM in Vorbis format"). `OggLoopPoints.kt` parses
the Vorbis id/comment headers; when tags are present whole-file
looping stays off and the backend seeks back to the loop start
at the loop end (per-frame tick, plus completion restart when
the loop end is the file end). Missing/invalid tags fall back
to whole-file looping. XP does not use these tags. Seek
precision is the platform player's, not sample-exact.

MIDI: `.mid`/`.midi` resolve like other audio and play through
the platform player; Android's supported-formats table lists
MIDI type 0 and 1 (.mid) decoding, so no bundled synth is
needed. SoundFont quality is the device's, and pitch/position
behaviour for MIDI is whatever the platform player reports.
A synthetic type-0 fixture proves start + advancing position
on the emulator (`AudioMidiInstrumentedTest`).

Not yet claimed: ME-over-BGM ducking, WMA decoding
(platform-dependent), and audible verification on a real
device.
