package com.whatorb.app.lens

import com.whatorb.app.dict.BuiltInDictionary
import com.whatorb.app.dict.DictEntry
import com.whatorb.app.dict.WordQueryParser

data class XRayWordHit(
    val surface: String,
    val entry: DictEntry,
    val difficultyScore: Int
)

data class SentenceXRayReport(
    val originalText: String,
    val wordCount: Int,
    val hardWords: List<XRayWordHit>,
    val syntaxHints: List<String>,
    val elapsedMs: Long
)

/**
 * Offline graduate-level Sentence X-Ray engine.
 * Scans any boxed or pasted English sentence/paragraph in milliseconds to highlight
 * 考研/GRE/IELTS/TOEFL/CET-6 vocabulary and detect key grammatical clause markers.
 */
object SentenceXRayAnalyzer {

    private val WORD_REGEX = Regex("[A-Za-z]+(?:['-][A-Za-z]+)*")

    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "with", "from", "this", "have", "are", "was", "were",
        "been", "being", "has", "had", "not", "but", "you", "your", "they", "their", "them",
        "she", "her", "his", "him", "its", "our", "out", "into", "over", "about", "after",
        "before", "will", "would", "can", "could", "should", "may", "might", "must", "shall",
        "who", "whom", "whose", "which", "what", "when", "where", "why", "how", "all", "any",
        "some", "more", "most", "much", "many", "very", "just", "only", "also", "than", "then",
        "there", "here", "these", "those", "such", "one", "two", "three", "first", "other",
        "new", "old", "good", "bad", "big", "small", "make", "made", "take", "took", "give",
        "gave", "come", "came", "know", "knew", "think", "thought", "see", "saw", "want",
        "use", "used", "find", "found", "tell", "told", "work", "call", "try", "ask", "need",
        "feel", "become", "leave", "put", "mean", "keep", "let", "begin", "seem", "help",
        "show", "hear", "play", "run", "move", "live", "believe", "bring", "happen", "write",
        "sit", "stand", "lose", "pay", "meet", "include", "continue", "set", "learn", "change",
        "lead", "understand", "watch", "follow", "stop", "create", "speak", "read", "allow",
        "add", "spend", "grow", "open", "walk", "win", "offer", "remember", "love", "consider",
        "appear", "buy", "wait", "serve", "die", "send", "expect", "build", "stay", "fall",
        "cut", "reach", "kill", "remain", "people", "time", "year", "way", "day", "man",
        "thing", "woman", "life", "child", "world", "school", "state", "family", "student",
        "group", "country", "problem", "hand", "part", "place", "case", "week", "company",
        "system", "program", "question", "number", "night", "point", "home", "water", "room",
        "mother", "area", "money", "story", "fact", "month", "lot", "right", "study", "book",
        "eye", "job", "word", "business", "issue", "side", "kind", "head", "house", "service",
        "friend", "father", "power", "hour", "game", "line", "end", "member", "law", "car",
        "city", "name", "because", "while", "during", "through", "between", "under", "again",
        "further", "once", "both", "each", "few", "own", "same", "too", "does", "did", "doing"
    )

    private val CLAUSE_RULES: List<Pair<Regex, String>> = listOf(
        Regex("\\b(although|though|even though|albeit|notwithstanding)\\b", RegexOption.IGNORE_CASE) to "让步状语从句（转折核心在主句）",
        Regex("\\b(whereas|while|conversely|nonetheless|nevertheless|however)\\b", RegexOption.IGNORE_CASE) to "对比/转折逻辑关系",
        Regex("\\b(which|whom|whose|whereby|wherein)\\b", RegexOption.IGNORE_CASE) to "定语从句（修饰前面先行词）",
        Regex("\\b(whether|provided that|unless|insofar as|as long as)\\b", RegexOption.IGNORE_CASE) to "条件/宾语从句结构",
        Regex("\\b(because|since|given that|inasmuch as|owing to|due to)\\b", RegexOption.IGNORE_CASE) to "原因状语结构",
        Regex("\\b(therefore|consequently|thus|hence|accordingly)\\b", RegexOption.IGNORE_CASE) to "因果结论引导词",
        Regex("\\b(not only|rather than|as well as|instead of)\\b", RegexOption.IGNORE_CASE) to "并列/递进/取舍结构",
        Regex("\\b(is|are|was|were|been|be)\\s+[a-z]+ed\\b", RegexOption.IGNORE_CASE) to "疑似被动语态结构"
    )

    fun isSentence(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        if (WORD_REGEX.findAll(trimmed).take(4).count() < 4) return false
        val term = WordQueryParser.extractLookupTerm(trimmed)
        // "What does entropy mean?" and "how to pronounce take off" are word requests.
        return term == null || WORD_REGEX.findAll(term).take(4).count() == 4
    }

    fun analyzeOffline(text: String, dictionary: BuiltInDictionary): SentenceXRayReport {
        val start = System.currentTimeMillis()
        val tokens = WORD_REGEX.findAll(text).map { it.value }.toList()
        val seen = HashSet<String>()
        val hits = ArrayList<XRayWordHit>()

        for (rawToken in tokens) {
            val lower = rawToken.lowercase().trim('\'', '-')
            if (lower.length < 4 || lower in STOP_WORDS || !seen.add(lower)) continue

            val pair = dictionary.lookup(lower) ?: continue
            val entry = pair.second ?: pair.first
            val score = scoreDifficulty(entry)
            if (score >= 2) {
                hits.add(XRayWordHit(rawToken, entry, score))
            }
        }

        val ranked = hits
            .distinctBy { it.entry.word.lowercase() }
            .sortedByDescending { it.difficultyScore }
            .take(8)

        val hints = detectSyntaxHints(text)
        return SentenceXRayReport(
            originalText = text.trim(),
            wordCount = tokens.size,
            hardWords = ranked,
            syntaxHints = hints,
            elapsedMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        )
    }

    internal fun scoreDifficulty(entry: DictEntry): Int {
        val tags = entry.tag.split(' ').filter { it.isNotBlank() }.toSet()
        var score = 0
        if ("gre" in tags) score += 6
        if ("ky" in tags) score += 5
        if ("toefl" in tags) score += 4
        if ("ielts" in tags) score += 4
        if ("cet6" in tags) score += 3
        if (entry.collins in 1..2) score += 2
        if (entry.word.length >= 9 && score == 0) score += 2
        // Penalize elementary-only words unless also in high-level exams
        if (("zk" in tags || "gk" in tags) && "gre" !in tags && "ky" !in tags && "ielts" !in tags && "toefl" !in tags) {
            score = (score - 3).coerceAtLeast(0)
        }
        return score
    }

    internal fun detectSyntaxHints(text: String): List<String> {
        val found = ArrayList<String>()
        for ((regex, desc) in CLAUSE_RULES) {
            val m = regex.find(text)
            if (m != null) {
                found.add("「${m.value}」→ $desc")
            }
        }
        return found.take(4)
    }

    fun formatReport(report: SentenceXRayReport): String {
        val sb = StringBuilder()
        sb.append("共 ${report.wordCount} 词")
        if (report.hardWords.isNotEmpty()) {
            sb.append(" · 检出 ${report.hardWords.size} 个核心难词\n")
            for (hit in report.hardWords) {
                val e = hit.entry
                val badges = BuiltInDictionary.buildBadges(e).take(3).joinToString("·")
                val shortCn = e.translation.lines().firstOrNull().orEmpty().take(36)
                sb.append("\n• ").append(e.word)
                if (e.phonetic.isNotBlank()) {
                    sb.append(" /").append(e.phonetic.replace("^", "ɡ")).append("/")
                }
                if (badges.isNotBlank()) {
                    sb.append(" [").append(badges).append("]")
                }
                sb.append("\n  ").append(shortCn)
            }
        } else {
            sb.append(" · 未检出超纲难词")
        }

        if (report.syntaxHints.isNotEmpty()) {
            sb.append("\n\n句法结构线索：")
            for (hint in report.syntaxHints) {
                sb.append("\n▸ ").append(hint)
            }
        }
        return sb.toString().trim()
    }
}
