package com.whatorb.app.lens

import com.whatorb.app.dict.DictEntry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceXRayAnalyzerTest {

    @Test
    fun distinguishesSingleWordsFromFullSentences() {
        assertFalse(SentenceXRayAnalyzer.isSentence("ephemeral"))
        assertFalse(SentenceXRayAnalyzer.isSentence("take off"))
        assertTrue(
            SentenceXRayAnalyzer.isSentence(
                "Although ubiquitous technology mitigates friction, ephemeral trends rarely establish a lasting paradigm."
            )
        )
    }

    @Test
    fun detectsComplexClauseAndPassiveSyntaxMarkers() {
        val hints = SentenceXRayAnalyzer.detectSyntaxHints(
            "Although the paradigm was adopted globally, whereas critics remained skeptical, it mitigated risk."
        )
        assertTrue(hints.any { it.contains("让步") })
        assertTrue(hints.any { it.contains("对比") })
        assertTrue(hints.any { it.contains("被动") })
    }

    @Test
    fun ranksGraduateExamWordsAboveElementaryWords() {
        val greWord = DictEntry("ubiquitous", "", "无处不在的", "", "gre", false, 1, "")
        val basicWord = DictEntry("apple", "", "苹果", "", "zk gk", true, 3, "")
        assertTrue(SentenceXRayAnalyzer.scoreDifficulty(greWord) > SentenceXRayAnalyzer.scoreDifficulty(basicWord))
    }
}
