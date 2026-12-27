package com.whatorb.app.overlay

import org.junit.Assert.assertTrue
import org.junit.Test

class ClickableWordFormatterTest {

    @Test
    fun extractsMeaningfulEnglishWordsAndSkipsPosAbbreviationsAndPhonetics() {
        val text = "ephemeral /i'femərəl/ adj. 短暂的\nconvention /kən'venʃən/\n英英：lasting a very short time\n高分同义：transient · fleeting"
        val spans = ClickableWordFormatter.extractClickableWords(text).map { it.third }
        assertTrue(spans.contains("transient"))
        assertTrue(spans.contains("fleeting"))
        assertTrue(spans.contains("lasting"))
        assertTrue(!spans.contains("adj"))
        assertTrue(!spans.contains("fem"))
        assertTrue(!spans.contains("ven"))
    }
}
