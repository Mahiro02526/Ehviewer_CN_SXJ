package com.hippo.ehviewer.enhancements.reader

import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.parser.GalleryPageParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryMediaAndParserFixTest {

    @Test
    fun appendSkipHathKey_neverAppendsNullOrBlank() {
        val base = "https://e-hentai.org/fullimg/123/1/abc/page.png"
        assertEquals(base, GalleryMediaSaver.appendSkipHathKey(base, null))
        assertEquals(base, GalleryMediaSaver.appendSkipHathKey(base, ""))
        assertEquals(base, GalleryMediaSaver.appendSkipHathKey(base, "   "))
        assertEquals("$base?nl=123-456", GalleryMediaSaver.appendSkipHathKey(base, "123-456"))
        assertEquals("$base?x=1&nl=123-456", GalleryMediaSaver.appendSkipHathKey("$base?x=1", "123-456"))
    }

    @Test
    fun originContentTypeAndHtmlErrorDetection_classifiesResponsesAccurately() {
        assertTrue(GalleryMediaSaver.isValidOriginImageContentType("image/png"))
        assertTrue(GalleryMediaSaver.isValidOriginImageContentType("image/gif; charset=binary"))
        assertTrue(GalleryMediaSaver.isValidOriginImageContentType("application/octet-stream"))
        assertFalse(GalleryMediaSaver.isValidOriginImageContentType("text/html; charset=UTF-8"))
        assertFalse(GalleryMediaSaver.isValidOriginImageContentType("text/plain"))

        assertEquals(
            GalleryMediaSaver.OriginHtmlError.INSUFFICIENT_GP,
            GalleryMediaSaver.detectOriginHtmlError("<html>Downloading original files requires GP. Insufficient GP.</html>")
        )
        assertEquals(
            GalleryMediaSaver.OriginHtmlError.QUOTA_509,
            GalleryMediaSaver.detectOriginHtmlError("You have reached your image viewing limit (509).")
        )
        assertEquals(
            GalleryMediaSaver.OriginHtmlError.LOGIN_REQUIRED,
            GalleryMediaSaver.detectOriginHtmlError("You must be logged in to download original images.")
        )
    }

    @Test
    fun resolveMimeType_mapsCommonMangaImageExtensions() {
        assertEquals("image/png", GalleryMediaSaver.resolveMimeType("123-origin.png"))
        assertEquals("image/gif", GalleryMediaSaver.resolveMimeType("anim.GIF"))
        assertEquals("image/webp", GalleryMediaSaver.resolveMimeType("page.webp"))
        assertEquals("image/jpeg", GalleryMediaSaver.resolveMimeType("unknown"))
    }

    @Test
    fun galleryPageParser_extractsOriginUrlEvenWithExtraAnchorAttributes() {
        val html = """
            <html><head><script>var showkey="abcdef12345";</script></head><body>
            <img id="img" src="https://hath.network/h/sample.jpg" style="height:1200px;width:800px" />
            <a id="loadfail" onclick="return nl('999-888')">Reload</a>
            <div id="i7"><a target="_blank" href="https://e-hentai.org/fullimg/12345/1/abc/orig.png?key=1&amp;x=2" rel="noreferrer">Download original 3000 x 4000 5.4 MB</a></div>
            </body></html>
        """.trimIndent()
        val parsed = GalleryPageParser.parse(html)
        assertEquals("https://hath.network/h/sample.jpg", parsed.imageUrl)
        assertEquals("abcdef12345", parsed.showKey)
        assertEquals("999-888", parsed.skipHathKey)
        assertEquals("https://e-hentai.org/fullimg/12345/1/abc/orig.png?key=1&x=2", parsed.originImageUrl)
    }

    @Test
    fun galleryInfo_generateSLang_readsTgListWhenSimpleTagsNull() {
        val gi = GalleryInfo()
        gi.title = "Untitled Comic"
        gi.tgList = arrayListOf("artist:demo", "language:chinese", "language:translated")
        gi.generateSLang()
        assertEquals(GalleryInfo.S_LANG_ZH, gi.simpleLanguage)
    }
}
