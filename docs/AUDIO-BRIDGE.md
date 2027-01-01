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

Not yet claimed: actual playback. Decoding (Ogg/MP3/WAV/MIDI),
loop points, ME-over-BGM ducking, fade ramping and `bgm_pos`
tracking from a real player are the next audio slices; they consume
`HostBridge.drainAudioCommands()` in order.
