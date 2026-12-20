package com.hippo.ehviewer.enhancements.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadProgressBadgeCacheTest {

    @Test
    fun formatProgressBadge_formatsUnreadInProgressAndCompletedCleanly() {
        assertEquals("", ReadProgressBadgeCache.formatProgressBadge(0, 0))
        assertEquals("320P", ReadProgressBadgeCache.formatProgressBadge(0, 320))
        assertEquals("42/320P", ReadProgressBadgeCache.formatProgressBadge(41, 320))
        assertEquals("✓ 320P", ReadProgressBadgeCache.formatProgressBadge(319, 320))
        assertEquals("✓ 320P", ReadProgressBadgeCache.formatProgressBadge(350, 320))
    }

    @Test
    fun cacheUpdateGetAndClearWork() {
        ReadProgressBadgeCache.clear()
        assertNull(ReadProgressBadgeCache.get(12345L))

        ReadProgressBadgeCache.update(12345L, 18)
        assertEquals(18, ReadProgressBadgeCache.get(12345L))

        ReadProgressBadgeCache.clear()
        assertNull(ReadProgressBadgeCache.get(12345L))
    }
}
