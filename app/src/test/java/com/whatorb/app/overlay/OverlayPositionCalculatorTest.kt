package com.whatorb.app.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPositionCalculatorTest {

    @Test
    fun placesChatBarToTheRightOfOrbWhenSpaceAvailable() {
        val placement = OverlayPositionCalculator.calculateChatBarPlacement(
            orbX = 40,
            orbY = 600,
            orbSizePx = 180,
            screenWidth = 1080,
            screenHeight = 2400,
            gapPx = 18,
            edgeMarginPx = 30,
            preferredBarWidthPx = 760,
            minBarWidthPx = 560,
            estimatedBarHeightPx = 600,
            topSafeMargin = 100,
            bottomSafeMargin = 160
        )

        assertTrue(placement.placedOnRight)
        assertEquals(40 + 180 + 18, placement.x)
        assertEquals(760, placement.width)
    }

    @Test
    fun flipsChatBarToLeftWhenOrbNearRightEdge() {
        val placement = OverlayPositionCalculator.calculateChatBarPlacement(
            orbX = 880,
            orbY = 600,
            orbSizePx = 180,
            screenWidth = 1080,
            screenHeight = 2400,
            gapPx = 18,
            edgeMarginPx = 30,
            preferredBarWidthPx = 760,
            minBarWidthPx = 560,
            estimatedBarHeightPx = 600,
            topSafeMargin = 100,
            bottomSafeMargin = 160
        )

        assertFalse(placement.placedOnRight)
        assertTrue(placement.x >= 30)
        assertTrue(placement.x + placement.width <= 880 - 18)
    }

    @Test
    fun clampsOrbInsideScreenBounds() {
        val (x1, y1) = OverlayPositionCalculator.clampOrbPosition(
            x = -50,
            y = 10,
            orbSizePx = 180,
            screenWidth = 1080,
            screenHeight = 2400,
            topSafeMargin = 100,
            bottomSafeMargin = 150
        )
        assertEquals(0, x1)
        assertEquals(100, y1)

        val (x2, y2) = OverlayPositionCalculator.clampOrbPosition(
            x = 1200,
            y = 2500,
            orbSizePx = 180,
            screenWidth = 1080,
            screenHeight = 2400,
            topSafeMargin = 100,
            bottomSafeMargin = 150
        )
        assertEquals(900, x2)
        assertEquals(2070, y2)
    }
}
