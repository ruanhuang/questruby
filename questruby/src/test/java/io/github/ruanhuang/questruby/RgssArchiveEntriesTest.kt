package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RgssArchiveEntriesTest {

    private fun entry(path: String): RgssArchiveEntry =
        RgssArchiveEntry(0, 0, 0, path)

    private fun entry(path: String, offset: Long, size: Long) =
        RgssArchiveEntry(offset, size, 0, path)

    @Test
    fun acceptsUniquePaths() {
        val entries = listOf(
            entry("Data/Map001.rxdata"),
            entry("Data/Map002.rxdata"),
            entry("Graphics/hero.png"),
        )
        assertEquals(entries, RgssArchiveEntries.validate(entries))
        assertEquals(
            emptyList<RgssArchiveEntry>(),
            RgssArchiveEntries.validate(emptyList()),
        )
    }

    @Test
    fun rejectsExactDuplicates() {
        assertNull(
            RgssArchiveEntries.validate(
                listOf(entry("Data/a.rxdata"), entry("Data/a.rxdata")),
            ),
        )
    }

    @Test
    fun rejectsCaseOnlyDuplicates() {
        assertNull(
            RgssArchiveEntries.validate(
                listOf(entry("Data/A.rxdata"), entry("data/a.RXDATA")),
            ),
        )
    }

    @Test
    fun rejectsFileFolderPrefixConflicts() {
        // A file named "Data" and a file under folder "Data" conflict,
        // in either listing order and ignoring case.
        assertNull(
            RgssArchiveEntries.validate(
                listOf(entry("Data"), entry("Data/a.rxdata")),
            ),
        )
        assertNull(
            RgssArchiveEntries.validate(
                listOf(entry("data/a.rxdata"), entry("DATA")),
            ),
        )
        assertNull(
            RgssArchiveEntries.validate(
                listOf(
                    entry("Graphics/Characters/hero.png"),
                    entry("Graphics/Characters"),
                ),
            ),
        )
        // Sibling names sharing a text prefix are fine.
        val entries = listOf(
            entry("Data.rxdata"),
            entry("Data2/a.rxdata"),
            entry("Data/a.rxdata"),
        )
        assertEquals(entries, RgssArchiveEntries.validate(entries))
    }

    @Test
    fun rejectsTooManyEntries() {
        val entries = List(RgssArchiveEntries.MAX_ENTRIES + 1) {
            entry("Data/f$it.rxdata")
        }
        assertNull(RgssArchiveEntries.validate(entries))
    }

    @Test
    fun rejectsOverlappingContent() {
        assertNull(
            RgssArchiveEntries.validate(
                listOf(
                    entry("Data/a.rxdata", 100, 50),
                    entry("Data/b.rxdata", 149, 10),
                ),
            ),
        )
        // Same overlap, listed in the other order.
        assertNull(
            RgssArchiveEntries.validate(
                listOf(
                    entry("Data/b.rxdata", 149, 10),
                    entry("Data/a.rxdata", 100, 50),
                ),
            ),
        )
    }

    @Test
    fun rejectsContentBeforeTableEnd() {
        // Table ends at byte 200; content starting inside it is corrupt.
        assertNull(
            RgssArchiveEntries.validate(
                listOf(entry("Data/a.rxdata", 199, 10)),
                contentFloor = 200,
            ),
        )
        assertNull(
            RgssArchiveEntries.validate(
                listOf(entry("Data/a.rxdata", 200, 10)),
                contentFloor = -1,
            ),
        )
        val entries = listOf(
            entry("Data/a.rxdata", 200, 10),
            // Zero-size entries carry no bytes, so their offset is free.
            entry("Data/empty.rxdata", 0, 0),
        )
        assertEquals(entries, RgssArchiveEntries.validate(entries, 200))
    }

    @Test
    fun acceptsAdjacentAndZeroSizeContent() {
        val entries = listOf(
            entry("Data/a.rxdata", 100, 50),
            entry("Data/b.rxdata", 150, 10),
            entry("Data/empty.rxdata", 100, 0),
            entry("Data/empty2.rxdata", 100, 0),
        )
        assertEquals(entries, RgssArchiveEntries.validate(entries))
    }

    @Test
    fun indexAndLookupIgnoreCaseAndSeparators() {
        val hero = entry("Graphics/Characters/Hero.png")
        val map = entry("Data/Map001.rxdata")
        val index = RgssArchiveEntries.index(listOf(hero, map))
        assertEquals(
            hero,
            RgssArchiveEntries.lookup(
                index!!, "graphics\\characters\\HERO.PNG"),
        )
        assertEquals(
            map,
            RgssArchiveEntries.lookup(index, "./Data//Map001.rxdata"),
        )
        assertNull(
            RgssArchiveEntries.lookup(index, "Data/Map002.rxdata"))
        // Unsafe queries never resolve, even toward a real entry.
        assertNull(
            RgssArchiveEntries.lookup(index, "../Data/Map001.rxdata"))
        assertNull(RgssArchiveEntries.lookup(index, ""))
    }

    @Test
    fun indexRejectsInvalidTable() {
        assertNull(
            RgssArchiveEntries.index(
                listOf(
                    entry("Data/A.rxdata"),
                    entry("data/a.RXDATA"),
                ),
            ),
        )
        assertEquals(
            emptyMap<String, RgssArchiveEntry>(),
            RgssArchiveEntries.index(emptyList()),
        )
    }

    @Test
    fun lookupWithExtensionsTriesInOrderExactFirst() {
        val png = entry("Graphics/hero.png")
        val jpg = entry("Graphics/hero.jpg")
        val exact = entry("Graphics/icon")
        val iconPng = entry("Graphics/icon.png")
        val index = RgssArchiveEntries.index(
            listOf(png, jpg, exact, iconPng))!!
        val exts = listOf("jpg", ".png")
        // Order matters: jpg is tried before png.
        assertEquals(
            jpg,
            RgssArchiveEntries.lookupWithExtensions(
                index, "graphics/HERO", exts),
        )
        // An exact extensionless entry beats any appended match.
        assertEquals(
            exact,
            RgssArchiveEntries.lookupWithExtensions(
                index, "Graphics/icon", exts),
        )
        // Malformed extensions are skipped, not joined into a path.
        assertNull(
            RgssArchiveEntries.lookupWithExtensions(
                index, "Graphics/missing",
                listOf("../png", "", "p/ng")),
        )
        assertNull(
            RgssArchiveEntries.lookupWithExtensions(
                index, "../Graphics/hero", exts),
        )
    }

    @Test
    fun childNamesListsFilesAndSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata"),
                entry("Data/Map002.rxdata"),
                entry("data/Sub/extra.rxdata"),
                entry("Graphics/hero.png"),
                entry("Game.ini"),
            ))!!
        assertEquals(
            listOf("Data", "Game.ini", "Graphics"),
            RgssArchiveEntries.childNames(index, ""),
        )
        assertEquals(
            listOf("Data", "Game.ini", "Graphics"),
            RgssArchiveEntries.childNames(index, "."),
        )
        // Directory match ignores case and separator style; the
        // "data" spelling in one entry does not split the folder.
        assertEquals(
            listOf("Map001.rxdata", "Map002.rxdata", "Sub"),
            RgssArchiveEntries.childNames(index, "DATA\\"),
        )
        assertEquals(
            emptyList<String>(),
            RgssArchiveEntries.childNames(index, "Audio"),
        )
        assertNull(RgssArchiveEntries.childNames(index, "../Data"))
        assertNull(RgssArchiveEntries.childNames(index, "/Data"))
    }

    @Test
    fun entriesUnderListsRecursivelySorted() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map002.rxdata"),
                entry("Data/Sub/extra.rxdata"),
                entry("data/Map001.rxdata"),
                entry("Graphics/hero.png"),
                entry("Database/notes.txt"),
            ))!!
        // Recursive, case-insensitive directory match, sorted by
        // path; "Database" is not under "Data".
        assertEquals(
            listOf(
                "data/Map001.rxdata",
                "Data/Map002.rxdata",
                "Data/Sub/extra.rxdata",
            ),
            RgssArchiveEntries.entriesUnder(index, "DATA")
                ?.map { it.path },
        )
        assertEquals(
            5,
            RgssArchiveEntries.entriesUnder(index, "")?.size,
        )
        assertEquals(
            5,
            RgssArchiveEntries.entriesUnder(index, ".")?.size,
        )
        assertEquals(
            emptyList<RgssArchiveEntry>(),
            RgssArchiveEntries.entriesUnder(index, "Audio"),
        )
        assertNull(RgssArchiveEntries.entriesUnder(index, "../Data"))
        assertNull(RgssArchiveEntries.entriesUnder(index, "/Data"))
    }

    @Test
    fun isDirectoryDetectsFoldersOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata"),
                entry("data/Sub/extra.rxdata"),
                entry("Game.ini"),
            ))!!
        assertEquals(true, RgssArchiveEntries.isDirectory(index, ""))
        assertEquals(true, RgssArchiveEntries.isDirectory(index, "."))
        // Case and separator style do not split a folder.
        assertEquals(
            true, RgssArchiveEntries.isDirectory(index, "DATA\\sub"))
        // A file's own path and an absent folder are not directories.
        assertEquals(
            false, RgssArchiveEntries.isDirectory(index, "Game.ini"))
        assertEquals(
            false, RgssArchiveEntries.isDirectory(index, "Audio"))
        assertNull(RgssArchiveEntries.isDirectory(index, "../Data"))
        assertNull(RgssArchiveEntries.isDirectory(index, "/Data"))
        // The root exists even when the table is empty.
        val empty = RgssArchiveEntries.index(emptyList())!!
        assertEquals(true, RgssArchiveEntries.isDirectory(empty, ""))
        assertEquals(
            false, RgssArchiveEntries.isDirectory(empty, "Data"))
    }

    @Test
    fun existsDetectsFilesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata"),
                entry("Game.ini"),
            ))!!
        assertEquals(
            true, RgssArchiveEntries.exists(index, "data\\MAP001.rxdata"))
        assertEquals(true, RgssArchiveEntries.exists(index, "Game.ini"))
        // Folders and the root are not files.
        assertEquals(false, RgssArchiveEntries.exists(index, "Data"))
        assertEquals(false, RgssArchiveEntries.exists(index, ""))
        assertEquals(false, RgssArchiveEntries.exists(index, "."))
        assertEquals(
            false, RgssArchiveEntries.exists(index, "Data/Map002.rxdata"))
        assertNull(RgssArchiveEntries.exists(index, "../Game.ini"))
        assertNull(RgssArchiveEntries.exists(index, "/Game.ini"))
    }

    @Test
    fun totalSizeUnderSumsContentBytes() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.rxdata", 100, 23),
                entry("Game.ini", 123, 7),
            ))!!
        assertEquals(130L, RgssArchiveEntries.totalSizeUnder(index, ""))
        assertEquals(123L, RgssArchiveEntries.totalSizeUnder(index, "DATA"))
        assertEquals(
            0L, RgssArchiveEntries.totalSizeUnder(index, "Audio"))
        assertNull(RgssArchiveEntries.totalSizeUnder(index, "../Data"))
    }

    @Test
    fun countUnderCountsEntriesBelow() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.rxdata", 100, 23),
                entry("Game.ini", 123, 7),
            ))!!
        assertEquals(3, RgssArchiveEntries.countUnder(index, ""))
        assertEquals(2, RgssArchiveEntries.countUnder(index, "DATA"))
        assertEquals(1, RgssArchiveEntries.countUnder(index, "data/sub"))
        assertEquals(0, RgssArchiveEntries.countUnder(index, "Audio"))
        // A file's own path has nothing below it.
        assertEquals(0, RgssArchiveEntries.countUnder(index, "Game.ini"))
        assertNull(RgssArchiveEntries.countUnder(index, "../Data"))
    }

    @Test
    fun maxContentSizeUnderFindsLargestEntry() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.rxdata", 100, 23),
                entry("Game.ini", 123, 7),
            ))!!
        assertEquals(
            100L, RgssArchiveEntries.maxContentSizeUnder(index, ""))
        assertEquals(
            23L, RgssArchiveEntries.maxContentSizeUnder(index, "data/sub"))
        assertEquals(
            0L, RgssArchiveEntries.maxContentSizeUnder(index, "Audio"))
        assertNull(RgssArchiveEntries.maxContentSizeUnder(index, "../Data"))
    }

    @Test
    fun largestEntryUnderNamesLargestEntry() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.rxdata", 100, 23),
                entry("Game.ini", 123, 7),
            ))!!
        assertEquals(
            "Data/Map001.rxdata",
            RgssArchiveEntries.largestEntryUnder(index, "")?.path)
        assertEquals(
            "data/Sub/extra.rxdata",
            RgssArchiveEntries.largestEntryUnder(index, "data/sub")?.path)
        assertNull(RgssArchiveEntries.largestEntryUnder(index, "Audio"))
        assertNull(RgssArchiveEntries.largestEntryUnder(index, "../Data"))
    }

    @Test
    fun entriesUnderWithExtensionsFiltersByExtension() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(
            listOf("Data/Map001.rxdata", "data/Sub/extra.RXDATA"),
            RgssArchiveEntries.entriesUnderWithExtensions(
                index, "DATA", listOf("rxdata"))?.map { it.path })
        assertEquals(
            listOf("Data/notes.txt", "Graphics/hero.png"),
            RgssArchiveEntries.entriesUnderWithExtensions(
                index, "", listOf(".txt", "png", "bad/ext", ""))?.map {
                it.path
            })
        assertEquals(
            emptyList<String>(),
            RgssArchiveEntries.entriesUnderWithExtensions(
                index, "Data", emptyList())?.map { it.path })
        assertNull(
            RgssArchiveEntries.entriesUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun totalSizeUnderWithExtensionsSumsFilteredEntries() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(
            123L,
            RgssArchiveEntries.totalSizeUnderWithExtensions(
                index, "DATA", listOf("rxdata")))
        assertEquals(
            57L,
            RgssArchiveEntries.totalSizeUnderWithExtensions(
                index, "", listOf(".txt", "png", "bad/ext", "")))
        assertEquals(
            0L,
            RgssArchiveEntries.totalSizeUnderWithExtensions(
                index, "Data", emptyList()))
        assertNull(
            RgssArchiveEntries.totalSizeUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }
    @Test
    fun countUnderWithExtensionsCountsFilteredEntries() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(
            2,
            RgssArchiveEntries.countUnderWithExtensions(
                index, "DATA", listOf("rxdata")))
        assertEquals(
            2,
            RgssArchiveEntries.countUnderWithExtensions(
                index, "", listOf(".txt", "png", "bad/ext", "")))
        assertEquals(
            0,
            RgssArchiveEntries.countUnderWithExtensions(
                index, "Data", emptyList()))
        assertNull(
            RgssArchiveEntries.countUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }
    @Test
    fun maxContentSizeUnderWithExtensionsReportsLargestFiltered() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(
            100L,
            RgssArchiveEntries.maxContentSizeUnderWithExtensions(
                index, "DATA", listOf("rxdata")))
        assertEquals(
            50L,
            RgssArchiveEntries.maxContentSizeUnderWithExtensions(
                index, "", listOf(".txt", "png", "bad/ext", "")))
        assertEquals(
            0L,
            RgssArchiveEntries.maxContentSizeUnderWithExtensions(
                index, "Data", emptyList()))
        assertNull(
            RgssArchiveEntries.maxContentSizeUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }
    @Test
    fun largestEntryUnderWithExtensionsNamesLargestFiltered() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(
            "Data/Map001.rxdata",
            RgssArchiveEntries.largestEntryUnderWithExtensions(
                index, "DATA", listOf("rxdata"))?.path)
        assertEquals(
            "Graphics/hero.png",
            RgssArchiveEntries.largestEntryUnderWithExtensions(
                index, "", listOf(".txt", "png", "bad/ext", ""))?.path)
        assertNull(
            RgssArchiveEntries.largestEntryUnderWithExtensions(
                index, "Data", emptyList()))
        assertNull(
            RgssArchiveEntries.largestEntryUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }
    @Test
    fun minContentSizeUnderWithExtensionsReportsSmallestFiltered() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(
            23L,
            RgssArchiveEntries.minContentSizeUnderWithExtensions(
                index, "DATA", listOf("rxdata")))
        assertEquals(
            7L,
            RgssArchiveEntries.minContentSizeUnderWithExtensions(
                index, "", listOf(".txt", "png", "bad/ext", "")))
        assertEquals(
            0L,
            RgssArchiveEntries.minContentSizeUnderWithExtensions(
                index, "Data", emptyList()))
        assertNull(
            RgssArchiveEntries.minContentSizeUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun minContentSizeUnderReportsSmallest() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(7L, RgssArchiveEntries.minContentSizeUnder(index, "DATA"))
        assertEquals(7L, RgssArchiveEntries.minContentSizeUnder(index, ""))
        assertEquals(0L, RgssArchiveEntries.minContentSizeUnder(index, "Missing"))
        assertNull(RgssArchiveEntries.minContentSizeUnder(index, "../Data"))
    }
    @Test
    fun smallestEntryUnderNamesSmallest() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(
            "Data/notes.txt",
            RgssArchiveEntries.smallestEntryUnder(index, "DATA")?.path)
        assertEquals(
            "Data/notes.txt",
            RgssArchiveEntries.smallestEntryUnder(index, "")?.path)
        assertEquals(
            "data/Sub/extra.RXDATA",
            RgssArchiveEntries.smallestEntryUnder(index, "data/sub")?.path)
        assertNull(RgssArchiveEntries.smallestEntryUnder(index, "Audio"))
        assertNull(RgssArchiveEntries.smallestEntryUnder(index, "../Data"))
    }

    @Test
    fun smallestEntryUnderWithExtensionsNamesSmallestFiltered() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/hero.png", 130, 50),
            ))!!
        assertEquals(
            "data/Sub/extra.RXDATA",
            RgssArchiveEntries.smallestEntryUnderWithExtensions(
                index, "DATA", listOf("rxdata"))?.path)
        assertEquals(
            "Data/notes.txt",
            RgssArchiveEntries.smallestEntryUnderWithExtensions(
                index, "", listOf(".txt", "png", "bad/ext", ""))?.path)
        assertNull(
            RgssArchiveEntries.smallestEntryUnderWithExtensions(
                index, "Data", emptyList()))
        assertNull(
            RgssArchiveEntries.smallestEntryUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childDirectoriesListsOnlySubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("Graphics/Pictures/hero.png", 130, 50),
                entry("readme.txt", 180, 5),
            ))!!
        assertEquals(
            listOf("Data", "Graphics"),
            RgssArchiveEntries.childDirectories(index, ""))
        assertEquals(
            listOf("Sub"),
            RgssArchiveEntries.childDirectories(index, "DATA"))
        assertEquals(
            emptyList<String>(),
            RgssArchiveEntries.childDirectories(index, "Graphics/Pictures"))
        assertEquals(
            emptyList<String>(),
            RgssArchiveEntries.childDirectories(index, "Missing"))
        assertNull(RgssArchiveEntries.childDirectories(index, "../Data"))
    }

    @Test
    fun childFilesListsOnlyDirectFiles() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("readme.txt", 130, 5),
            ))!!
        assertEquals(
            listOf("readme.txt"),
            RgssArchiveEntries.childFiles(index, "")?.map { it.path })
        assertEquals(
            listOf("Data/Map001.rxdata", "Data/notes.txt"),
            RgssArchiveEntries.childFiles(index, "DATA")?.map { it.path })
        assertEquals(
            emptyList<String>(),
            RgssArchiveEntries.childFiles(index, "Missing")?.map { it.path })
        assertNull(RgssArchiveEntries.childFiles(index, "../Data"))
    }

    @Test
    fun childFilesWithExtensionsFiltersDirectFilesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("readme.txt", 130, 5),
            ))!!
        assertEquals(
            listOf("Data/Map001.rxdata"),
            RgssArchiveEntries.childFilesWithExtensions(
                index, "DATA", listOf(".rxdata"))?.map { it.path })
        assertEquals(
            listOf("readme.txt"),
            RgssArchiveEntries.childFilesWithExtensions(
                index, "", listOf("txt", "bad/ext", ""))?.map { it.path })
        assertEquals(
            emptyList<String>(),
            RgssArchiveEntries.childFilesWithExtensions(
                index, "Data", emptyList())?.map { it.path })
        assertNull(
            RgssArchiveEntries.childFilesWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun countChildFilesWithExtensionsCountsDirectMatches() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/Map002.rxdata", 123, 7),
                entry("Data/notes.txt", 130, 5),
            ))!!
        assertEquals(
            2,
            RgssArchiveEntries.countChildFilesWithExtensions(
                index, "DATA", listOf("rxdata")))
        assertEquals(
            0,
            RgssArchiveEntries.countChildFilesWithExtensions(
                index, "Data", emptyList()))
        assertNull(
            RgssArchiveEntries.countChildFilesWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun countChildDirectoriesCountsSubdirectoriesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Graphics/Pictures/hero.png", 123, 50),
                entry("readme.txt", 173, 5),
            ))!!
        assertEquals(
            2, RgssArchiveEntries.countChildDirectories(index, ""))
        assertEquals(
            1, RgssArchiveEntries.countChildDirectories(index, "DATA"))
        assertEquals(
            0,
            RgssArchiveEntries.countChildDirectories(index, "Missing"))
        assertNull(
            RgssArchiveEntries.countChildDirectories(index, "../Data"))
    }

    @Test
    fun countChildFilesCountsDirectFilesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("Data/notes.txt", 123, 7),
                entry("readme.txt", 130, 5),
            ))!!
        assertEquals(1, RgssArchiveEntries.countChildFiles(index, ""))
        assertEquals(
            2, RgssArchiveEntries.countChildFiles(index, "DATA"))
        assertEquals(
            0, RgssArchiveEntries.countChildFiles(index, "Missing"))
        assertNull(RgssArchiveEntries.countChildFiles(index, "../Data"))
    }

    @Test
    fun hasChildDirectoriesReportsSubdirectoriesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Map001.rxdata", 0, 100),
                entry("data/Sub/extra.RXDATA", 100, 23),
                entry("readme.txt", 123, 5),
            ))!!
        assertEquals(
            true, RgssArchiveEntries.hasChildDirectories(index, ""))
        assertEquals(
            true, RgssArchiveEntries.hasChildDirectories(index, "DATA"))
        assertEquals(
            false,
            RgssArchiveEntries.hasChildDirectories(index, "Data/Sub"))
        assertEquals(
            false,
            RgssArchiveEntries.hasChildDirectories(index, "Missing"))
        assertNull(
            RgssArchiveEntries.hasChildDirectories(index, "../Data"))
    }

    @Test
    fun hasChildFilesReportsDirectFilesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/extra.RXDATA", 0, 23),
                entry("readme.txt", 23, 5),
            ))!!
        assertEquals(
            true, RgssArchiveEntries.hasChildFiles(index, ""))
        assertEquals(
            false, RgssArchiveEntries.hasChildFiles(index, "DATA"))
        assertEquals(
            true, RgssArchiveEntries.hasChildFiles(index, "data/sub"))
        assertEquals(
            false, RgssArchiveEntries.hasChildFiles(index, "Missing"))
        assertNull(RgssArchiveEntries.hasChildFiles(index, "../Data"))
    }

    @Test
    fun hasChildFilesWithExtensionsReportsDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/extra.RXDATA", 0, 23),
                entry("Data/notes.txt", 23, 7),
                entry("readme.txt", 30, 5),
            ))!!
        assertEquals(
            true,
            RgssArchiveEntries.hasChildFilesWithExtensions(
                index, "", listOf("txt")))
        assertEquals(
            false,
            RgssArchiveEntries.hasChildFilesWithExtensions(
                index, "DATA", listOf(".rxdata")))
        assertEquals(
            true,
            RgssArchiveEntries.hasChildFilesWithExtensions(
                index, "data/sub", listOf("RXDATA")))
        assertEquals(
            false,
            RgssArchiveEntries.hasChildFilesWithExtensions(
                index, "Missing", listOf("txt")))
        assertNull(
            RgssArchiveEntries.hasChildFilesWithExtensions(
                index, "../Data", listOf("txt")))
    }

    @Test
    fun hasUnderReportsAnythingBelowDirectory() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/extra.rxdata", 0, 23),
                entry("readme.txt", 23, 5),
            ))!!
        assertEquals(true, RgssArchiveEntries.hasUnder(index, ""))
        assertEquals(true, RgssArchiveEntries.hasUnder(index, "DATA"))
        assertEquals(
            true, RgssArchiveEntries.hasUnder(index, "data/sub"))
        assertEquals(
            false, RgssArchiveEntries.hasUnder(index, "Missing"))
        assertNull(RgssArchiveEntries.hasUnder(index, "../Data"))
    }

    @Test
    fun hasUnderWithExtensionsReportsNestedMatches() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/extra.RXDATA", 0, 23),
                entry("Data/notes.txt", 23, 7),
                entry("readme.txt", 30, 5),
            ))!!
        assertEquals(
            true,
            RgssArchiveEntries.hasUnderWithExtensions(
                index, "", listOf("rxdata")))
        assertEquals(
            true,
            RgssArchiveEntries.hasUnderWithExtensions(
                index, "DATA", listOf(".RXDATA")))
        assertEquals(
            false,
            RgssArchiveEntries.hasUnderWithExtensions(
                index, "Data/Sub", listOf("txt")))
        assertEquals(
            false,
            RgssArchiveEntries.hasUnderWithExtensions(
                index, "Missing", listOf("txt")))
        assertNull(
            RgssArchiveEntries.hasUnderWithExtensions(
                index, "../Data", listOf("txt")))
    }
    @Test
    fun existsWithExtensionsProbesExtensionlessNames() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Graphics/hero.PNG", 0, 23),
                entry("Data/notes.txt", 23, 7),
            ))!!
        assertEquals(
            true,
            RgssArchiveEntries.existsWithExtensions(
                index, "graphics/hero", listOf("jpg", ".png")))
        assertEquals(
            true,
            RgssArchiveEntries.existsWithExtensions(
                index, "Data/notes.txt", listOf("png")))
        assertEquals(
            false,
            RgssArchiveEntries.existsWithExtensions(
                index, "Graphics/villain", listOf("png", "../txt")))
        assertEquals(
            false,
            RgssArchiveEntries.existsWithExtensions(
                index, "Graphics", listOf("png")))
        assertNull(
            RgssArchiveEntries.existsWithExtensions(
                index, "../Graphics/hero", listOf("png")))
    }


    @Test
    fun countChildNamesCountsFilesAndSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/extra.rxdata", 0, 23),
                entry("Data/notes.txt", 23, 7),
                entry("readme.txt", 30, 5),
            ))!!
        assertEquals(2, RgssArchiveEntries.countChildNames(index, ""))
        assertEquals(
            2, RgssArchiveEntries.countChildNames(index, "DATA"))
        assertEquals(
            0,
            RgssArchiveEntries.countChildNames(index, "Missing"))
        assertNull(
            RgssArchiveEntries.countChildNames(index, "../Data"))
        assertEquals(true, RgssArchiveEntries.hasChildNames(index, ""))
        assertEquals(
            false,
            RgssArchiveEntries.hasChildNames(index, "Missing"))
        assertNull(RgssArchiveEntries.hasChildNames(index, "../Data"))
    }

    @Test
    fun totalChildFileSizeAndLargestChildFileUseDirectFilesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/extra.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("readme.txt", 130, 5),
            ))!!
        assertEquals(
            30L,
            RgssArchiveEntries.totalChildFileSize(index, "DATA"))
        assertEquals(
            5L, RgssArchiveEntries.totalChildFileSize(index, ""))
        assertEquals(
            0L,
            RgssArchiveEntries.totalChildFileSize(index, "Missing"))
        assertNull(
            RgssArchiveEntries.totalChildFileSize(index, "../Data"))
        assertEquals(
            "Data/big.rxdata",
            RgssArchiveEntries.largestChildFile(index, "data")?.path)
        assertNull(
            RgssArchiveEntries.largestChildFile(index, "Missing"))
        assertNull(
            RgssArchiveEntries.largestChildFile(index, "../Data"))
    }

    @Test
    fun childFileSizeWithExtensionsUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/extra.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            26L,
            RgssArchiveEntries.totalChildFileSizeWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt")))
        assertEquals(
            0L,
            RgssArchiveEntries.totalChildFileSizeWithExtensions(
                index, "Missing", listOf("rxdata")))
        assertNull(
            RgssArchiveEntries.totalChildFileSizeWithExtensions(
                index, "../Data", listOf("rxdata")))
        assertEquals(
            "Data/big.rxdata",
            RgssArchiveEntries.largestChildFileWithExtensions(
                index, "data", listOf("rxdata"))?.path)
        assertNull(
            RgssArchiveEntries.largestChildFileWithExtensions(
                index, "Data", listOf("png")))
        assertNull(
            RgssArchiveEntries.largestChildFileWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun smallestChildFileUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/tiny.rxdata", 0, 1),
                entry("Data/notes.txt", 1, 7),
                entry("Data/big.rxdata", 8, 23),
                entry("Data/small.RXDATA", 31, 3),
            ))!!
        assertEquals(
            "Data/small.RXDATA",
            RgssArchiveEntries.smallestChildFile(index, "data")?.path)
        assertNull(
            RgssArchiveEntries.smallestChildFile(index, "Missing"))
        assertNull(
            RgssArchiveEntries.smallestChildFile(index, "../Data"))
        assertEquals(
            "Data/small.RXDATA",
            RgssArchiveEntries.smallestChildFileWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))?.path)
        assertNull(
            RgssArchiveEntries.smallestChildFileWithExtensions(
                index, "Data", listOf("png")))
        assertNull(
            RgssArchiveEntries.smallestChildFileWithExtensions(
                index, "../Data", listOf("rxdata")))
    }
    @Test
    fun maxChildFileSizeUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            23L,
            RgssArchiveEntries.maxChildFileSize(index, "data"))
        assertEquals(
            0L,
            RgssArchiveEntries.maxChildFileSize(index, "Missing"))
        assertNull(
            RgssArchiveEntries.maxChildFileSize(index, "../Data"))
        assertEquals(
            23L,
            RgssArchiveEntries.maxChildFileSizeWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt")))
        assertEquals(
            0L,
            RgssArchiveEntries.maxChildFileSizeWithExtensions(
                index, "Data", listOf("png")))
        assertNull(
            RgssArchiveEntries.maxChildFileSizeWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun minChildFileSizeUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/tiny.rxdata", 0, 1),
                entry("Data/notes.txt", 1, 7),
                entry("Data/big.rxdata", 8, 23),
                entry("Data/small.RXDATA", 31, 3),
            ))!!
        assertEquals(
            3L,
            RgssArchiveEntries.minChildFileSize(index, "data"))
        assertEquals(
            0L,
            RgssArchiveEntries.minChildFileSize(index, "Missing"))
        assertNull(
            RgssArchiveEntries.minChildFileSize(index, "../Data"))
        assertEquals(
            3L,
            RgssArchiveEntries.minChildFileSizeWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt")))
        assertEquals(
            0L,
            RgssArchiveEntries.minChildFileSizeWithExtensions(
                index, "Data", listOf("png")))
        assertNull(
            RgssArchiveEntries.minChildFileSizeWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun averageChildFileSizeUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            11.0,
            RgssArchiveEntries.averageChildFileSize(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.averageChildFileSize(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.averageChildFileSize(index, "../Data"))
        assertEquals(
            13.0,
            RgssArchiveEntries.averageChildFileSizeWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.averageChildFileSizeWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.averageChildFileSizeWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun averageContentSizeUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            33.25,
            RgssArchiveEntries.averageContentSizeUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.averageContentSizeUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.averageContentSizeUnder(index, "../Data"))
        assertEquals(
            42.0,
            RgssArchiveEntries.averageContentSizeUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.averageContentSizeUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.averageContentSizeUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun medianChildFileSizeUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            7.0,
            RgssArchiveEntries.medianChildFileSize(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.medianChildFileSize(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.medianChildFileSize(index, "../Data"))
        assertEquals(
            13.0,
            RgssArchiveEntries.medianChildFileSizeWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.medianChildFileSizeWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.medianChildFileSizeWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun medianContentSizeUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            15.0,
            RgssArchiveEntries.medianContentSizeUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.medianContentSizeUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.medianContentSizeUnder(index, "../Data"))
        assertEquals(
            23.0,
            RgssArchiveEntries.medianContentSizeUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.medianContentSizeUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.medianContentSizeUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeRangeUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            20L,
            RgssArchiveEntries.childFileSizeRange(index, "data"))
        assertEquals(
            0L,
            RgssArchiveEntries.childFileSizeRange(index, "Missing"))
        assertNull(
            RgssArchiveEntries.childFileSizeRange(index, "../Data"))
        assertEquals(
            20L,
            RgssArchiveEntries.childFileSizeRangeWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt")))
        assertEquals(
            0L,
            RgssArchiveEntries.childFileSizeRangeWithExtensions(
                index, "Data", listOf("png")))
        assertNull(
            RgssArchiveEntries.childFileSizeRangeWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeRangeUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            97L,
            RgssArchiveEntries.contentSizeRangeUnder(index, "data"))
        assertEquals(
            0L,
            RgssArchiveEntries.contentSizeRangeUnder(
                index, "Missing"))
        assertNull(
            RgssArchiveEntries.contentSizeRangeUnder(index, "../Data"))
        assertEquals(
            97L,
            RgssArchiveEntries.contentSizeRangeUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt")))
        assertEquals(
            0L,
            RgssArchiveEntries.contentSizeRangeUnderWithExtensions(
                index, "Data", listOf("png")))
        assertNull(
            RgssArchiveEntries.contentSizeRangeUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeVarianceUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            74.66666666666667,
            RgssArchiveEntries.childFileSizeVariance(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeVariance(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeVariance(index, "../Data"))
        assertEquals(
            100.0,
            RgssArchiveEntries.childFileSizeVarianceWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeVarianceWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeVarianceWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeVarianceUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1541.1875,
            RgssArchiveEntries.contentSizeVarianceUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeVarianceUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeVarianceUnder(index, "../Data"))
        assertEquals(
            1748.6666666666667,
            RgssArchiveEntries.contentSizeVarianceUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeVarianceUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeVarianceUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeStdDevUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            8.640987597877148,
            RgssArchiveEntries.childFileSizeStdDev(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeStdDev(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeStdDev(index, "../Data"))
        assertEquals(
            10.0,
            RgssArchiveEntries.childFileSizeStdDevWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeStdDevWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeStdDevWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeStdDevUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            39.25796097608738,
            RgssArchiveEntries.contentSizeStdDevUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeStdDevUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeStdDevUnder(index, "../Data"))
        assertEquals(
            41.817061908587824,
            RgssArchiveEntries.contentSizeStdDevUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeStdDevUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeStdDevUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeMeanAbsDevUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            8.0,
            RgssArchiveEntries.childFileSizeMeanAbsDev(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeMeanAbsDev(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeMeanAbsDev(index, "../Data"))
        assertEquals(
            10.0,
            RgssArchiveEntries.childFileSizeMeanAbsDevWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeMeanAbsDevWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeMeanAbsDevWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeMeanAbsDevUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            33.375,
            RgssArchiveEntries.contentSizeMeanAbsDevUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeMeanAbsDevUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeMeanAbsDevUnder(index, "../Data"))
        assertEquals(
            38.666666666666664,
            RgssArchiveEntries.contentSizeMeanAbsDevUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeMeanAbsDevUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeMeanAbsDevUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeCoeffVarUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.7855443270797408,
            RgssArchiveEntries.childFileSizeCoeffVar(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeCoeffVar(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeCoeffVar(index, "../Data"))
        assertEquals(
            0.7692307692307693,
            RgssArchiveEntries.childFileSizeCoeffVarWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeCoeffVarWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeCoeffVarWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeCoeffVarUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.180690555671801,
            RgssArchiveEntries.contentSizeCoeffVarUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeCoeffVarUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeCoeffVarUnder(index, "../Data"))
        assertEquals(
            0.9956443311568529,
            RgssArchiveEntries.contentSizeCoeffVarUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeCoeffVarUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeCoeffVarUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeSkewnessUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.5951700641394972,
            RgssArchiveEntries.childFileSizeSkewness(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeSkewness(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeSkewness(index, "../Data"))
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeSkewnessWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeSkewnessWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeSkewnessWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeSkewnessUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.0353194714612897,
            RgssArchiveEntries.contentSizeSkewnessUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeSkewnessUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeSkewnessUnder(index, "../Data"))
        assertEquals(
            0.5877405489186898,
            RgssArchiveEntries.contentSizeSkewnessUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeSkewnessUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeSkewnessUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeKurtosisUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            -1.5,
            RgssArchiveEntries.childFileSizeKurtosis(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeKurtosis(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeKurtosis(index, "../Data"))
        assertEquals(
            -2.0,
            RgssArchiveEntries.childFileSizeKurtosisWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeKurtosisWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeKurtosisWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeKurtosisUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            -0.7712722455662693,
            RgssArchiveEntries.contentSizeKurtosisUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeKurtosisUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeKurtosisUnder(index, "../Data"))
        assertEquals(
            -1.5,
            RgssArchiveEntries.contentSizeKurtosisUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeKurtosisUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeKurtosisUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeIqrUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            10.0,
            RgssArchiveEntries.childFileSizeIqr(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeIqr(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeIqr(index, "../Data"))
        assertEquals(
            10.0,
            RgssArchiveEntries.childFileSizeIqrWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeIqrWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeIqrWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeIqrUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            36.25,
            RgssArchiveEntries.contentSizeIqrUnder(index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeIqrUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeIqrUnder(index, "../Data"))
        assertEquals(
            48.5,
            RgssArchiveEntries.contentSizeIqrUnderWithExtensions(
                index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeIqrUnderWithExtensions(
                index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeIqrUnderWithExtensions(
                index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeMedianAbsDevUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            4.0,
            RgssArchiveEntries.childFileSizeMedianAbsDev(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeMedianAbsDev(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeMedianAbsDev(
                index, "../Data"))
        assertEquals(
            10.0,
            RgssArchiveEntries
                .childFileSizeMedianAbsDevWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeMedianAbsDevWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeMedianAbsDevWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeMedianAbsDevUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            10.0,
            RgssArchiveEntries.contentSizeMedianAbsDevUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeMedianAbsDevUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeMedianAbsDevUnder(
                index, "../Data"))
        assertEquals(
            20.0,
            RgssArchiveEntries
                .contentSizeMedianAbsDevUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeMedianAbsDevUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeMedianAbsDevUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeGiniUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.404,
            RgssArchiveEntries.childFileSizeGini(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeGini(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeGini(
                index, "../Data"))
        assertEquals(
            0.385,
            RgssArchiveEntries
                .childFileSizeGiniWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeGiniWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeGiniWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeGiniUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.577,
            RgssArchiveEntries.contentSizeGiniUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeGiniUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeGiniUnder(
                index, "../Data"))
        assertEquals(
            0.513,
            RgssArchiveEntries
                .contentSizeGiniUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeGiniUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeGiniUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeHerfindahlUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.539,
            RgssArchiveEntries.childFileSizeHerfindahl(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeHerfindahl(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeHerfindahl(
                index, "../Data"))
        assertEquals(
            0.796,
            RgssArchiveEntries
                .childFileSizeHerfindahlWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeHerfindahlWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeHerfindahlWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeHerfindahlUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.599,
            RgssArchiveEntries.contentSizeHerfindahlUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeHerfindahlUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeHerfindahlUnder(
                index, "../Data"))
        assertEquals(
            0.664,
            RgssArchiveEntries
                .contentSizeHerfindahlUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeHerfindahlUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeHerfindahlUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeEntropyUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.152,
            RgssArchiveEntries.childFileSizeEntropy(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeEntropy(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeEntropy(
                index, "../Data"))
        assertEquals(
            0.516,
            RgssArchiveEntries
                .childFileSizeEntropyWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeEntropyWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeEntropyWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeEntropyUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.094,
            RgssArchiveEntries.contentSizeEntropyUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeEntropyUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeEntropyUnder(
                index, "../Data"))
        assertEquals(
            0.841,
            RgssArchiveEntries
                .contentSizeEntropyUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeEntropyUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeEntropyUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeTopShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeTopShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeTopShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeTopShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeTopShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeTopShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeTopShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeTopShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeTopShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeTopShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeTopShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeTopShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeTopShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeTopShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeTopTwoShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeTopTwoShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeTopTwoShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeTopTwoShare(
                index, "../Data"))
        assertEquals(
            1.0,
            RgssArchiveEntries
                .childFileSizeTopTwoShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeTopTwoShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeTopTwoShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeTopTwoShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.925,
            RgssArchiveEntries.contentSizeTopTwoShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeTopTwoShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeTopTwoShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeTopTwoShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeTopTwoShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeTopTwoShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBottomShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBottomShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBottomShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBottomShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBottomShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBottomShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBottomShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBottomShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBottomShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBottomShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBottomShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBottomShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBottomShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBottomShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBottomTwoShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBottomTwoShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBottomTwoShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBottomTwoShare(
                index, "../Data"))
        assertEquals(
            1.0,
            RgssArchiveEntries
                .childFileSizeBottomTwoShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBottomTwoShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBottomTwoShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBottomTwoShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.075,
            RgssArchiveEntries.contentSizeBottomTwoShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBottomTwoShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBottomTwoShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBottomTwoShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBottomTwoShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBottomTwoShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeTopThreeShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.0,
            RgssArchiveEntries.childFileSizeTopThreeShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeTopThreeShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeTopThreeShare(
                index, "../Data"))
        assertEquals(
            1.0,
            RgssArchiveEntries
                .childFileSizeTopThreeShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeTopThreeShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeTopThreeShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeTopThreeShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeTopThreeShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeTopThreeShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeTopThreeShareUnder(
                index, "../Data"))
        assertEquals(
            1.0,
            RgssArchiveEntries
                .contentSizeTopThreeShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeTopThreeShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeTopThreeShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBottomThreeShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.0,
            RgssArchiveEntries.childFileSizeBottomThreeShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBottomThreeShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBottomThreeShare(
                index, "../Data"))
        assertEquals(
            1.0,
            RgssArchiveEntries
                .childFileSizeBottomThreeShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBottomThreeShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBottomThreeShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBottomThreeShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBottomThreeShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBottomThreeShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBottomThreeShareUnder(
                index, "../Data"))
        assertEquals(
            1.0,
            RgssArchiveEntries
                .contentSizeBottomThreeShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBottomThreeShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBottomThreeShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeRangeShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.606,
            RgssArchiveEntries.childFileSizeRangeShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeRangeShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeRangeShare(
                index, "../Data"))
        assertEquals(
            0.769,
            RgssArchiveEntries
                .childFileSizeRangeShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeRangeShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeRangeShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeRangeShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.729,
            RgssArchiveEntries.contentSizeRangeShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeRangeShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeRangeShareUnder(
                index, "../Data"))
        assertEquals(
            0.770,
            RgssArchiveEntries
                .contentSizeRangeShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeRangeShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeRangeShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveMeanShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveMeanShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveMeanShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveMeanShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveMeanShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveMeanShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveMeanShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveMeanShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveMeanShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveMeanShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveMeanShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveMeanShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveMeanShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveMeanShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowMeanShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowMeanShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowMeanShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowMeanShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowMeanShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowMeanShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowMeanShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowMeanShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowMeanShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowMeanShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowMeanShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowMeanShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowMeanShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowMeanShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveMedianShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveMedianShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveMedianShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveMedianShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveMedianShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveMedianShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveMedianShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveMedianShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.925,
            RgssArchiveEntries.contentSizeAboveMedianShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveMedianShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveMedianShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveMedianShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveMedianShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveMedianShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowMedianShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowMedianShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowMedianShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowMedianShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowMedianShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowMedianShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowMedianShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowMedianShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.075,
            RgssArchiveEntries.contentSizeBelowMedianShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowMedianShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowMedianShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowMedianShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowMedianShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowMedianShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveMeanShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveMeanShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveMeanShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveMeanShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveMeanShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveMeanShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveMeanShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveMeanShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveMeanShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveMeanShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveMeanShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveMeanShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveMeanShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveMeanShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowMeanShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowMeanShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowMeanShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowMeanShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowMeanShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowMeanShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowMeanShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowMeanShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowMeanShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowMeanShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowMeanShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowMeanShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowMeanShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowMeanShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveMedianShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveMedianShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveMedianShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveMedianShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveMedianShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveMedianShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveMedianShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveMedianShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.925,
            RgssArchiveEntries.contentSizeAtOrAboveMedianShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveMedianShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveMedianShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveMedianShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveMedianShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveMedianShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowMedianShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowMedianShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowMedianShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowMedianShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowMedianShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowMedianShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowMedianShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowMedianShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.075,
            RgssArchiveEntries.contentSizeAtOrBelowMedianShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowMedianShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowMedianShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowMedianShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowMedianShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowMedianShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtMeanShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtMeanShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtMeanShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtMeanShare(
                index, "../Data"))
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtMeanShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtMeanShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtMeanShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtMeanShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtMeanShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtMeanShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtMeanShareUnder(
                index, "../Data"))
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtMeanShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtMeanShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtMeanShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtMedianShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.212,
            RgssArchiveEntries.childFileSizeAtMedianShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtMedianShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtMedianShare(
                index, "../Data"))
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtMedianShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtMedianShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtMedianShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtMedianShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtMedianShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtMedianShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtMedianShareUnder(
                index, "../Data"))
        assertEquals(
            0.183,
            RgssArchiveEntries
                .contentSizeAtMedianShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtMedianShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtMedianShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtMeanShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtMeanShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtMeanShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtMeanShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtMeanShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtMeanShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtMeanShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtMeanShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtMeanShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtMeanShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtMeanShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtMeanShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtMeanShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtMeanShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtMedianShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.788,
            RgssArchiveEntries.childFileSizeNotAtMedianShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtMedianShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtMedianShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtMedianShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtMedianShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtMedianShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtMedianShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtMedianShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtMedianShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtMedianShareUnder(
                index, "../Data"))
        assertEquals(
            0.817,
            RgssArchiveEntries
                .contentSizeNotAtMedianShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtMedianShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtMedianShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveFirstQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveFirstQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveFirstQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveFirstQuartileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveFirstQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveFirstQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveFirstQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveFirstQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveFirstQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveFirstQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveFirstQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveFirstQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveFirstQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveFirstQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowFirstQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowFirstQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowFirstQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowFirstQuartileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowFirstQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowFirstQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowFirstQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowFirstQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowFirstQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowFirstQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowFirstQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowFirstQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowFirstQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowFirstQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveThirdQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveThirdQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveThirdQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveThirdQuartileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveThirdQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveThirdQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveThirdQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveThirdQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveThirdQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveThirdQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveThirdQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveThirdQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveThirdQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveThirdQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowThirdQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowThirdQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowThirdQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowThirdQuartileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowThirdQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowThirdQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowThirdQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowThirdQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowThirdQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowThirdQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowThirdQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowThirdQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowThirdQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowThirdQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveFirstQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveFirstQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveFirstQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveFirstQuartileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveFirstQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveFirstQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveFirstQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveFirstQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveFirstQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveFirstQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveFirstQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveFirstQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveFirstQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveFirstQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowFirstQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowFirstQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowFirstQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowFirstQuartileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowFirstQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowFirstQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowFirstQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowFirstQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowFirstQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowFirstQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowFirstQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowFirstQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowFirstQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowFirstQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveThirdQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveThirdQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveThirdQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveThirdQuartileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveThirdQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveThirdQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveThirdQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveThirdQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveThirdQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveThirdQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveThirdQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveThirdQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveThirdQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveThirdQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowThirdQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowThirdQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowThirdQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowThirdQuartileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowThirdQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowThirdQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowThirdQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowThirdQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowThirdQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowThirdQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowThirdQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowThirdQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowThirdQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowThirdQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtFirstQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtFirstQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtFirstQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtFirstQuartileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtFirstQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtFirstQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtFirstQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtFirstQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtFirstQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtFirstQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtFirstQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtFirstQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtFirstQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtFirstQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtThirdQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtThirdQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtThirdQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtThirdQuartileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtThirdQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtThirdQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtThirdQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtThirdQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtThirdQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtThirdQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtThirdQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtThirdQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtThirdQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtThirdQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }
    @Test
    fun childFileSizeNotAtFirstQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtFirstQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtFirstQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtFirstQuartileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtFirstQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtFirstQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtFirstQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtFirstQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtFirstQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtFirstQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtFirstQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtFirstQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtFirstQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtFirstQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtThirdQuartileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtThirdQuartileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtThirdQuartileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtThirdQuartileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtThirdQuartileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtThirdQuartileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtThirdQuartileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtThirdQuartileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtThirdQuartileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtThirdQuartileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtThirdQuartileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtThirdQuartileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtThirdQuartileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtThirdQuartileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }
    @Test
    fun childFileSizeAboveTenthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveTenthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveTenthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveTenthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveTenthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveTenthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveTenthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveTenthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveTenthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveTenthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveTenthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveTenthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveTenthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveTenthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowTenthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowTenthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowTenthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowTenthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowTenthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowTenthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowTenthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowTenthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowTenthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowTenthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowTenthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowTenthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowTenthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowTenthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetiethPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetiethPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetiethPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetiethPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetiethPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetiethPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetiethPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetiethPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetiethPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetiethPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetiethPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetiethPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetiethPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetiethPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetiethPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetiethPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetiethPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetiethPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetiethPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetiethPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetiethPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetiethPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetiethPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetiethPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetiethPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetiethPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetiethPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetiethPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveTenthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveTenthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveTenthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveTenthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveTenthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveTenthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveTenthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveTenthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveTenthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveTenthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveTenthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveTenthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveTenthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveTenthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowTenthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowTenthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowTenthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowTenthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowTenthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowTenthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowTenthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowTenthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowTenthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowTenthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowTenthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowTenthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowTenthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowTenthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetiethPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetiethPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetiethPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetiethPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetiethPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetiethPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetiethPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetiethPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetiethPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetiethPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetiethPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetiethPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetiethPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetiethPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetiethPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetiethPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetiethPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetiethPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetiethPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetiethPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetiethPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetiethPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetiethPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetiethPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetiethPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetiethPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetiethPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetiethPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtTenthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtTenthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtTenthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtTenthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtTenthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtTenthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtTenthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtTenthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtTenthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtTenthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtTenthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtTenthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtTenthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtTenthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetiethPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetiethPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetiethPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetiethPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetiethPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetiethPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetiethPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetiethPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetiethPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetiethPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetiethPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetiethPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetiethPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetiethPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }
    @Test
    fun childFileSizeNotAtTenthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtTenthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtTenthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtTenthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtTenthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtTenthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtTenthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtTenthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtTenthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtTenthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtTenthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtTenthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtTenthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtTenthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetiethPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetiethPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetiethPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetiethPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetiethPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetiethPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetiethPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetiethPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetiethPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetiethPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetiethPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetiethPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetiethPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetiethPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetyFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetyFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetyFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetyFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetyFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetyFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetyFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetyFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetyFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetyFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetyFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetyFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetyFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetyFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetyFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetyFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetyFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetyFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetyFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetyFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetyFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetyFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetyFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetyFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetyFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetyFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetyFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetyFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetyFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetyFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetyFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetyFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetyFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetyFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetyFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetyFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetyFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetyFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetyFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetyFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetyFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetyFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetyFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetyFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetyFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetyFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetyFifthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetyFifthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetyFifthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetyFifthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFifthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFifthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFifthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetyFifthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetyFifthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetyFifthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetyFifthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetyFifthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetyFifthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetyFifthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveSecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveSecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveSecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveSecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveSecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveSecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveSecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveSecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveSecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveSecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveSecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveSecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveSecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveSecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowSecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowSecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowSecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowSecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowSecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowSecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowSecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowSecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowSecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowSecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowSecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowSecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowSecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowSecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetyEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetyEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetyEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetyEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetyEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetyEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetyEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetyEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetyEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetyEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetyEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetyEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetyEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetyEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetyEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetyEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetyEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetyEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetyEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetyEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetyEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetyEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetyEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetyEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetyEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetyEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetyEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetyEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveSecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveSecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveSecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveSecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveSecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveSecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveSecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveSecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveSecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveSecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveSecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveSecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveSecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveSecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowSecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowSecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowSecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowSecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowSecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowSecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowSecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowSecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowSecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowSecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowSecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowSecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowSecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowSecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetyEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetyEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetyEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetyEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetyEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetyEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtSecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtSecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtSecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtSecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtSecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtSecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtSecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtSecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtSecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtSecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtSecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtSecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtSecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtSecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetyEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetyEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetyEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetyEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetyEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetyEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetyEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetyEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetyEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetyEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetyEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetyEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetyEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetyEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtSecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtSecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtSecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtSecondPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtSecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtSecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtSecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtSecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtSecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtSecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtSecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtSecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtSecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtSecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetyEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetyEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetyEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetyEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetyEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetyEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetyEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetyEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetyEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetyEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetyEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetyEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetySeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetySeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetySeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetySeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetySeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetySeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetySeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetySeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetySeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetySeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetySeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetySeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetySeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetySeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetySeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetySeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetySeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetySeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetySeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetySeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetySeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetySeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetySeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetySeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetySeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetySeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetySeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetySeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetySeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetySeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetySeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetySeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetySeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetySeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetySeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetySeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetySeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetySeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetySeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetySeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetySeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetySeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetySeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetySeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetySeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetySeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetySeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetySeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetySeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetySeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetySeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetySeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetySeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetySeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetySeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetySeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetySeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetySeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetySeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetySeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetySeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetySeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetySeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetySeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetySeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetySeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetySixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetySixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetySixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetySixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetySixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetySixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetySixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetySixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetySixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetySixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetySixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetySixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetySixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetySixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetySixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetySixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetySixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetySixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetySixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetySixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetySixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetySixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetySixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetySixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetySixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetySixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetySixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetySixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetySixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetySixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetySixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetySixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetySixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetySixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetySixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetySixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetySixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetySixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetySixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetySixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetySixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetySixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetySixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetySixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetySixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetySixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetySixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetySixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetySixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetySixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetySixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetySixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetySixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetySixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetySixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetySixthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetySixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetySixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetySixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetySixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetySixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetySixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetySixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetySixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetySixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetySixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveSixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveSixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveSixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveSixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveSixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveSixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveSixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveSixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveSixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveSixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveSixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveSixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveSixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveSixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowSixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowSixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowSixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowSixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowSixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowSixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowSixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowSixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowSixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowSixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowSixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowSixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowSixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowSixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetyFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetyFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetyFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetyFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetyFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetyFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetyFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetyFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetyFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetyFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetyFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetyFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetyFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetyFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetyFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetyFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetyFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetyFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetyFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetyFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetyFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetyFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetyFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetyFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetyFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetyFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetyFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetyFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveSixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveSixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveSixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveSixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveSixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveSixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveSixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveSixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveSixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveSixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveSixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveSixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveSixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveSixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowSixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowSixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowSixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowSixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowSixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowSixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowSixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowSixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowSixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowSixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowSixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowSixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowSixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowSixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetyFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetyFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetyFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetyFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtSixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtSixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtSixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtSixthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtSixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtSixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtSixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtSixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtSixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtSixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtSixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtSixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtSixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtSixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetyFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetyFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetyFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetyFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetyFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetyFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetyFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetyFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetyFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetyFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetyFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetyFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetyFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetyFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtSixthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtSixthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtSixthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtSixthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtSixthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtSixthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtSixthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtSixthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtSixthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtSixthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtSixthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtSixthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtSixthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtSixthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetyFourthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetyFourthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetyFourthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetyFourthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFourthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFourthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFourthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetyFourthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetyFourthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetyFourthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetyFourthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetyFourthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetyFourthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetyFourthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveSeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveSeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveSeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveSeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveSeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveSeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveSeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveSeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveSeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveSeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveSeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveSeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveSeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveSeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowSeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowSeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowSeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowSeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowSeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowSeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowSeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowSeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowSeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowSeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowSeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowSeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowSeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowSeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetyThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetyThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetyThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetyThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetyThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetyThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetyThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetyThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetyThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetyThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetyThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetyThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetyThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetyThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetyThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetyThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetyThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetyThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetyThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetyThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetyThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetyThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetyThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetyThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetyThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetyThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetyThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetyThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveSeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveSeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveSeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveSeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveSeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveSeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveSeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveSeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveSeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveSeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveSeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveSeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveSeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveSeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowSeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowSeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowSeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowSeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowSeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowSeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowSeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowSeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowSeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowSeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowSeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowSeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowSeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowSeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetyThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetyThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetyThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetyThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetyThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetyThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtSeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtSeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtSeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtSeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtSeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtSeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtSeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtSeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtSeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtSeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtSeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtSeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtSeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtSeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetyThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetyThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetyThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetyThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetyThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetyThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetyThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetyThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetyThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetyThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetyThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetyThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetyThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetyThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtSeventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtSeventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtSeventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtSeventhPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtSeventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtSeventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtSeventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtSeventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtSeventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtSeventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtSeventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtSeventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtSeventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtSeventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetyThirdPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetyThirdPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetyThirdPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetyThirdPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyThirdPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyThirdPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetyThirdPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetyThirdPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetyThirdPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetyThirdPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetyThirdPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetyThirdPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetyThirdPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetyThirdPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetySecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetySecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetySecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetySecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetySecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetySecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetySecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetySecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetySecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetySecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetySecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetySecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetySecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetySecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetySecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetySecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetySecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetySecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetySecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetySecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetySecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetySecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetySecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetySecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetySecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetySecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetySecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetySecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetySecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetySecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetySecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetySecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetySecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetySecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetySecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetySecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetySecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetySecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetySecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetySecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetySecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetySecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetySecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetySecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetySecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetySecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetySecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetySecondPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetySecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetySecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetySecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetySecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetySecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetySecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetySecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetySecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetySecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetySecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtEighthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtEighthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtEighthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtEighthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtEighthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtEighthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtEighthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtEighthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtEighthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtEighthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtEighthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtEighthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtEighthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtEighthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetySecondPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetySecondPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetySecondPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetySecondPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetySecondPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetySecondPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetySecondPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetySecondPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetySecondPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetySecondPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetySecondPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetySecondPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetySecondPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetySecondPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }


    @Test
    fun childFileSizeAboveNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveNinetyFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveNinetyFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveNinetyFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveNinetyFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveNinetyFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveNinetyFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveNinetyFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveNinetyFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveNinetyFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveNinetyFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveNinetyFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveNinetyFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveNinetyFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveNinetyFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowNinetyFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowNinetyFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowNinetyFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowNinetyFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowNinetyFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowNinetyFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowNinetyFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowNinetyFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowNinetyFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowNinetyFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowNinetyFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowNinetyFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowNinetyFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowNinetyFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveNinetyFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveNinetyFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveNinetyFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveNinetyFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveNinetyFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveNinetyFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowNinetyFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowNinetyFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowNinetyFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowNinetyFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowNinetyFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowNinetyFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtNinetyFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtNinetyFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtNinetyFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtNinetyFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtNinetyFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtNinetyFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtNinetyFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtNinetyFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtNinetyFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtNinetyFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtNinetyFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtNinetyFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtNinetyFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtNinetyFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtNinetyFirstPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtNinetyFirstPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtNinetyFirstPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtNinetyFirstPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFirstPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFirstPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtNinetyFirstPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtNinetyFirstPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtNinetyFirstPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtNinetyFirstPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtNinetyFirstPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtNinetyFirstPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtNinetyFirstPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtNinetyFirstPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveEleventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAboveEleventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveEleventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveEleventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveEleventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveEleventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveEleventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveEleventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAboveEleventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveEleventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveEleventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAboveEleventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveEleventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveEleventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowEleventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeBelowEleventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowEleventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowEleventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowEleventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowEleventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowEleventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowEleventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeBelowEleventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowEleventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowEleventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeBelowEleventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowEleventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowEleventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAboveEightyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAboveEightyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAboveEightyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAboveEightyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAboveEightyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAboveEightyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAboveEightyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAboveEightyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAboveEightyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAboveEightyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAboveEightyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAboveEightyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAboveEightyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAboveEightyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeBelowEightyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeBelowEightyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeBelowEightyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeBelowEightyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeBelowEightyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeBelowEightyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeBelowEightyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeBelowEightyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeBelowEightyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeBelowEightyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeBelowEightyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeBelowEightyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeBelowEightyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeBelowEightyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveEleventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.909,
            RgssArchiveEntries.childFileSizeAtOrAboveEleventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveEleventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveEleventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveEleventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveEleventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveEleventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveEleventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.977,
            RgssArchiveEntries.contentSizeAtOrAboveEleventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveEleventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveEleventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.976,
            RgssArchiveEntries
                .contentSizeAtOrAboveEleventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveEleventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveEleventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowEleventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.091,
            RgssArchiveEntries.childFileSizeAtOrBelowEleventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowEleventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowEleventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowEleventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowEleventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowEleventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowEleventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.023,
            RgssArchiveEntries.contentSizeAtOrBelowEleventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowEleventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowEleventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.024,
            RgssArchiveEntries
                .contentSizeAtOrBelowEleventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowEleventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowEleventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrAboveEightyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.697,
            RgssArchiveEntries.childFileSizeAtOrAboveEightyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrAboveEightyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrAboveEightyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.885,
            RgssArchiveEntries
                .childFileSizeAtOrAboveEightyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrAboveEightyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrAboveEightyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrAboveEightyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.752,
            RgssArchiveEntries.contentSizeAtOrAboveEightyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrAboveEightyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrAboveEightyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.794,
            RgssArchiveEntries
                .contentSizeAtOrAboveEightyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrAboveEightyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrAboveEightyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtOrBelowEightyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.303,
            RgssArchiveEntries.childFileSizeAtOrBelowEightyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtOrBelowEightyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtOrBelowEightyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.115,
            RgssArchiveEntries
                .childFileSizeAtOrBelowEightyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtOrBelowEightyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtOrBelowEightyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtOrBelowEightyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.248,
            RgssArchiveEntries.contentSizeAtOrBelowEightyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtOrBelowEightyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtOrBelowEightyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.206,
            RgssArchiveEntries
                .contentSizeAtOrBelowEightyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtOrBelowEightyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtOrBelowEightyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtEleventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtEleventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtEleventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtEleventhPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtEleventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtEleventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtEleventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtEleventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtEleventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtEleventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtEleventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtEleventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtEleventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtEleventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeAtEightyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.childFileSizeAtEightyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeAtEightyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeAtEightyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .childFileSizeAtEightyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeAtEightyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeAtEightyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeAtEightyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            0.000,
            RgssArchiveEntries.contentSizeAtEightyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeAtEightyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeAtEightyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            0.000,
            RgssArchiveEntries
                .contentSizeAtEightyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeAtEightyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeAtEightyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtEleventhPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtEleventhPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtEleventhPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtEleventhPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtEleventhPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtEleventhPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtEleventhPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtEleventhPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtEleventhPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtEleventhPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtEleventhPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtEleventhPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtEleventhPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtEleventhPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun childFileSizeNotAtEightyNinthPercentileShareUsesDirectMatchesOnly() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.childFileSizeNotAtEightyNinthPercentileShare(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.childFileSizeNotAtEightyNinthPercentileShare(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.childFileSizeNotAtEightyNinthPercentileShare(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .childFileSizeNotAtEightyNinthPercentileShareWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .childFileSizeNotAtEightyNinthPercentileShareWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .childFileSizeNotAtEightyNinthPercentileShareWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }

    @Test
    fun contentSizeNotAtEightyNinthPercentileShareUnderIncludesSubdirectories() {
        val index = RgssArchiveEntries.index(
            listOf(
                entry("Data/Sub/huge.rxdata", 0, 100),
                entry("Data/notes.txt", 100, 7),
                entry("Data/big.rxdata", 107, 23),
                entry("Data/small.RXDATA", 130, 3),
            ))!!
        assertEquals(
            1.000,
            RgssArchiveEntries.contentSizeNotAtEightyNinthPercentileShareUnder(
                index, "data")!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries.contentSizeNotAtEightyNinthPercentileShareUnder(
                index, "Missing")!!,
            0.001)
        assertNull(
            RgssArchiveEntries.contentSizeNotAtEightyNinthPercentileShareUnder(
                index, "../Data"))
        assertEquals(
            1.000,
            RgssArchiveEntries
                .contentSizeNotAtEightyNinthPercentileShareUnderWithExtensions(
                    index, "DATA", listOf(".rxdata", "../txt"))!!,
            0.001)
        assertEquals(
            0.0,
            RgssArchiveEntries
                .contentSizeNotAtEightyNinthPercentileShareUnderWithExtensions(
                    index, "Data", listOf("png"))!!,
            0.001)
        assertNull(
            RgssArchiveEntries
                .contentSizeNotAtEightyNinthPercentileShareUnderWithExtensions(
                    index, "../Data", listOf("rxdata")))
    }
}
