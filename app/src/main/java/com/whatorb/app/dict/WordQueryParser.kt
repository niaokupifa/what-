package com.whatorb.app.dict

/**
 * Extracts a clean English word or short phrase from natural Chinese/English voice queries.
 * Returns null if the user asked a comparison/grammar/sentence question better suited for AI.
 */
object WordQueryParser {

    private val COMPARISON_HINTS = listOf(
        "区别", "不同", "对比", "辨析", "用法区别", "造句", "例句", "翻译这段", "difference between"
    )

    private val VERSUS = Regex("""\bvs\b""", RegexOption.IGNORE_CASE)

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

    private val ENGLISH_SPAN_REGEX = Regex("[A-Za-z][A-Za-z0-9'\\-]*(?:\\s+[A-Za-z][A-Za-z0-9'\\-]*){0,3}")

    /**
     * Attempts to extract a single lookup headword/phrase from voice or text input.
     */
    fun extractLookupTerm(rawQuery: String): String? {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return null

        val lower = trimmed.lowercase()
        // Multi-word comparison / grammar questions should go to AI when available
        if (VERSUS.containsMatchIn(lower) || COMPARISON_HINTS.any { lower.contains(it) }) {
            return null
        }

        // Case 1: Pure English input (e.g. "ephemeral", "take off", "a piece of cake", "what does serendipity mean?")
        if (!containsChinese(trimmed)) {
            var cleaned = trimmed.trim(' ', '?', '!', '.', ',', '？', '。', '！', '"', '\'', '“', '”')
            for (prefix in EN_QUESTION_PREFIXES) {
                cleaned = prefix.replace(cleaned, "")
            }
            for (suffix in EN_QUESTION_SUFFIXES) {
                cleaned = suffix.replace(cleaned, "")
            }
            cleaned = cleaned.trim(' ', '?', '!', '.', ',', '？', '。', '！', '"', '\'', '“', '”')
            val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (words.isEmpty() || words.size > 4) return null
            if (!cleaned.any { it in 'a'..'z' || it in 'A'..'Z' }) return null
            return words.joinToString(" ")
        }

        // Case 2: Mixed Chinese + English speech (e.g. "ephemeral 是什么意思", "这个词 ubiquitous 怎么读")
        val matches = ENGLISH_SPAN_REGEX.findAll(trimmed).map { it.value.trim() }.toList()
        if (matches.size == 1) {
            return matches[0]
        }
        return null
    }

    /**
     * Extracts a clean Chinese keyword for offline CN -> EN reverse lookup
     * (e.g., "缓解用英文怎么说" -> "缓解", "无处不在的英文" -> "无处不在").
     */
    fun extractChineseLookupTerm(rawQuery: String): String? {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty() || !containsChinese(trimmed)) return null
        // If it contains English letters, it's an EN->CN lookup instead
        if (trimmed.any { it in 'a'..'z' || it in 'A'..'Z' }) return null

        val lower = trimmed.lowercase()
        if (COMPARISON_HINTS.any { lower.contains(it) }) return null

        val cleaned = trimmed
            .replace(Regex("^(请问|帮我查一下|查一下|查查|告诉我|我想知道)"), "")
            .replace(Regex("(用英语怎么说|用英文怎么说|英语怎么说|英文怎么说|怎么用英文说|的英文是什么|的英语是什么|英文是什么|英语是什么|用英文怎么写|的英文|的英语|英文|英语|翻译成英文|怎么翻译)[？?。!！]*$"), "")
            .trim(' ', '？', '?', '。', '，', ',', '“', '”', '"')

        return cleaned.takeIf { it.length in 1..8 && containsChinese(it) }
    }

    private fun containsChinese(text: String): Boolean =
        text.any { it in '\u4E00'..'\u9FFF' }
}
