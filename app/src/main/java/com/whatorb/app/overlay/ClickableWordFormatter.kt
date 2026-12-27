package com.whatorb.app.overlay

import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.view.View

/**
 * Turns every English word inside a definition into a clean tap-to-jump hyperlink
 * for effortless Chain-Lookup (click any word inside an explanation to look it up immediately).
 */
object ClickableWordFormatter {

    private val WORD_REGEX = Regex("[A-Za-z]{3,24}")
    private val PHONETIC_REGEX = Regex("/[^/\\n]{1,64}/")
    private val SKIP_TOKENS = setOf(
        "the", "and", "for", "that", "with", "from", "this", "are", "was", "were",
        "not", "but", "you", "all", "can", "had", "her", "his", "one", "our", "out",
        "adj", "adv", "prep", "conj", "pron", "num", "art", "int", "aux", "gre", "toefl", "ielts"
    )

    internal fun extractClickableWords(text: String): List<Triple<Int, Int, String>> {
        val phoneticRanges = PHONETIC_REGEX.findAll(text).map { it.range }.toList()
        val out = ArrayList<Triple<Int, Int, String>>()
        for (m in WORD_REGEX.findAll(text)) {
            if (phoneticRanges.any { m.range.first >= it.first && m.range.last <= it.last }) continue
            val w = m.value
            if (w.lowercase() in SKIP_TOKENS) continue
            out.add(Triple(m.range.first, m.range.last + 1, w))
        }
        return out
    }

    fun linkify(
        text: String,
        currentWord: String = "",
        onWordClick: (String) -> Unit
    ): SpannableString {
        val spannable = SpannableString(text)
        val currentLower = currentWord.trim().lowercase()
        for ((start, end, word) in extractClickableWords(text)) {
            if (word.lowercase() == currentLower) continue
            val span = object : ClickableSpan() {
                override fun onClick(widget: View) {
                    onWordClick(word)
                }

                override fun updateDrawState(ds: TextPaint) {
                    ds.color = Color.parseColor("#7DD3FC")
                    ds.isUnderlineText = false
                }
            }
            spannable.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return spannable
    }
}
