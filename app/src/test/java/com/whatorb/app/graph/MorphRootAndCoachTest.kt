package com.whatorb.app.graph

import com.whatorb.app.voice.PronunciationScorer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MorphRootAndCoachTest {

    @Test
    fun decomposesAcademicWordsAndReturnsCognateFamily() {
        val analysis = MorphRootAnalyzer.analyze("contradiction")
        assertNotNull(analysis)
        assertEquals("dict", analysis!!.rootKey)
        assertTrue(analysis.parts.any { it.piece == "contra-" })
        assertTrue(analysis.parts.any { it.piece == "dict" })
        assertTrue(analysis.parts.any { it.piece == "-tion" })
        assertTrue(analysis.cognates.contains("predict"))
        assertTrue(analysis.cognates.contains("verdict"))
    }

    @Test
    fun scoresShadowingPronunciationAccurately() {
        val exact = PronunciationScorer.score("ubiquitous", "Ubiquitous!")
        assertEquals(100, exact.score)
        assertTrue(exact.grade.startsWith("S"))

        val close = PronunciationScorer.score("ephemeral", "efemeral")
        assertTrue(close.score in 75..95)

        val mismatch = PronunciationScorer.score("paradigm", "apple")
        assertTrue(mismatch.score < 40)
    }
}
