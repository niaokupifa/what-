package com.whatorb.app.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordQueryParserTest {

    @Test
    fun extractsEnglishWordFromMixedChineseSpeech() {
        assertEquals("ephemeral", WordQueryParser.extractLookupTerm("ephemeral 是什么意思"))
        assertEquals("ubiquitous", WordQueryParser.extractLookupTerm("这个单词 ubiquitous 怎么读"))
        assertEquals("take off", WordQueryParser.extractLookupTerm("查一下 take off 的意思"))
        assertEquals("paradigm", WordQueryParser.extractLookupTerm("paradigm"))
    }

    @Test
    fun extractsWordFromEnglishQuestions() {
        assertEquals("serendipity", WordQueryParser.extractLookupTerm("what does serendipity mean?"))
        assertEquals("mitigate", WordQueryParser.extractLookupTerm("define mitigate"))
        assertEquals("pragmatic", WordQueryParser.extractLookupTerm("What is pragmatic?"))
        assertEquals("artificial intelligence", WordQueryParser.extractLookupTerm("artificial intelligence"))
        assertEquals("a piece of cake", WordQueryParser.extractLookupTerm("查一下 a piece of cake"))
    }

    @Test
    fun routesComparisonsAndSentencesToAi() {
        assertNull(WordQueryParser.extractLookupTerm("ephemeral 和 transient 有什么区别"))
        assertNull(WordQueryParser.extractLookupTerm("用 ubiquitous 帮我造句"))
        assertNull(WordQueryParser.extractLookupTerm("please explain how to use passive voice in academic writing"))
    }

    @Test
    fun formatsGraduateExamBadgesAndInflections() {
        val entry = DictEntry(
            word = "mitigate",
            phonetic = "'mitigeit",
            translation = "vt. 温和, 缓和, 减轻",
            definition = "v. make less severe or harsh",
            tag = "ky toefl ielts gre",
            oxford = true,
            collins = 2,
            exchange = "d:mitigated/i:mitigating/p:mitigated/3:mitigates"
        )
        val formatted = BuiltInDictionary.formatEntry(entry, null, showEnglishDef = true)
        assertTrue(formatted.contains("考研"))
        assertTrue(formatted.contains("GRE"))
        assertTrue(formatted.contains("牛津核心"))
        assertTrue(formatted.contains("柯林斯★★"))
        assertTrue(formatted.contains("英英：v. make less severe or harsh"))
        assertTrue(formatted.contains("过去式 mitigated"))
    }
}
