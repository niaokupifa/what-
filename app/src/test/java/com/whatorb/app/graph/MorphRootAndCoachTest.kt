package com.whatorb.app.graph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MorphRootAndCoachTest {

    @Test
    fun decomposesLatinRootAndCognateFamily() {
        val analysis = MorphRootAnalyzer.analyze("contradiction")
        assertNotNull(analysis)
        assertTrue(analysis!!.parts.any { it.piece.startsWith("contra") && it.kind == "前缀" })
        assertEquals("dict", analysis.rootKey)
        assertTrue(analysis.cognates.any { it.equals("predict", true) })
        val formatted = MorphRootAnalyzer.formatCompact(analysis)
        assertTrue(formatted.contains("词根"))
    }
}
