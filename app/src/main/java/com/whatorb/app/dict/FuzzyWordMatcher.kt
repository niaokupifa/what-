package com.whatorb.app.dict

import kotlin.math.abs
import kotlin.math.min

/**
 * Fast offline spell-correction matcher using bounded Levenshtein distance.
 * Recovers misspelled typed words or minor OCR glitches (e.g. "ubiqitous" -> "ubiquitous").
 */
object FuzzyWordMatcher {

    fun bestMatches(
        query: String,
        candidates: List<String>,
        maxDistance: Int = 2,
        limit: Int = 3
    ): List<String> {
        val target = query.trim().lowercase()
        if (target.length < 3) return emptyList()
        val allowed = if (target.length <= 4) 1 else maxDistance

        return candidates
            .asSequence()
            .filter { abs(it.length - target.length) <= allowed }
            .map { cand -> cand to editDistance(target, cand.lowercase()) }
            .filter { (_, d) -> d in 1..allowed }
            .sortedWith(compareBy<Pair<String, Int>> { it.second }.thenBy { abs(it.first.length - target.length) })
            .map { it.first }
            .distinct()
            .take(limit)
            .toList()
    }

    internal fun editDistance(a: String, b: String): Int {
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
