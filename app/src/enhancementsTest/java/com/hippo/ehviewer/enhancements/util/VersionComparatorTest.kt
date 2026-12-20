package com.hippo.ehviewer.enhancements.util

import com.hippo.util.AppHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {

    @Test
    fun compareVersion_handlesForkSuffixWithoutCrashing() {
        // Exact crash repro from v2.0.2.11-kf.2 launching against upstream update.json ("2.0.2.11")
        assertTrue(AppHelper.compareVersion("2.0.2.11-kf.2", "2.0.2.11") > 0)
        assertTrue(AppHelper.compareVersion("2.0.2.11", "2.0.2.11-kf.2") < 0)
    }

    @Test
    fun compareVersion_ordersForkReleasesCorrectly() {
        assertTrue(AppHelper.compareVersion("2.0.2.11-kf.2", "2.0.2.11-kf.3") < 0)
        assertTrue(AppHelper.compareVersion("2.0.2.11-kf.10", "2.0.2.11-kf.2") > 0)
        assertEquals(0, AppHelper.compareVersion("2.0.2.11-kf.3", "2.0.2.11-kf.3"))
    }

    @Test
    fun compareVersion_respectsHigherCoreVersionOverForkSuffix() {
        assertTrue(AppHelper.compareVersion("2.0.2.11-kf.9", "2.0.2.12") < 0)
        assertTrue(AppHelper.compareVersion("2.0.2.12", "2.0.2.11-kf.9") > 0)
        assertTrue(AppHelper.compareVersion("2.1.0", "2.0.2.11-kf.9") > 0)
    }

    @Test
    fun compareVersion_handlesStandardNumericAndMalformedStrings() {
        assertEquals(0, AppHelper.compareVersion("2.0.2.11", "2.0.2.11"))
        assertEquals(0, AppHelper.compareVersion("2.0.2", "2.0.2.0"))
        assertTrue(AppHelper.compareVersion("2.0.2.10", "2.0.2.11") < 0)
        assertEquals(0, AppHelper.compareVersion("v2.0.2.11+build42", "2.0.2.11"))
        assertEquals(0, AppHelper.compareVersion("", ""))
    }
}
