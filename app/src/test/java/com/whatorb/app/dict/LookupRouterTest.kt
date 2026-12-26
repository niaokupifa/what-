package com.whatorb.app.dict

import com.whatorb.app.data.LookupMode
import com.whatorb.app.lens.SentenceXRayAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupRouterTest {
    private val calls = mutableListOf<String>()
    private fun find(query: String, mode: LookupMode = LookupMode.LOCAL_FIRST): String? {
        fun result(word: String) = LocalLookupResult(word, "test", "", 1)
        return LookupRouter.lookup(mode, query,
            mdx = { calls += "mdx"; if (it == "custom") result(it) else null },
            builtIn = { calls += "dict"; if (it in setOf("entropy", "on the other hand")) result(it) else null },
            reverse = { calls += "reverse"; result(it) },
            sentence = { calls += "sentence"; result("report") }
        )?.headword
    }

    @Test
    fun wordQuestionDoesNotGetSwallowedBySentenceHeuristic() {
        assertEquals("entropy", find("What does entropy mean?"))
        assertFalse(SentenceXRayAnalyzer.isSentence("What does entropy mean?"))
        assertEquals(listOf("mdx", "dict"), calls)
    }

    @Test
    fun triesPhraseBeforeSentenceAndHonoursMdxPriority() {
        assertEquals("custom", find("custom"))
        assertEquals("on the other hand", find("on the other hand"))
        assertEquals(listOf("mdx", "mdx", "dict"), calls)
    }

    @Test
    fun shortWordsCountInSentencesAndAreReportedOnlyAfterAMiss() {
        assertEquals("report", find("It is a test.", LookupMode.BUILTIN_ONLY))
        assertEquals(listOf("dict", "sentence"), calls)
    }

    @Test
    fun aiAndMdxModesDoNotAccessTheBuiltInDictionary() {
        for (mode in listOf(LookupMode.AI_ONLY, LookupMode.MDX_ONLY)) {
            assertNull(find("entropy", mode))
            assertNull(find("熵", mode))
            assertNull(find("This example demonstrates basic thermodynamics.", mode))
        }
        assertEquals(listOf("mdx"), calls)
    }

    @Test
    fun chineseWordEndingInDeRetainsItsMeaning() {
        assertEquals("目的", find("目的的英文是什么？"))
        assertEquals("目的", find("目的"))
        assertEquals(listOf("reverse", "reverse"), calls)
    }
}
