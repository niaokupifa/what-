package com.whatorb.app.ocr

import com.whatorb.app.ocr.SelectionBoxGeometry.BoxF
import com.whatorb.app.ocr.SelectionBoxGeometry.DragHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionBoxGeometryTest {

    private val box = BoxF(left = 200f, top = 300f, right = 600f, bottom = 500f)

    @Test
    fun hitTestsCornersEdgesBodyAndOutside() {
        assertEquals(DragHandle.TOP_LEFT, SelectionBoxGeometry.hitTest(205f, 305f, box, 30f, 20f))
        assertEquals(DragHandle.TOP_RIGHT, SelectionBoxGeometry.hitTest(598f, 302f, box, 30f, 20f))
        assertEquals(DragHandle.BOTTOM_LEFT, SelectionBoxGeometry.hitTest(200f, 505f, box, 30f, 20f))
        assertEquals(DragHandle.BOTTOM_RIGHT, SelectionBoxGeometry.hitTest(605f, 495f, box, 30f, 20f))

        assertEquals(DragHandle.LEFT, SelectionBoxGeometry.hitTest(204f, 400f, box, 30f, 20f))
        assertEquals(DragHandle.RIGHT, SelectionBoxGeometry.hitTest(596f, 400f, box, 30f, 20f))
        assertEquals(DragHandle.TOP, SelectionBoxGeometry.hitTest(400f, 304f, box, 30f, 20f))
        assertEquals(DragHandle.BOTTOM, SelectionBoxGeometry.hitTest(400f, 496f, box, 30f, 20f))

        assertEquals(DragHandle.MOVE, SelectionBoxGeometry.hitTest(400f, 400f, box, 30f, 20f))
        assertEquals(DragHandle.NONE, SelectionBoxGeometry.hitTest(50f, 50f, box, 30f, 20f))
    }

    @Test
    fun movePreservesSizeAndClampsInsideScreen() {
        val moved = SelectionBoxGeometry.applyDrag(
            box = box,
            handle = DragHandle.MOVE,
            dx = 900f,
            dy = -500f,
            boundsW = 1080f,
            boundsH = 2400f,
            minW = 60f,
            minH = 40f
        )
        assertEquals(400f, moved.width, 0.01f)
        assertEquals(200f, moved.height, 0.01f)
        assertEquals(1080f, moved.right, 0.01f)
        assertEquals(0f, moved.top, 0.01f)
    }

    @Test
    fun resizeRespectsMinDimensionsAndScreenBounds() {
        val shrunk = SelectionBoxGeometry.applyDrag(
            box = box,
            handle = DragHandle.TOP_LEFT,
            dx = 500f,
            dy = 500f,
            boundsW = 1080f,
            boundsH = 2400f,
            minW = 80f,
            minH = 50f
        )
        assertEquals(80f, shrunk.width, 0.01f)
        assertEquals(50f, shrunk.height, 0.01f)
        assertEquals(600f, shrunk.right, 0.01f)
        assertEquals(500f, shrunk.bottom, 0.01f)

        val expanded = SelectionBoxGeometry.applyDrag(
            box = box,
            handle = DragHandle.RIGHT,
            dx = 800f,
            dy = 0f,
            boundsW = 1080f,
            boundsH = 2400f,
            minW = 80f,
            minH = 50f
        )
        assertEquals(1080f, expanded.right, 0.01f)
        assertEquals(200f, expanded.left, 0.01f)
    }

    @Test
    fun actionBarPlacesBelowAndFlipsAboveNearBottom() {
        val barBelow = SelectionBoxGeometry.computeActionBarBounds(
            box = box,
            barW = 500f,
            barH = 96f,
            marginPx = 24f,
            gapPx = 30f,
            topSafePx = 180f,
            bottomSafePx = 80f,
            screenW = 1080f,
            screenH = 2400f
        )
        assertEquals(530f, barBelow.top, 0.01f)

        val lowBox = BoxF(200f, 2100f, 600f, 2320f)
        val barAbove = SelectionBoxGeometry.computeActionBarBounds(
            box = lowBox,
            barW = 500f,
            barH = 96f,
            marginPx = 24f,
            gapPx = 30f,
            topSafePx = 180f,
            bottomSafePx = 80f,
            screenW = 1080f,
            screenH = 2400f
        )
        assertTrue(barAbove.bottom <= lowBox.top)
        assertEquals(2100f - 30f - 96f, barAbove.top, 0.01f)
    }
}
