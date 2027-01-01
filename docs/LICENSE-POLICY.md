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
| CRuby 3.4.13 | Ruby interpreter | Ruby License or BSD-2-Clause (choose BSD-2-Clause) | Pinned for spike, see below |
| mruby | Ruby interpreter | MIT | Spike, likely rejected: incomplete MRI behavior |
| Oboe | Android audio output | Apache-2.0 | Candidate |
| stb_image / stb_truetype / stb_vorbis | Image, font, Ogg decoding | MIT or public domain | Candidate |
| dr_wav / dr_mp3 / dr_flac | Audio decoding | MIT-0 or public domain | Candidate |
| minimp3 | MP3 decoding | CC0 | Candidate |
| FreeType | Font rendering | FreeType License or GPL (choose FreeType License) | Candidate |
| SDL | Platform layer | zlib | Candidate, only if the Android surface/input story needs it |
| Kotlin / AndroidX | Library code | Apache-2.0 | In use |

## Pinned components

### CRuby 3.4.13 (linked; BSD-2-Clause text in NOTICE)

- Source: https://cache.ruby-lang.org/pub/ruby/3.4/ruby-3.4.13.tar.gz
  (official release, 18 Nov 2026; announcement at
  https://www.ruby-lang.org/en/news/2026/11/18/ruby-3-4-13-released/)
- Size: 22523151 bytes
- SHA-256: `d0d3bf3dd8c224a3c3b7ecd816a0f1b2cbcf4f87b5afcbdbe91d3fef177f351a`
  (verified 2026-12-30 against the announcement; CI must re-verify this
  hash after download and fail on mismatch)
- Chosen license: **BSD-2-Clause** (the `BSDL` file in the tarball).
  `COPYING` in the tarball offers redistribution under either the
  2-clause BSDL or the Ruby License; QuestRuby chooses BSD-2-Clause.
- Why 3.4.x, not 4.x: a mature, still-maintained line closer to the
  Ruby 1.8/1.9 behavior RGSS scripts target, so the Phase 2 shim list
  stays smaller; 4.1.0 was only days old at pinning time. Revisit only
  on spike evidence.
- `LEGAL` in the tarball lists per-file exceptions, all permissive or
  covered by an exception; the ones to keep in mind:
  - `parse.c` / `parse.h`: Bison-generated, GPL with the Bison exception
    permitting redistribution under the Ruby license terms.
  - `tool/config.guess` / `tool/config.sub`: GPLv3+ with the Autoconf
    exception; build-time only, never linked or shipped in the library.
  - `win32/win32.c`, `include/ruby/win32.h`: Artistic License or GPL;
    not built on Android.
  - The rest are BSD-style, MIT, CC0, zlib-style, or public domain
    (Onigmo, ccan, enc/trans data, digest, psych, rubygems, bundler).
- The CRuby copyright and BSD-2-Clause text are preserved in
  `NOTICE` (binary redistribution condition). Build-time-only files
  (`tool/config.*`, test/spec trees) are never shipped in the AAR;
  only the extracted stdlib `.rb` tree is packaged as assets.

### AndroidX Test (test-only, not shipped in the AAR)

- `androidx.test.ext:junit:1.1.5` and `androidx.test:runner:1.5.2`,
  Apache-2.0, used only by `androidTest` instrumented tests. They are
  not linked into the library AAR or the sample APK.

## Assets

No game, RTP, default script, font, or soundfont ships with this project.
Synthetic test fixtures are authored in-repo. A public-domain soundfont may
be considered for MIDI later, with its provenance recorded here first.
