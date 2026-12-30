# License policy

This project is Apache License 2.0. Everything linked into the library must
be distributable inside an Apache-2.0 product.

## Allowed

Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause, ISC, zlib, CC0 / public domain,
and dual-licensed components where a permissive option can be chosen (the
chosen option is recorded below). Notices are preserved in `NOTICE` and in
per-component license files when vendoring starts.

## Not allowed

GPL, LGPL, AGPL, MPL with file-level copyleft on linked code, source-available
non-commercial licenses, and any proprietary code or asset. In particular,
existing RGSS implementations under GPL (for example mkxp / mkxp-z) must not
be copied, ported, or consulted line-by-line for the subsystem being
written. Behavior is implemented clean-room from documentation and testing.

## Candidate components (not yet vendored)

Exact version and license text must be re-verified at vendoring time; this
table is a shortlist, not an approval.

| Component | Role | License | Status |
| --- | --- | --- | --- |
| CRuby | Ruby interpreter | Ruby License or BSD-2-Clause (choose BSD-2-Clause) | Spike |
| mruby | Ruby interpreter | MIT | Spike, likely rejected: incomplete MRI behavior |
| Oboe | Android audio output | Apache-2.0 | Candidate |
| stb_image / stb_truetype / stb_vorbis | Image, font, Ogg decoding | MIT or public domain | Candidate |
| dr_wav / dr_mp3 / dr_flac | Audio decoding | MIT-0 or public domain | Candidate |
| minimp3 | MP3 decoding | CC0 | Candidate |
| FreeType | Font rendering | FreeType License or GPL (choose FreeType License) | Candidate |
| SDL | Platform layer | zlib | Candidate, only if the Android surface/input story needs it |
| Kotlin / AndroidX | Library code | Apache-2.0 | In use |

## Assets

No game, RTP, default script, font, or soundfont ships with this project.
Synthetic test fixtures are authored in-repo. A public-domain soundfont may
be considered for MIDI later, with its provenance recorded here first.
