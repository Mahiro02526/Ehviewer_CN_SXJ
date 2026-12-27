package com.hippo.ehviewer.enhancements.source.nhentai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NhentaiLibraryStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleDetail(id: Long = 512345L, title: String = "Sample Manga", pages: Int = 24): NhentaiGalleryDetail {
        val pageSpecs = (1..pages).map { NhentaiPageSpec(it, "jpg") }
        return NhentaiGalleryDetail(
            id = id,
            mediaId = "2987654",
            titlePretty = title,
            titleEnglish = title,
            titleJapanese = "",
            coverUrl = "https://t3.nhentai.net/galleries/2987654/cover.jpg",
            thumbUrl = "https://t3.nhentai.net/galleries/2987654/thumb.jpg",
            pages = pageSpecs,
            tags = emptyList(),
            numFavorites = 100,
            uploadDateEpochSec = 1700000000L,
            languageCode = "EN"
        )
    }

    @Test
    fun favorites_togglePersistsAcrossReload() {
        val file = File(tempFolder.root, "nh_lib.json")
        val store = NhentaiLibraryStore(file)
        val detail = sampleDetail(177013L, "Test Favorite")

        assertFalse(store.isFavorite(177013L))
        assertTrue(store.toggleFavorite(detail, nowMs = 1000L))
        assertTrue(store.isFavorite(177013L))

        // Reload from disk
        val reloaded = NhentaiLibraryStore(file)
        assertTrue(reloaded.isFavorite(177013L))
        assertEquals(1, reloaded.getFavorites().size)
        assertEquals("Test Favorite", reloaded.getFavorites()[0].title)

        // Toggle off
        assertFalse(reloaded.toggleFavorite(detail, nowMs = 2000L))
        assertFalse(NhentaiLibraryStore(file).isFavorite(177013L))
    }

    @Test
    fun history_recordsUpdatesOrdersAndClears() {
        val file = File(tempFolder.root, "nh_lib.json")
        val store = NhentaiLibraryStore(file)
        val d1 = sampleDetail(101L, "First", pages = 10)
        val d2 = sampleDetail(202L, "Second", pages = 20)

        store.recordHistory(d1, lastPage = 4, nowMs = 1000L)
        store.recordHistory(d2, lastPage = 999, nowMs = 2000L) // clamped to 19

        val reloaded = NhentaiLibraryStore(file)
        val hist = reloaded.getHistory()
        assertEquals(2, hist.size)
        assertEquals(202L, hist[0].id)
        assertEquals(19, hist[0].lastPage)
        assertEquals(101L, hist[1].id)
        assertEquals(4, hist[1].lastPage)

        reloaded.removeHistory(202L)
        assertEquals(1, reloaded.getHistory().size)

        reloaded.clearHistory()
        assertTrue(NhentaiLibraryStore(file).getHistory().isEmpty())
    }

    @Test
    fun downloads_persistsAndRecoversInterruptedOnRestart() {
        val file = File(tempFolder.root, "nh_lib.json")
        val store = NhentaiLibraryStore(file)

        store.upsertDownload(
            NhentaiDownloadEntry(
                id = 301L,
                mediaId = "9001",
                title = "Completed Offline",
                thumbUrl = "https://t3.nhentai.net/galleries/9001/thumb.jpg",
                languageCode = "ZH",
                localDirUri = "file:///sdcard/KomaFlow_nhentai/301",
                totalPages = 16,
                downloadedPages = 16,
                status = NhentaiDownloadStatus.COMPLETED,
                createdAtMs = 1000L,
                updatedAtMs = 2000L
            )
        )
        store.upsertDownload(
            NhentaiDownloadEntry(
                id = 302L,
                mediaId = "9002",
                title = "Interrupted Download",
                thumbUrl = "",
                languageCode = "EN",
                localDirUri = "file:///sdcard/KomaFlow_nhentai/302",
                totalPages = 20,
                downloadedPages = 7,
                status = NhentaiDownloadStatus.DOWNLOADING,
                createdAtMs = 1500L,
                updatedAtMs = 2500L
            )
        )

        val reloaded = NhentaiLibraryStore(file)
        val completed = reloaded.getDownload(301L)
        assertNotNull(completed)
        assertEquals(NhentaiDownloadStatus.COMPLETED, completed!!.status)

        val interrupted = reloaded.getDownload(302L)
        assertNotNull(interrupted)
        assertEquals(NhentaiDownloadStatus.FAILED, interrupted!!.status)
        assertEquals(7, interrupted.downloadedPages)

        reloaded.removeDownload(302L)
        assertNull(NhentaiLibraryStore(file).getDownload(302L))
    }

    @Test
    fun sanitizeFolderName_stripsIllegalCharsAndBuildsPrefix() {
        assertEquals(
            "177013 - Artist Title Safe",
            NhentaiLibraryStore.sanitizeFolderName(177013L, "Artist/Title: *Safe? \"<>|")
        )
        assertEquals("nh-42", NhentaiLibraryStore.sanitizeFolderName(42L, "   ...   "))
        assertEquals("0001.", NhentaiLibraryStore.pageFilenamePrefix(0))
        assertEquals("0012.", NhentaiLibraryStore.pageFilenamePrefix(11))
    }
}
