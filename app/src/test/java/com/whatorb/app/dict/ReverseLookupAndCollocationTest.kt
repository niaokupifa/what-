package com.whatorb.app.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReverseLookupAndCollocationTest {

    @Test
    fun extractsChineseKeywordsFromNaturalSpeechQueries() {
        assertEquals("缓解", WordQueryParser.extractChineseLookupTerm("缓解用英文怎么说？"))
        assertEquals("无处不在", WordQueryParser.extractChineseLookupTerm("无处不在的英文是什么"))
        assertEquals("范式", WordQueryParser.extractChineseLookupTerm("帮我查一下范式英语怎么说"))
        assertEquals("短暂", WordQueryParser.extractChineseLookupTerm("短暂"))
        assertNull(WordQueryParser.extractChineseLookupTerm("ephemeral 是什么意思"))
    }

    @Test
    fun formatsAcademicSynonymsAndCollocations() {
        val text = AcademicCollocations.formatForWord("mitigate")
        assertNotNull(text)
        assertTrue(text!!.contains("alleviate"))
        assertTrue(text.contains("mitigate the risk"))
    }
}
