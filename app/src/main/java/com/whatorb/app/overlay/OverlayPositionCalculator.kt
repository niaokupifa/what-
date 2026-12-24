package com.whatorb.app.overlay

import kotlin.math.min

data class ChatBarPlacement(
    val x: Int,
    val y: Int,
    val width: Int,
    val placedOnRight: Boolean
)

/**
 * Pure geometry calculator for the floating orb and its right-side conversation bar.
 * Always prefers placing the bar to the right of the orb; falls back to the left only
 * if the user dragged the orb near the right edge of the screen.
 */
object OverlayPositionCalculator {

    fun clampOrbPosition(
        x: Int,
        y: Int,
        orbSizePx: Int,
        screenWidth: Int,
        screenHeight: Int,
        topSafeMargin: Int,
        bottomSafeMargin: Int
    ): Pair<Int, Int> {
        val maxX = (screenWidth - orbSizePx).coerceAtLeast(0)
        val minY = topSafeMargin.coerceAtLeast(0)
        val maxY = (screenHeight - orbSizePx - bottomSafeMargin).coerceAtLeast(minY)
        return x.coerceIn(0, maxX) to y.coerceIn(minY, maxY)
    }

    fun calculateChatBarPlacement(
        orbX: Int,
        orbY: Int,
        orbSizePx: Int,
        screenWidth: Int,
        screenHeight: Int,
        gapPx: Int,
        edgeMarginPx: Int,
        preferredBarWidthPx: Int,
        minBarWidthPx: Int,
        estimatedBarHeightPx: Int,
        topSafeMargin: Int,
        bottomSafeMargin: Int
    ): ChatBarPlacement {
        val rightStart = orbX + orbSizePx + gapPx
        val availableRight = screenWidth - rightStart - edgeMarginPx

        val leftEnd = orbX - gapPx
        val availableLeft = leftEnd - edgeMarginPx

        val placeOnRight = availableRight >= minBarWidthPx || availableRight >= availableLeft

        val barWidth: Int
        val barX: Int
        if (placeOnRight) {
            val usable = availableRight.coerceAtLeast(minBarWidthPx)
            barWidth = min(preferredBarWidthPx, usable).coerceAtMost(screenWidth - edgeMarginPx * 2)
            barX = rightStart.coerceAtMost((screenWidth - barWidth - edgeMarginPx).coerceAtLeast(edgeMarginPx))
        } else {
            val usable = availableLeft.coerceAtLeast(minBarWidthPx)
            barWidth = min(preferredBarWidthPx, usable).coerceAtMost(screenWidth - edgeMarginPx * 2)
            barX = (leftEnd - barWidth).coerceAtLeast(edgeMarginPx)
        }

        // Vertically align roughly with the orb top, clamped safely inside screen height
        val desiredY = orbY - (orbSizePx * 0.1f).toInt()
        val maxY = (screenHeight - estimatedBarHeightPx - bottomSafeMargin).coerceAtLeast(topSafeMargin)
        val barY = desiredY.coerceIn(topSafeMargin, maxY)

        return ChatBarPlacement(
            x = barX,
            y = barY,
            width = barWidth.coerceAtLeast(120),
            placedOnRight = placeOnRight
        )
    }
}
