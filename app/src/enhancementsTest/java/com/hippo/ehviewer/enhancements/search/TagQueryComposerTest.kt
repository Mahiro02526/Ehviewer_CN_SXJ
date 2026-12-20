package com.hippo.ehviewer.enhancements.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TagQueryComposerTest {

    @Test
    fun extractActiveToken_handlesPlainAndExcludedPrefixes() {
        val plain = TagQueryComposer.extractActiveToken("l:\"chinese$\" full color")
        assertEquals("full color", plain.keyword)
        assertFalse(plain.isExcludedPrefix)

        val excluded = TagQueryComposer.extractActiveToken("l:\"chinese$\" -netorare")
        assertEquals("netorare", excluded.keyword)
        assertTrue(excluded.isExcludedPrefix)

        val cnExcluded = TagQueryComposer.extractActiveToken("-全彩")
        assertEquals("全彩", cnExcluded.keyword)
        assertTrue(cnExcluded.isExcludedPrefix)

        val committedOnly = TagQueryComposer.extractActiveToken("f:\"sole female$\"")
        assertEquals("", committedOnly.keyword)
        assertFalse(committedOnly.isExcludedPrefix)
    }

    @Test
    fun formatTagToken_quotesNamespacesAndAvoidsDoubleNegation() {
        assertEquals("f:\"sole female$\"", TagQueryComposer.formatTagToken("female:sole female", false, false))
        assertEquals("-f:\"sole female$\"", TagQueryComposer.formatTagToken("female:sole female", false, true))
        assertEquals("-f:\"sole female$\"", TagQueryComposer.formatTagToken("-female:sole female", false, true))
        assertEquals("female:sole female", TagQueryComposer.formatTagToken("female:sole female", true, false))
        assertEquals("-female:sole female", TagQueryComposer.formatTagToken("female:sole female", true, true))
    }

    @Test
    fun applyTagToQuery_replacesTrailingFragmentAndDeduplicatesPolarity() {
        // Replaces trailing fragment with single space
        assertEquals(
            "l:\"chinese$\" f:\"sole female$\"",
            TagQueryComposer.applyTagToQuery("l:\"chinese$\" sole", "f:\"sole female$\"")
        )

        // Preserves quoted multi-word tag and inserts excluded tag cleanly
        assertEquals(
            "f:\"sole female$\" -m:\"yaoi$\"",
            TagQueryComposer.applyTagToQuery("f:\"sole female$\" -ya", "-m:\"yaoi$\"")
        )

        // Toggles include -> exclude cleanly without leaving both
        assertEquals(
            "l:\"chinese$\" -f:\"sole female$\"",
            TagQueryComposer.applyTagToQuery("f:\"sole female$\" l:\"chinese$\"", "-f:\"sole female$\"")
        )

        // Deduplicates exact repeat
        assertEquals(
            "l:\"chinese$\"",
            TagQueryComposer.applyTagToQuery("l:\"chinese$\"", "l:\"chinese$\"")
        )
    }
}
