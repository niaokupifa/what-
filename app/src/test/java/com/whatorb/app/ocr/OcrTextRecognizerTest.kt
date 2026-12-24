package com.whatorb.app.ocr

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrTextRecognizerTest {

    @Test
    fun cleansLineBreakHyphensSmartQuotesAndWhitespace() {
        assertEquals("ephemeral", OcrTextRecognizer.cleanOcrText("ephem-\neral"))
        assertEquals("ubiquitous paradigm", OcrTextRecognizer.cleanOcrText("  ubiquitous\n   paradigm  "))
        assertEquals("it's \"pragmatic\"", OcrTextRecognizer.cleanOcrText("it\u2019s \u201Cpragmatic\u201D"))
    }
}
