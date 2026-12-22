package com.hippo.ehviewer.enhancements.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSyncMetadataParserTest {

    @Test
    fun parseEhDirName_extractsGidAndTitle() {
        val parsed = FolderSyncMetadataParser.parseEhDirName("2945123-[Artist] Sample Manga (Ch. 1)")
        assertNotNull(parsed)
        assertEquals(2945123L, parsed!!.gid)
        assertEquals("[Artist] Sample Manga (Ch. 1)", parsed.title)
    }

    @Test
    fun parseEhDirName_rejectsInvalidNames() {
        assertNull(FolderSyncMetadataParser.parseEhDirName(null))
        assertNull(FolderSyncMetadataParser.parseEhDirName(""))
        assertNull(FolderSyncMetadataParser.parseEhDirName("NoLeadingDigits"))
        assertNull(FolderSyncMetadataParser.parseEhDirName("0-ZeroGid"))
        assertNull(FolderSyncMetadataParser.parseEhDirName("12345-"))
    }

    @Test
    fun parseMihonDetailsJson_extractsStandardFields() {
        val json = """
            {
              "title": "KomaFlow Chronicles",
              "author": "Author Name",
              "artist": "Artist Name",
              "description": "A local Mihon-compatible manga.",
              "genre": ["Action", "Comedy", ""]
            }
        """.trimIndent()

        val details = FolderSyncMetadataParser.parseMihonDetailsJson(json)
        assertNotNull(details)
        assertEquals("KomaFlow Chronicles", details!!.title)
        assertEquals("Artist Name", details.displayCreator)
        assertEquals(listOf("Action", "Comedy"), details.genres)
    }

    @Test
    fun parseMihonDetailsJson_handlesMalformedAndEmptyJson() {
        assertNull(FolderSyncMetadataParser.parseMihonDetailsJson("{not valid json"))
        assertNull(FolderSyncMetadataParser.parseMihonDetailsJson("{}"))
        assertNull(FolderSyncMetadataParser.parseMihonDetailsJson("   "))
    }

    @Test
    fun deterministicLocalGid_isStableUniqueAndInSafeLocalRange() {
        val gidA1 = FolderSyncMetadataParser.deterministicLocalGid("local-dir:file:%2Fsdcard%2FManga%2FA")
        val gidA2 = FolderSyncMetadataParser.deterministicLocalGid("local-dir:file:%2Fsdcard%2FManga%2FA")
        val gidB = FolderSyncMetadataParser.deterministicLocalGid("local-dir:file:%2Fsdcard%2FManga%2FB")

        assertEquals(gidA1, gidA2)
        assertNotEquals(gidA1, gidB)
        assertTrue(FolderSyncMetadataParser.isLocalGid(gidA1))
        assertTrue(FolderSyncMetadataParser.isLocalGid(gidB))
        assertFalse(FolderSyncMetadataParser.isLocalGid(2945123L))
    }

    @Test
    fun encodeAndDecodeSyncUri_roundTripsDirectFileAndSafChildren() {
        val fileUri = FolderSyncMetadataParser.encodeFileSyncUri(
            isArchive = false,
            absolutePath = "/storage/emulated/0/KomaFlow/My Manga [Vol.1]"
        )
        assertTrue(FolderSyncMetadataParser.isSyncedLocalDir(fileUri))
        assertFalse(FolderSyncMetadataParser.isSyncedLocalArchive(fileUri))
        val decodedFile = FolderSyncMetadataParser.decodeSyncUri(fileUri)
        assertEquals(
            FolderSyncMetadataParser.DecodedSyncUri.DirectFile("/storage/emulated/0/KomaFlow/My Manga [Vol.1]"),
            decodedFile
        )

        val safUri = FolderSyncMetadataParser.encodeSafSyncUri(
            isArchive = true,
            rootTreeUri = "content://com.android.externalstorage.documents/tree/primary%3AManga",
            relativeSegments = listOf("Series A", "Chapter 01 (HD).cbz")
        )
        assertTrue(FolderSyncMetadataParser.isSyncedLocalArchive(safUri))
        val decodedSaf = FolderSyncMetadataParser.decodeSyncUri(safUri)
        assertEquals(
            FolderSyncMetadataParser.DecodedSyncUri.SafTreeChild(
                rootTreeUri = "content://com.android.externalstorage.documents/tree/primary%3AManga",
                relativeSegments = listOf("Series A", "Chapter 01 (HD).cbz")
            ),
            decodedSaf
        )
    }

    @Test
    fun pickCoverFilename_prefersMihonCoverOverRegularPages() {
        val names = listOf("001.jpg", "002.jpg", "cover.jpg", "details.json")
        assertEquals("cover.jpg", FolderSyncMetadataParser.pickCoverFilename(names))

        val withoutCover = listOf("details.json", "page_01.webp", "page_02.png")
        assertEquals("page_01.webp", FolderSyncMetadataParser.pickCoverFilename(withoutCover))

        val noImages = listOf("details.json", ".nomedia")
        assertNull(FolderSyncMetadataParser.pickCoverFilename(noImages))
    }

    @Test
    fun fileExtensionFilters_recognizeImagesAndArchivesOnly() {
        assertTrue(FolderSyncMetadataParser.isImageFilename("001.JPG"))
        assertTrue(FolderSyncMetadataParser.isImageFilename("anim.gif"))
        assertTrue(FolderSyncMetadataParser.isImageFilename("page.webp"))
        assertFalse(FolderSyncMetadataParser.isImageFilename(".thumb"))
        assertFalse(FolderSyncMetadataParser.isImageFilename("details.json"))

        assertTrue(FolderSyncMetadataParser.isArchiveFilename("Vol01.cbz"))
        assertTrue(FolderSyncMetadataParser.isArchiveFilename("bundle.ZIP"))
        assertTrue(FolderSyncMetadataParser.isArchiveFilename("comic.cbr"))
        assertFalse(FolderSyncMetadataParser.isArchiveFilename("001.jpg"))
        assertEquals("Vol01", FolderSyncMetadataParser.stripArchiveExtension("Vol01.cbz"))
    }
}
