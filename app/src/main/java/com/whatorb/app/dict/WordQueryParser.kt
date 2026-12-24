package com.whatorb.app.dict

/**
 * Extracts a clean English word or short phrase from natural Chinese/English voice queries.
 * Returns null if the user asked a comparison/grammar/sentence question better suited for AI.
 */
object WordQueryParser {

    private val COMPARISON_HINTS = listOf(
        "区别", "不同", "对比", "辨析", "用法区别", "造句", "例句", "翻译这段", "difference between", "vs"
    )

    private val EN_QUESTION_PREFIXES = listOf(
        Regex("^(?i)what\\s+(does|is|do|means?)\\s+"),
        Regex("^(?i)meaning\\s+of\\s+"),
        Regex("^(?i)define\\s+"),
        Regex("^(?i)look\\s+up\\s+"),
        Regex("^(?i)how\\s+to\\s+(say|pronounce)\\s+")
    )

    private val EN_QUESTION_SUFFIXES = listOf(
        Regex("(?i)\\s+mean\\??$"),
        Regex("(?i)\\s+means\\??$"),
        Regex("(?i)\\s+meaning\\??$"),
        Regex("(?i)\\s+in\\s+chinese\\??$")
    )

    private val ENGLISH_SPAN_REGEX = Regex("[A-Za-z][A-Za-z0-9'\\-]*(?:\\s+[A-Za-z][A-Za-z0-9'\\-]*){0,2}")

    /**
     * Attempts to extract a single lookup headword/phrase from voice or text input.
     */
    fun extractLookupTerm(rawQuery: String): String? {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return null

        val lower = trimmed.lowercase()
        // Multi-word comparison / grammar questions should go to AI when available
        if (COMPARISON_HINTS.any { lower.contains(it) }) {
            return null
        }

        // Case 1: Pure English input (e.g. "ephemeral", "take off", "what does serendipity mean?")
        if (!containsChinese(trimmed)) {
            var cleaned = trimmed.trim(' ', '?', '!', '.', ',', '"', '\'', '“', '”')
            for (prefix in EN_QUESTION_PREFIXES) {
                cleaned = prefix.replace(cleaned, "")
            }
            for (suffix in EN_QUESTION_SUFFIXES) {
                cleaned = suffix.replace(cleaned, "")
            }
            cleaned = cleaned.trim(' ', '?', '!', '.', ',', '"', '\'', '“', '”')
            val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (words.isEmpty() || words.size > 3) return null
            if (!cleaned.any { it in 'a'..'z' || it in 'A'..'Z' }) return null
            return cleaned
        }

        // Case 2: Mixed Chinese + English speech (e.g. "ephemeral 是什么意思", "这个词 ubiquitous 怎么读")
        val matches = ENGLISH_SPAN_REGEX.findAll(trimmed).map { it.value.trim() }.toList()
        if (matches.size == 1) {
            return matches[0]
        }
        return null
    }

    private fun containsChinese(text: String): Boolean =
        text.any { it in '\u4E00'..'\u9FFF' }
}
