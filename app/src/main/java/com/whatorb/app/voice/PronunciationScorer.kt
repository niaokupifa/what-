package com.whatorb.app.voice

import kotlin.math.max
import kotlin.math.min

data class PronunciationResult(
    val score: Int,
    val grade: String,
    val feedback: String
)

/**
 * Lightweight on-device pronunciation shadowing scorer comparing spoken recognition text
 * against the target English word or sentence.
 */
object PronunciationScorer {

    fun score(target: String, spoken: String): PronunciationResult {
        val cleanTarget = normalize(target)
        val cleanSpoken = normalize(spoken)

        if (cleanTarget.isEmpty() || cleanSpoken.isEmpty()) {
            return PronunciationResult(0, "未识别", "没有听到清晰的英文发音，请靠近麦克风重试")
        }

        val distance = levenshtein(cleanTarget, cleanSpoken)
        val maxLen = max(cleanTarget.length, cleanSpoken.length)
        val similarity = (1.0 - distance.toDouble() / maxLen.toDouble()).coerceIn(0.0, 1.0)
        val score = (similarity * 100.0).toInt().coerceIn(0, 100)

        val (grade, tip) = when {
            score >= 92 -> "S · 高度匹配" to "识别文本与目标接近。可再听原音，对照重音和节奏。"
            score >= 78 -> "A · 大致匹配" to "整体很棒，注意重音和尾音收口会更地道"
            score >= 60 -> "B · 部分匹配" to "再听一遍原音并放慢语速跟读一次"
            else -> "继续加油" to "识别结果与目标词偏差较大，建议先点「发音」再跟读"
        }

        return PronunciationResult(
            score = score,
            grade = grade,
            feedback = "识别匹配度：$score/100（$grade）\n目标：$target\n识别：$spoken\n建议：$tip\n只比较识别文本，不评判音素或口音。"
        )
    }

    private fun normalize(s: String): String =
        s.lowercase().replace(Regex("[^a-z\\s]"), "").replace(Regex("\\s+"), " ").trim()

    internal fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }
}
