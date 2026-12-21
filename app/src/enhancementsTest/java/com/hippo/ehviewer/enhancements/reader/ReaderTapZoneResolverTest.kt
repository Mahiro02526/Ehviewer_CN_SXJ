package com.hippo.ehviewer.enhancements.reader

import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.ehviewer.enhancements.reader.ReaderTapZoneResolver.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderTapZoneResolverTest {

    @Test
    fun standardModeMapsLeftRightMenuSlider() {
        assertEquals(Action.LEFT, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_STANDARD, 0.1f, 0.5f))
        assertEquals(Action.RIGHT, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_STANDARD, 0.9f, 0.5f))
        assertEquals(Action.MENU, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_STANDARD, 0.5f, 0.25f))
        assertEquals(Action.SLIDER, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_STANDARD, 0.5f, 0.75f))
    }

    @Test
    fun swipeOnlyModeIgnoresOuterEdgesAndPreservesCenterHud() {
        assertEquals(Action.NONE, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_SWIPE_ONLY, 0.05f, 0.5f))
        assertEquals(Action.NONE, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_SWIPE_ONLY, 0.95f, 0.5f))
        assertEquals(Action.MENU, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_SWIPE_ONLY, 0.5f, 0.3f))
        assertEquals(Action.SLIDER, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_SWIPE_ONLY, 0.5f, 0.7f))
    }

    @Test
    fun oneHandedModeUsesBottomThirdForNextAndTopMiddleForMenuSlider() {
        // Entire bottom third advances page for ergonomic thumb reach
        assertEquals(Action.NEXT, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.1f, 0.85f))
        assertEquals(Action.NEXT, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.5f, 0.85f))
        assertEquals(Action.NEXT, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.9f, 0.85f))

        // Top-center opens menu, top-sides go back
        assertEquals(Action.MENU, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.5f, 0.15f))
        assertEquals(Action.PREV, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.1f, 0.15f))
        assertEquals(Action.PREV, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.9f, 0.15f))

        // Middle band: center = slider, left = prev, right = next
        assertEquals(Action.SLIDER, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.5f, 0.5f))
        assertEquals(Action.PREV, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.15f, 0.5f))
        assertEquals(Action.NEXT, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_ONE_HANDED, 0.85f, 0.5f))
    }

    @Test
    fun reversedModeSwapsLeftAndRightZones() {
        assertEquals(Action.RIGHT, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_REVERSED, 0.1f, 0.5f))
        assertEquals(Action.LEFT, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_REVERSED, 0.9f, 0.5f))
        assertEquals(Action.MENU, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_REVERSED, 0.5f, 0.25f))
        assertEquals(Action.SLIDER, ReaderTapZoneResolver.resolve(EnhancementSettings.TAP_ZONE_REVERSED, 0.5f, 0.75f))
    }
}
