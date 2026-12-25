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
}
