package com.whatorb.app.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class RadialSectorCalculatorTest {

    @Test
    fun resolvesCenterDeadzoneAndAllFourSectorsAccurately() {
        val deadzone = 30f
        assertEquals(RadialSector.NONE, RadialSectorCalculator.resolveSector(0f, 0f, deadzone))
        assertEquals(RadialSector.NONE, RadialSectorCalculator.resolveSector(15f, -15f, deadzone))

        assertEquals(RadialSector.RIGHT, RadialSectorCalculator.resolveSector(80f, 10f, deadzone))
        assertEquals(RadialSector.RIGHT, RadialSectorCalculator.resolveSector(80f, -20f, deadzone))

        assertEquals(RadialSector.BOTTOM, RadialSectorCalculator.resolveSector(10f, 90f, deadzone))
        assertEquals(RadialSector.LEFT, RadialSectorCalculator.resolveSector(-85f, 5f, deadzone))
        assertEquals(RadialSector.TOP, RadialSectorCalculator.resolveSector(-5f, -90f, deadzone))
    }

    @Test
    fun edgeDockedThumbMovementMatchesNaturalDirectionRelativeToAnchor() {
        val deadzone = 28f
        // Orb docked near right edge: thumb holds at anchorX=1040, visual wheel center nudged left to 900.
        val anchorX = 1040f
        val anchorY = 600f
        // Thumb stays at hold point -> stays in NONE deadzone (must NOT jump into RIGHT)
        assertEquals(RadialSector.NONE, RadialSectorCalculator.resolveSector(1040f - anchorX, 600f - anchorY, deadzone))
        // Thumb slides 70px left toward 970 -> LEFT (clipboard), even though 970 > visual centerX (900)
        assertEquals(RadialSector.LEFT, RadialSectorCalculator.resolveSector(970f - anchorX, 600f - anchorY, deadzone))
        // Thumb slides 50px right toward edge -> RIGHT (box OCR)
        assertEquals(RadialSector.RIGHT, RadialSectorCalculator.resolveSector(1090f - anchorX, 600f - anchorY, deadzone))
    }
}
