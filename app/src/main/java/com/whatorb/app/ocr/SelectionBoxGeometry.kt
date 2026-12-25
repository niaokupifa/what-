package com.whatorb.app.ocr

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin geometry engine for the adjustable HawkEye OCR selection box.
 * Supports hit-testing 4 corners, 4 edges, and interior move region, plus clamped
 * drag/resize updates and smart floating confirmation-bar placement.
 */
object SelectionBoxGeometry {

    data class BoxF(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    enum class DragHandle {
        NONE,
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
        LEFT,
        RIGHT,
        TOP,
        BOTTOM,
        MOVE
    }

    /**
     * Resolves which handle (corner, edge, interior move, or none) a touch point hits.
     * Corners take highest priority (nearest within [cornerRadiusPx]), followed by edges,
     * then interior body drag.
     */
    fun hitTest(
        x: Float,
        y: Float,
        box: BoxF,
        cornerRadiusPx: Float,
        edgeHalfThicknessPx: Float
    ): DragHandle {
        // 1. Check 4 corners first; choose the closest corner within radius (handles tiny boxes cleanly)
        val corners = arrayOf(
            DragHandle.TOP_LEFT to hypot(x - box.left, y - box.top),
            DragHandle.TOP_RIGHT to hypot(x - box.right, y - box.top),
            DragHandle.BOTTOM_LEFT to hypot(x - box.left, y - box.bottom),
            DragHandle.BOTTOM_RIGHT to hypot(x - box.right, y - box.bottom)
        )
        var bestCorner = DragHandle.NONE
        var bestCornerDist = cornerRadiusPx
        for ((handle, dist) in corners) {
            if (dist <= bestCornerDist) {
                bestCornerDist = dist
                bestCorner = handle
            }
        }
        if (bestCorner != DragHandle.NONE) return bestCorner

        // 2. Check 4 edges (within generous strip along each border)
        val inVerticalSpan = y >= box.top - edgeHalfThicknessPx && y <= box.bottom + edgeHalfThicknessPx
        val inHorizontalSpan = x >= box.left - edgeHalfThicknessPx && x <= box.right + edgeHalfThicknessPx

        var bestEdge = DragHandle.NONE
        var bestEdgeDist = edgeHalfThicknessPx
        if (inVerticalSpan) {
            val dLeft = abs(x - box.left)
            if (dLeft <= bestEdgeDist) {
                bestEdgeDist = dLeft
                bestEdge = DragHandle.LEFT
            }
            val dRight = abs(x - box.right)
            if (dRight <= bestEdgeDist) {
                bestEdgeDist = dRight
                bestEdge = DragHandle.RIGHT
            }
        }
        if (inHorizontalSpan) {
            val dTop = abs(y - box.top)
            if (dTop <= bestEdgeDist) {
                bestEdgeDist = dTop
                bestEdge = DragHandle.TOP
            }
            val dBottom = abs(y - box.bottom)
            if (dBottom <= bestEdgeDist) {
                bestEdgeDist = dBottom
                bestEdge = DragHandle.BOTTOM
            }
        }
        if (bestEdge != DragHandle.NONE) return bestEdge

        // 3. Inside box -> move entire box
        if (x >= box.left && x <= box.right && y >= box.top && y <= box.bottom) {
            return DragHandle.MOVE
        }

        return DragHandle.NONE
    }

    /**
     * Applies a finger delta (dx, dy) to [box] for the active [handle], clamping strictly
     * inside [0..boundsW] x [0..boundsH] while enforcing [minW] x [minH].
     */
    fun applyDrag(
        box: BoxF,
        handle: DragHandle,
        dx: Float,
        dy: Float,
        boundsW: Float,
        boundsH: Float,
        minW: Float,
        minH: Float
    ): BoxF {
        if (handle == DragHandle.NONE) return box

        val safeMinW = min(minW, max(1f, boundsW))
        val safeMinH = min(minH, max(1f, boundsH))

        return when (handle) {
            DragHandle.MOVE -> {
                val w = box.width
                val h = box.height
                val newLeft = (box.left + dx).coerceIn(0f, max(0f, boundsW - w))
                val newTop = (box.top + dy).coerceIn(0f, max(0f, boundsH - h))
                BoxF(newLeft, newTop, newLeft + w, newTop + h)
            }
            DragHandle.TOP_LEFT -> {
                val newLeft = (box.left + dx).coerceIn(0f, box.right - safeMinW)
                val newTop = (box.top + dy).coerceIn(0f, box.bottom - safeMinH)
                BoxF(newLeft, newTop, box.right, box.bottom)
            }
            DragHandle.TOP_RIGHT -> {
                val newRight = (box.right + dx).coerceIn(box.left + safeMinW, boundsW)
                val newTop = (box.top + dy).coerceIn(0f, box.bottom - safeMinH)
                BoxF(box.left, newTop, newRight, box.bottom)
            }
            DragHandle.BOTTOM_LEFT -> {
                val newLeft = (box.left + dx).coerceIn(0f, box.right - safeMinW)
                val newBottom = (box.bottom + dy).coerceIn(box.top + safeMinH, boundsH)
                BoxF(newLeft, box.top, box.right, newBottom)
            }
            DragHandle.BOTTOM_RIGHT -> {
                val newRight = (box.right + dx).coerceIn(box.left + safeMinW, boundsW)
                val newBottom = (box.bottom + dy).coerceIn(box.top + safeMinH, boundsH)
                BoxF(box.left, box.top, newRight, newBottom)
            }
            DragHandle.LEFT -> {
                val newLeft = (box.left + dx).coerceIn(0f, box.right - safeMinW)
                BoxF(newLeft, box.top, box.right, box.bottom)
            }
            DragHandle.RIGHT -> {
                val newRight = (box.right + dx).coerceIn(box.left + safeMinW, boundsW)
                BoxF(box.left, box.top, newRight, box.bottom)
            }
            DragHandle.TOP -> {
                val newTop = (box.top + dy).coerceIn(0f, box.bottom - safeMinH)
                BoxF(box.left, newTop, box.right, box.bottom)
            }
            DragHandle.BOTTOM -> {
                val newBottom = (box.bottom + dy).coerceIn(box.top + safeMinH, boundsH)
                BoxF(box.left, box.top, box.right, newBottom)
            }
            DragHandle.NONE -> box
        }
    }

    /**
     * Places the floating confirmation bar centered beneath [box], flipping above [box]
     * if too close to the bottom edge, or docking safely near the bottom if [box] fills the screen.
     */
    fun computeActionBarBounds(
        box: BoxF,
        barW: Float,
        barH: Float,
        marginPx: Float,
        gapPx: Float,
        topSafePx: Float,
        bottomSafePx: Float,
        screenW: Float,
        screenH: Float
    ): BoxF {
        val left = (box.centerX - barW * 0.5f)
            .coerceIn(marginPx, max(marginPx, screenW - marginPx - barW))

        val belowTop = box.bottom + gapPx
        val aboveTop = box.top - gapPx - barH
        val maxBottom = screenH - bottomSafePx

        val top = when {
            belowTop + barH <= maxBottom -> belowTop
            aboveTop >= topSafePx -> aboveTop
            else -> max(topSafePx, maxBottom - barH)
        }
        return BoxF(left, top, left + barW, top + barH)
    }
}
