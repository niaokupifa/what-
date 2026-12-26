package com.whatorb.app.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzyWordMatcherTest {

    @Test
    fun longWordsUseBoundedBatchesAndMergeTheRankedResults() {
        val word = "abcdefghijklmnopqrstuvwxyz"
        val first = "a$word"
        val second = "${word}z"
        val candidates = FuzzyWordMatcher.candidates(word) { _, args ->
            assertTrue(args.size in 1..800)
            listOf(second, first).filter { it in args }
        }
        assertEquals(listOf(second, first), candidates)
    }

    @Test
    fun correctsCommonTyposAndOcrGlitches() {
        val candidates = listOf("ubiquitous", "ubiquity", "ephemeral", "paradigm", "accommodate", "receive")

        val m1 = FuzzyWordMatcher.bestMatches("ubiqitous", candidates)
        assertEquals("ubiquitous", m1.first())

        val m2 = FuzzyWordMatcher.bestMatches("ephemral", candidates)
        assertEquals("ephemeral", m2.first())

        val m3 = FuzzyWordMatcher.bestMatches("paradygm", candidates)
        assertEquals("paradigm", m3.first())

        val m4 = FuzzyWordMatcher.bestMatches("recieve", candidates)
        assertEquals("receive", m4.first())

        assertTrue(FuzzyWordMatcher.bestMatches("zzzzzzzz", candidates).isEmpty())
    }
}
