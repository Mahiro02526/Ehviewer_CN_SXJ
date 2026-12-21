package com.hippo.ehviewer.enhancements.reader

import com.hippo.ehviewer.enhancements.EnhancementSettings

/**
 * Pure, deterministic resolver mapping normalized single-tap coordinates (nx, ny in 0..1)
 * to a reader action according to the user's selected tap-zone mode.
 */
object ReaderTapZoneResolver {

    enum class Action {
        NONE,
        LEFT,
        RIGHT,
        NEXT,
        PREV,
        MENU,
        SLIDER
    }

    /**
     * Resolves a normalized tap at ([nx], [ny]) in [0f..1f] into an [Action].
     *
     * Modes:
     * - [EnhancementSettings.TAP_ZONE_STANDARD]:
     *   Left 1/3 -> LEFT, Right 1/3 -> RIGHT, Center top -> MENU, Center bottom -> SLIDER.
     * - [EnhancementSettings.TAP_ZONE_SWIPE_ONLY]:
     *   Disables side-tap page turns completely. Outer 20% edges -> NONE (prevents palm/grip misfires).
     *   Center band top -> MENU, Center band bottom -> SLIDER.
     * - [EnhancementSettings.TAP_ZONE_ONE_HANDED]:
     *   Bottom 1/3 anywhere -> NEXT (ergonomic one-handed thumb turn);
     *   Top 1/3 center -> MENU, Top 1/3 sides -> PREV;
     *   Middle 1/3 center -> SLIDER, Middle left -> PREV, Middle right -> NEXT.
     * - [EnhancementSettings.TAP_ZONE_REVERSED]:
     *   Swaps Left / Right page turn zones (Left 1/3 -> RIGHT, Right 1/3 -> LEFT).
     */
    @JvmStatic
    fun resolve(mode: Int, nx: Float, ny: Float): Action {
        val x = nx.coerceIn(0f, 1f)
        val y = ny.coerceIn(0f, 1f)

        return when (mode) {
            EnhancementSettings.TAP_ZONE_SWIPE_ONLY -> {
                when {
                    x < 0.2f || x > 0.8f -> Action.NONE
                    y < 0.5f -> Action.MENU
                    else -> Action.SLIDER
                }
            }

            EnhancementSettings.TAP_ZONE_ONE_HANDED -> {
                when {
                    y >= 2f / 3f -> Action.NEXT
                    y < 1f / 3f -> {
                        if (x in (1f / 3f)..(2f / 3f)) Action.MENU else Action.PREV
                    }
                    else -> {
                        when {
                            x < 1f / 3f -> Action.PREV
                            x > 2f / 3f -> Action.NEXT
                            else -> Action.SLIDER
                        }
                    }
                }
            }

            EnhancementSettings.TAP_ZONE_REVERSED -> {
                when {
                    x < 1f / 3f -> Action.RIGHT
                    x > 2f / 3f -> Action.LEFT
                    y < 0.5f -> Action.MENU
                    else -> Action.SLIDER
                }
            }

            else -> {
                when {
                    x < 1f / 3f -> Action.LEFT
                    x > 2f / 3f -> Action.RIGHT
                    y < 0.5f -> Action.MENU
                    else -> Action.SLIDER
                }
            }
        }
    }
}
