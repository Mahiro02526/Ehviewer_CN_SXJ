package com.hippo.ehviewer.enhancements.source.nhentai

import com.hippo.ehviewer.enhancements.reader.GalleryMediaSaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NhentaiParserAndSavePathTest {

    @Test
    fun extractDirectGalleryId_handlesCodesPrefixesAndUrls() {
        assertEquals(177013L, NhentaiParser.extractDirectGalleryId("177013"))
        assertEquals(177013L, NhentaiParser.extractDirectGalleryId("#177013"))
        assertEquals(177013L, NhentaiParser.extractDirectGalleryId("g/177013"))
        assertEquals(177013L, NhentaiParser.extractDirectGalleryId("https://nhentai.net/g/177013/"))
        assertEquals(177013L, NhentaiParser.extractDirectGalleryId("https://nhentai.net/g/177013/12/"))
        assertNull(NhentaiParser.extractDirectGalleryId("language:english"))
        assertNull(NhentaiParser.extractDirectGalleryId("0"))
        assertNull(NhentaiParser.extractDirectGalleryId(""))
    }

    @Test
    fun parseGalleryListJson_extractsSummariesLanguageAndPagination() {
        val json = """
            {
              "result": [
                {
                  "id": 512345,
                  "media_id": "2987654",
                  "title": {
                    "english": "[Artist] Sample Manga [Chinese]",
                    "japanese": "サンプル漫画",
                    "pretty": "Sample Manga"
                  },
                  "images": {
                    "cover": { "t": "w", "w": 350, "h": 495 },
                    "thumbnail": { "t": "j", "w": 250, "h": 353 },
                    "pages": [{ "t": "j" }, { "t": "p" }, { "t": "g" }]
                  },
                  "tags": [
                    { "id": 29963, "type": "language", "name": "chinese", "count": 40000 },
                    { "id": 1, "type": "tag", "name": "full color", "count": 12000 }
                  ],
                  "num_pages": 32,
                  "num_favorites": 900
                }
              ],
              "num_pages": 40,
              "per_page": 25,
              "page": 2
            }
        """.trimIndent()

        val result = NhentaiParser.parseGalleryListJson(json, requestedPage = 2)
        assertEquals(2, result.currentPage)
        assertEquals(40, result.totalPages)
        assertEquals(1, result.galleries.size)
        val g = result.galleries[0]
        assertEquals(512345L, g.id)
        assertEquals("2987654", g.mediaId)
        assertEquals("Sample Manga", g.title)
        assertEquals("ZH", g.languageCode)
        assertEquals(32, g.numPages)
        assertTrue(g.thumbUrl.endsWith("/galleries/2987654/thumb.jpg"))
    }

    @Test
    fun parseGalleryDetailJson_andSerializeRoundTrip() {
        val json = """
            {
              "id": 512345,
              "media_id": "2987654",
              "title": {
                "english": "[Artist] Sample English",
                "japanese": "サンプル日本語",
                "pretty": "Sample Pretty"
              },
              "images": {
                "cover": { "t": "w", "w": 350, "h": 495 },
                "thumbnail": { "t": "w", "w": 250, "h": 353 },
                "pages": [
                  { "t": "j", "w": 1280, "h": 1800 },
                  { "t": "p", "w": 1280, "h": 1800 },
                  { "t": "g", "w": 800, "h": 600 },
                  { "t": "w", "w": 1280, "h": 1800 }
                ]
              },
              "tags": [
                { "id": 12227, "type": "language", "name": "english", "count": 90000 },
                { "id": 42, "type": "tag", "name": "full color", "count": 5000 }
              ],
              "num_favorites": 1234,
              "upload_date": 1700000000
            }
        """.trimIndent()

        val detail = NhentaiParser.parseGalleryDetailJson(json)
        assertEquals(512345L, detail.id)
        assertEquals("Sample Pretty", detail.displayTitle)
        assertEquals("EN", detail.languageCode)
        assertEquals(4, detail.numPages)
        assertEquals(listOf("jpg", "png", "gif", "webp"), detail.pages.map { it.extension })
        assertEquals("tag:\"full color\"", detail.tags[1].toSearchToken())

        val candidates = NhentaiParser.buildPageImageCandidates(detail.mediaId, detail.pages[2])
        assertTrue(candidates.first().endsWith("/galleries/2987654/3.gif"))
        assertTrue(candidates.size >= NhentaiParser.IMAGE_CDN_HOSTS.size)

        val serialized = NhentaiParser.serializeDetail(detail)
        val restored = NhentaiParser.deserializeDetail(serialized)
        assertEquals(detail, restored)
    }

    @Test
    fun parseGalleryListHtml_andDetailHtmlFallback() {
        val listHtml = """
            <html><body>
              <div class="gallery" data-tags="12227 555">
                <a href="/g/444555/" class="cover">
                  <img data-src="https://t3.nhentai.net/galleries/222333/thumb.jpg" />
                  <div class="caption">Fallback HTML Title</div>
                </a>
              </div>
              <section class="pagination">
                <a class="last" href="/?page=18">Last</a>
              </section>
            </body></html>
        """.trimIndent()
        val list = NhentaiParser.parseGalleryListHtml(listHtml, requestedPage = 1)
        assertEquals(1, list.galleries.size)
        assertEquals(444555L, list.galleries[0].id)
        assertEquals("222333", list.galleries[0].mediaId)
        assertEquals("EN", list.galleries[0].languageCode)
        assertEquals(18, list.totalPages)

        val detailHtml = """
            <script>window._gallery = JSON.parse("{\"id\":444555,\"media_id\":\"222333\",\"title\":{\"pretty\":\"HTML Pretty\"},\"images\":{\"cover\":{\"t\":\"j\"},\"pages\":[{\"t\":\"j\"}]}}");</script>
        """.trimIndent()
        val detail = NhentaiParser.parseGalleryDetailHtml(detailHtml)
        assertNotNull(detail)
        assertEquals(444555L, detail!!.id)
        assertEquals("HTML Pretty", detail.displayTitle)
        assertEquals(1, detail.numPages)
    }

    @Test
    fun isCloudflareChallenge_detectsChallengeResponses() {
        assertTrue(NhentaiParser.isCloudflareChallenge(403, "challenge", ""))
        assertTrue(NhentaiParser.isCloudflareChallenge(403, null, "<html><title>Just a moment...</title></html>"))
        assertTrue(NhentaiParser.isCloudflareChallenge(503, null, "<div id='cf-turnstile'></div>"))
        assertFalse(NhentaiParser.isCloudflareChallenge(200, null, "{\"result\":[]}"))
        assertFalse(NhentaiParser.isCloudflareChallenge(404, null, "{\"error\":\"does not exist\"}"))
    }

    @Test
    fun formatTreeUriDisplayPath_formatsPrimarySdAndFileUris() {
        assertEquals(
            "Pictures/MyManga",
            GalleryMediaSaver.formatTreeUriDisplayPath(
                "content://com.android.externalstorage.documents/tree/primary%3APictures%2FMyManga"
            )
        )
        assertEquals(
            "1234-5678/SavedImages",
            GalleryMediaSaver.formatTreeUriDisplayPath(
                "content://com.android.externalstorage.documents/tree/1234-5678%3ASavedImages"
            )
        )
        assertEquals(
            "/storage/emulated/0/Download/Images",
            GalleryMediaSaver.formatTreeUriDisplayPath("file:///storage/emulated/0/Download/Images/")
        )
        assertEquals("Pictures/KomaFlow", GalleryMediaSaver.formatTreeUriDisplayPath(null))
    }
}
