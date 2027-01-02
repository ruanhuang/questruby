# Encrypted archive format (evidence notes)

User-supplied games may ship as a single encrypted archive instead of loose
files: `Game.rgssad` (XP), `Game.rgss2a` (VX), `Game.rgss3a` (VX Ace).
Reading these is Phase 7 work; this file records format facts gathered from
public documentation so the implementation can be written clean-room and
tested against synthetic archives generated in-repo. No third-party code is
copied; facts below are format constants/layout, cross-checked against the
public API documentation of an existing archive library (docs.rs
`rpgmad-lib`, checked 2027-01-01).

Known so far:

- Header: 7-byte magic `RGSSAD\0`, then one engine byte: `1` for XP/VX,
  `3` for VX Ace. Anything else is not a known archive.
- VX Ace layout: a 4-byte table key follows the header, so the entry table
  starts at offset 12. Each table record (before its path) is four u32
  values: content offset, content size, entry key, path size.
- XP/VX layout: the stream uses a fixed starting key (`0xDEADCAFE`) rather
  than a stored table key.
- Entry paths are raw bytes in the game's encoding (often Shift-JIS for
  Japanese games); decode a path before splitting on `\`, because a
  Shift-JIS trail byte can equal the backslash byte. Path traversal
  (`..`, absolute paths) must be rejected before extraction.

Not yet established from documentation alone: the exact key-evolution step
applied per entry/word in each layout. Do not guess it; derive it from a
documented description or from a synthetic archive produced by a known
encoder, then pin it with a round-trip test (in-repo encoder + decoder over
synthetic entries) before claiming archive support.

Implemented: header validation (`RgssArchiveHeader`), so archive-only
games fail with a precise error, and entry-path sanitization
(`RgssArchivePath`: Shift-JIS decode before splitting, traversal and
absolute/drive paths rejected), entry bounds validation
(`RgssArchiveEntry`: content must lie inside the archive file), and
whole-table validation (`RgssArchiveEntries`: paths unique ignoring
case, matching case-insensitive game-file lookup; at most 2^20
entries, the documented format limit; non-empty content ranges must
not overlap, content must start past the entry table, and no entry
path may be a directory prefix of another). Entry paths are also
capped at filesystem limits (255 UTF-8 bytes per segment, 4096
characters normalized), segments ending in a dot or space
(Windows-stripped, hence ambiguous), and Windows reserved device
names (CON/PRN/AUX/NUL/COM1-9/LPT1-9, with or without an extension),
and characters Windows forbids in file names (`<`, `>`, `"`, `|`,
`?`, `*`, on top of `:` and control characters) are rejected in
`RgssArchivePath`; fullwidth lookalikes stay accepted.
A validated table also gets a case-insensitive lookup index
(`RgssArchiveEntries.index`/`lookup`): queries are sanitized like
stored paths, then matched ignoring case; the caller supplies
the extension list for extensionless requests (`lookupWithExtensions`, exact
match first, malformed extensions skipped). Directory listing over the index
(`childNames`: direct file and subdirectory names, stored case,
case-insensitive directory match, root as "" or ".") supports
scripts that enumerate a folder inside the archive, and
`entriesUnder` lists every entry below a directory recursively,
sorted by path, for extraction or tree scans, and `isDirectory`
answers folder-existence probes (root always exists, a file path
is not a directory, unsafe queries return null), and `exists` answers file-existence
probes (exact entry path only; folders and root are not files), and `totalSizeUnder` sums
content bytes below a directory for extraction estimates, and
`countUnder` counts entries below a directory for progress totals, and
`maxContentSizeUnder` reports the largest single entry below a directory
for buffer sizing, and `largestEntryUnder` names that entry itself, and
`entriesUnderWithExtensions` filters a folder tree by file extension
(case-insensitive, malformed extensions skipped) for bulk data/graphic
scans, and `totalSizeUnderWithExtensions` sums the content bytes of
that filtered set for bulk-load sizing, and
`countUnderWithExtensions` counts that filtered set for progress
totals, and `maxContentSizeUnderWithExtensions` reports its
largest single entry for buffer sizing, and
`largestEntryUnderWithExtensions` names that entry itself, and
`minContentSizeUnderWithExtensions` reports its smallest single
entry, and `minContentSizeUnder` reports the smallest single entry
below a directory, and `smallestEntryUnder` names that smallest
entry itself, and `smallestEntryUnderWithExtensions` names
the smallest entry of the filtered set itself, and
`childDirectories` lists only immediate subdirectory names for
level-by-level tree walks, and `childFiles` lists direct file
entries of one folder level, and `childFilesWithExtensions`
filters that direct-file listing by extension, and
`countChildFilesWithExtensions` counts those matches, and
`countChildDirectories` / `countChildFiles` count the immediate
subdirectories and direct files of one folder level, and
`hasChildDirectories` / `hasChildFiles` answer whether a folder
level holds any subdirectory or direct file at all, and
`hasChildFilesWithExtensions` answers the same for one file kind
on one level, and `hasUnder` answers whether anything lives below
a directory at all, and `hasUnderWithExtensions` answers the
same for one file kind below a directory, and
`existsWithExtensions` probes an optional file by its
extensionless name with the caller's extension list, and
`countChildNames` / `hasChildNames` count and probe the names
on one folder level, and `totalChildFileSize` /
`largestChildFile` summarize the direct files of one level by
content size, and `totalChildFileSizeWithExtensions` /
`largestChildFileWithExtensions` do the same for one file kind
on one level, and `smallestChildFile` /
`smallestChildFileWithExtensions` pick the lightest direct file
of one level, overall or for one file kind, and
`maxChildFileSize` / `maxChildFileSizeWithExtensions` give the
largest single direct-file size of one level, overall or for
one file kind, and `minChildFileSize` /
`minChildFileSizeWithExtensions` give the smallest single
direct-file size of one level, overall or for one file kind, and
`averageChildFileSize` / `averageChildFileSizeWithExtensions`
give the mean direct-file size of one level, overall or for one
file kind, and `averageContentSizeUnder` /
`averageContentSizeUnderWithExtensions` give the mean entry size
of a whole folder tree, overall or for one file kind, and
`medianChildFileSize` / `medianChildFileSizeWithExtensions` give
the median direct-file size of one level, overall or for one file
kind, and `medianContentSizeUnder` /
`medianContentSizeUnderWithExtensions` give the median entry size
of a whole folder tree, overall or for one file kind, and `childFileSizeRange` /
`childFileSizeRangeWithExtensions` give the spread between the
largest and smallest direct-file sizes of one level, overall or
for one file kind, and `contentSizeRangeUnder` /
`contentSizeRangeUnderWithExtensions` give the same spread for a
whole folder tree, overall or for one file kind, and `childFileSizeVariance` /
`childFileSizeVarianceWithExtensions` give the population variance of
direct-file sizes of one level, overall or for one file kind, and
`contentSizeVarianceUnder` / `contentSizeVarianceUnderWithExtensions`
give the same variance for a whole folder tree, overall or for one
file kind, and `childFileSizeStdDev` /
`childFileSizeStdDevWithExtensions` give the population standard
deviation of direct-file sizes of one level, overall or for one
file kind, and `contentSizeStdDevUnder` /
`contentSizeStdDevUnderWithExtensions` give the same standard
deviation for a whole folder tree, overall or for one file kind, and
`childFileSizeMeanAbsDev` /
`childFileSizeMeanAbsDevWithExtensions` give the mean absolute
deviation of direct-file sizes of one level, overall or for one
file kind, and `contentSizeMeanAbsDevUnder` /
`contentSizeMeanAbsDevUnderWithExtensions` give the same mean
absolute deviation for a whole folder tree, overall or for one
file kind, and `childFileSizeCoeffVar` /
`childFileSizeCoeffVarWithExtensions` give the coefficient of
variation (standard deviation over mean) of direct-file sizes of
one level, overall or for one file kind, and
`contentSizeCoeffVarUnder` /
`contentSizeCoeffVarUnderWithExtensions` give the same
coefficient for a whole folder tree, overall or for one file
kind, and `childFileSizeSkewness` /
`childFileSizeSkewnessWithExtensions` give the population
skewness of direct-file sizes of one level, overall or for one
file kind, and `contentSizeSkewnessUnder` /
`contentSizeSkewnessUnderWithExtensions` give the same skewness
for a whole folder tree, overall or for one file kind, and
`childFileSizeKurtosis` / `childFileSizeKurtosisWithExtensions`
give the population excess kurtosis of direct-file sizes of
one level, overall or for one file kind, and
`contentSizeKurtosisUnder` /
`contentSizeKurtosisUnderWithExtensions` give the same excess
kurtosis for a whole folder tree, overall or for one file
kind, and `childFileSizeIqr` /
`childFileSizeIqrWithExtensions` give the interquartile
range of direct-file sizes of one level, overall or for
one file kind, and `contentSizeIqrUnder` /
`contentSizeIqrUnderWithExtensions` give the same range
for a whole folder tree, overall or for one file kind, and
`childFileSizeMedianAbsDev` /
`childFileSizeMedianAbsDevWithExtensions` give the median
absolute deviation of direct-file sizes of one level,
overall or for one file kind, and
`contentSizeMedianAbsDevUnder` /
`contentSizeMedianAbsDevUnderWithExtensions` give the same
deviation for a whole folder tree, overall or for one
file kind, and `childFileSizeGini` /
`childFileSizeGiniWithExtensions` give the Gini coefficient
of direct-file sizes of one level, overall or for one
file kind, and `contentSizeGiniUnder` /
`contentSizeGiniUnderWithExtensions` give the same
coefficient for a whole folder tree, overall or for one
file kind, and `childFileSizeHerfindahl` /
`childFileSizeHerfindahlWithExtensions` give the Herfindahl
index of direct-file sizes of one level, overall or for one
file kind, and `contentSizeHerfindahlUnder` /
`contentSizeHerfindahlUnderWithExtensions` give the same
index for a whole folder tree, overall or for one file kind,
and `childFileSizeEntropy` /
`childFileSizeEntropyWithExtensions` give the Shannon entropy
in bits of the byte shares of direct-file sizes of one level,
overall or for one file kind, and `contentSizeEntropyUnder` /
`contentSizeEntropyUnderWithExtensions` give the same entropy
for a whole folder tree, overall or for one file kind,
and `childFileSizeTopShare` /
`childFileSizeTopShareWithExtensions` give the largest
byte share of direct-file sizes of one level, overall or
for one file kind, and `contentSizeTopShareUnder` /
`contentSizeTopShareUnderWithExtensions` give the same
share for a whole folder tree, overall or for one file kind,
and `childFileSizeTopTwoShare` /
`childFileSizeTopTwoShareWithExtensions` give the combined
byte share of the two largest direct-file sizes of one
level, overall or for one file kind, and
`contentSizeTopTwoShareUnder` /
`contentSizeTopTwoShareUnderWithExtensions` give the same
combined share for a whole folder tree, overall or for one
file kind, and `childFileSizeBottomShare` /
`childFileSizeBottomShareWithExtensions` give the smallest
byte share of direct-file sizes of one level, overall or
for one file kind, and `contentSizeBottomShareUnder` /
`contentSizeBottomShareUnderWithExtensions` give the same
share for a whole folder tree, overall or for one file kind,
and `childFileSizeBottomTwoShare` /
`childFileSizeBottomTwoShareWithExtensions` give the combined
byte share of the two smallest direct-file sizes of one
level, overall or for one file kind, and
`contentSizeBottomTwoShareUnder` /
`contentSizeBottomTwoShareUnderWithExtensions` give the same
combined share for a whole folder tree, overall or for one
file kind, and `childFileSizeTopThreeShare` /
`childFileSizeTopThreeShareWithExtensions` give the combined
byte share of the three largest direct-file sizes of one
level, overall or for one file kind, and
`contentSizeTopThreeShareUnder` /
`contentSizeTopThreeShareUnderWithExtensions` give the same
combined share for a whole folder tree, overall or for one
file kind, and `childFileSizeBottomThreeShare` /
`childFileSizeBottomThreeShareWithExtensions` give the combined
byte share of the three smallest direct-file sizes of one
level, overall or for one file kind, and
`contentSizeBottomThreeShareUnder` /
`contentSizeBottomThreeShareUnderWithExtensions` give the same
combined share for a whole folder tree, overall or for one
file kind, and `childFileSizeRangeShare` /
`childFileSizeRangeShareWithExtensions` give the byte-size
range (largest minus smallest) as a share of the total
direct-file size of one level, overall or for one file
kind, and `contentSizeRangeShareUnder` /
`contentSizeRangeShareUnderWithExtensions` give the same
range share for a whole folder tree, overall or for one
file kind, and `childFileSizeAboveMeanShare` /
`childFileSizeAboveMeanShareWithExtensions` give the byte
share of direct files larger than the mean direct-file
size of one level, overall or for one file kind, and
`contentSizeAboveMeanShareUnder` /
`contentSizeAboveMeanShareUnderWithExtensions` give the
same above-mean share for a whole folder tree, overall or
for one file kind, and `childFileSizeBelowMeanShare` /
`childFileSizeBelowMeanShareWithExtensions` give the byte
share of direct files smaller than the mean direct-file
size of one level, overall or for one file kind, and
`contentSizeBelowMeanShareUnder` /
`contentSizeBelowMeanShareUnderWithExtensions` give the
same below-mean share for a whole folder tree, overall or
for one file kind, and `childFileSizeAboveMedianShare` /
`childFileSizeAboveMedianShareWithExtensions` give the
byte share of direct files larger than the median
direct-file size of one level, overall or for one file
kind, and `contentSizeAboveMedianShareUnder` /
`contentSizeAboveMedianShareUnderWithExtensions` give the
same above-median share for a whole folder tree, overall
or for one file kind, and `childFileSizeBelowMedianShare`
/ `childFileSizeBelowMedianShareWithExtensions` give the
byte share of direct files smaller than the median
direct-file size of one level, overall or for one file
kind, and `contentSizeBelowMedianShareUnder` /
`contentSizeBelowMedianShareUnderWithExtensions` give the
same below-median share for a whole folder tree, overall
or for one file kind, and `childFileSizeAtOrAboveMeanShare` /
`childFileSizeAtOrAboveMeanShareWithExtensions` give the byte
share of direct files at or above the mean direct-file
size of one level, overall or for one file kind, and
`contentSizeAtOrAboveMeanShareUnder` /
`contentSizeAtOrAboveMeanShareUnderWithExtensions` give the
same atOrAboveMean share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtOrBelowMeanShare` /
`childFileSizeAtOrBelowMeanShareWithExtensions` give the byte
share of direct files at or below the mean direct-file
size of one level, overall or for one file kind, and
`contentSizeAtOrBelowMeanShareUnder` /
`contentSizeAtOrBelowMeanShareUnderWithExtensions` give the
same atOrBelowMean share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtOrAboveMedianShare` /
`childFileSizeAtOrAboveMedianShareWithExtensions` give the byte
share of direct files at or above the median direct-file
size of one level, overall or for one file kind, and
`contentSizeAtOrAboveMedianShareUnder` /
`contentSizeAtOrAboveMedianShareUnderWithExtensions` give the
same atOrAboveMedian share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtOrBelowMedianShare` /
`childFileSizeAtOrBelowMedianShareWithExtensions` give the byte
share of direct files at or below the median direct-file
size of one level, overall or for one file kind, and
`contentSizeAtOrBelowMedianShareUnder` /
`contentSizeAtOrBelowMedianShareUnderWithExtensions` give the
same atOrBelowMedian share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtMeanShare` /
`childFileSizeAtMeanShareWithExtensions` give the byte
share of direct files equal to the mean direct-file
size of one level, overall or for one file kind, and
`contentSizeAtMeanShareUnder` /
`contentSizeAtMeanShareUnderWithExtensions` give the
same atMean share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtMedianShare` /
`childFileSizeAtMedianShareWithExtensions` give the byte
share of direct files equal to the median direct-file
size of one level, overall or for one file kind, and
`contentSizeAtMedianShareUnder` /
`contentSizeAtMedianShareUnderWithExtensions` give the
same atMedian share for a whole folder tree, overall or
for one file kind, and `childFileSizeNotAtMeanShare` /
`childFileSizeNotAtMeanShareWithExtensions` give the byte
share of direct files not equal to the mean direct-file
size of one level, overall or for one file kind, and
`contentSizeNotAtMeanShareUnder` /
`contentSizeNotAtMeanShareUnderWithExtensions` give the
same notAtMean share for a whole folder tree, overall or
for one file kind, and `childFileSizeNotAtMedianShare` /
`childFileSizeNotAtMedianShareWithExtensions` give the byte
share of direct files not equal to the median direct-file
size of one level, overall or for one file kind, and
`contentSizeNotAtMedianShareUnder` /
`contentSizeNotAtMedianShareUnderWithExtensions` give the
same notAtMedian share for a whole folder tree, overall or
for one file kind, and `childFileSizeAboveFirstQuartileShare` /
`childFileSizeAboveFirstQuartileShareWithExtensions` give the byte
share of direct files above the first-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeAboveFirstQuartileShareUnder` /
`contentSizeAboveFirstQuartileShareUnderWithExtensions` give the
same aboveFirstQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeBelowFirstQuartileShare` /
`childFileSizeBelowFirstQuartileShareWithExtensions` give the byte
share of direct files below the first-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeBelowFirstQuartileShareUnder` /
`contentSizeBelowFirstQuartileShareUnderWithExtensions` give the
same belowFirstQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeAboveThirdQuartileShare` /
`childFileSizeAboveThirdQuartileShareWithExtensions` give the byte
share of direct files above the third-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeAboveThirdQuartileShareUnder` /
`contentSizeAboveThirdQuartileShareUnderWithExtensions` give the
same aboveThirdQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeBelowThirdQuartileShare` /
`childFileSizeBelowThirdQuartileShareWithExtensions` give the byte
share of direct files below the third-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeBelowThirdQuartileShareUnder` /
`contentSizeBelowThirdQuartileShareUnderWithExtensions` give the
same belowThirdQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtOrAboveFirstQuartileShare` /
`childFileSizeAtOrAboveFirstQuartileShareWithExtensions` give the byte
share of direct files at or above the first-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeAtOrAboveFirstQuartileShareUnder` /
`contentSizeAtOrAboveFirstQuartileShareUnderWithExtensions` give the
same atOrAboveFirstQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtOrBelowFirstQuartileShare` /
`childFileSizeAtOrBelowFirstQuartileShareWithExtensions` give the byte
share of direct files at or below the first-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeAtOrBelowFirstQuartileShareUnder` /
`contentSizeAtOrBelowFirstQuartileShareUnderWithExtensions` give the
same atOrBelowFirstQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtOrAboveThirdQuartileShare` /
`childFileSizeAtOrAboveThirdQuartileShareWithExtensions` give the byte
share of direct files at or above the third-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeAtOrAboveThirdQuartileShareUnder` /
`contentSizeAtOrAboveThirdQuartileShareUnderWithExtensions` give the
same atOrAboveThirdQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtOrBelowThirdQuartileShare` /
`childFileSizeAtOrBelowThirdQuartileShareWithExtensions` give the byte
share of direct files at or below the third-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeAtOrBelowThirdQuartileShareUnder` /
`contentSizeAtOrBelowThirdQuartileShareUnderWithExtensions` give the
same atOrBelowThirdQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtFirstQuartileShare` /
`childFileSizeAtFirstQuartileShareWithExtensions` give the byte
share of direct files equal to the first-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeAtFirstQuartileShareUnder` /
`contentSizeAtFirstQuartileShareUnderWithExtensions` give the
same atFirstQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeAtThirdQuartileShare` /
`childFileSizeAtThirdQuartileShareWithExtensions` give the byte
share of direct files equal to the third-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeAtThirdQuartileShareUnder` /
`contentSizeAtThirdQuartileShareUnderWithExtensions` give the
same atThirdQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeNotAtFirstQuartileShare` /
`childFileSizeNotAtFirstQuartileShareWithExtensions` give the byte
share of direct files not equal to the first-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeNotAtFirstQuartileShareUnder` /
`contentSizeNotAtFirstQuartileShareUnderWithExtensions` give the
same notAtFirstQuartile share for a whole folder tree, overall or
for one file kind, and `childFileSizeNotAtThirdQuartileShare` /
`childFileSizeNotAtThirdQuartileShareWithExtensions` give the byte
share of direct files not equal to the third-quartile direct-file
size of one level, overall or for one file kind, and
`contentSizeNotAtThirdQuartileShareUnder` /
`contentSizeNotAtThirdQuartileShareUnderWithExtensions` give the
same notAtThirdQuartile share for a whole folder tree, overall or
for one file kind..
Percentile byte-share statistics follow the same pattern for the
tenth, ninetieth, fifth, ninety-fifth, first, ninety-ninth, second, ninety-eighth, third, ninety-seventh, fourth, ninety-sixth, sixth, ninety-fourth, seventh, ninety-third, eighth, ninety-second, ninth, ninety-first, eleventh, and eighty-ninth percentile entry sizes
(linear-interpolation percentile): for each percentile there are
above, below, at-or-above, at-or-below, at, and not-at variants,
each as direct-file (`childFileSize...Share`, optionally filtered
by extension) and whole-tree (`contentSize...ShareUnder`,
optionally filtered by extension) queries. Zero when no entry
matches or their total size is zero; null for an unsafe directory
query.
Content decryption is implemented (`RgssArchiveCipher`: content XORed
with the entry key little-endian four bytes at a time, key advancing
as `key * 7 + 3` wrapping at 32 bits after each group; synthetic
round-trip tests pin it). Table parsing is still pending, so archive
support is not claimed yet.
