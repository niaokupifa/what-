package com.whatorb.app.dict

import kotlin.math.abs
import kotlin.math.min

/**
 * Fast offline spell-correction matcher using bounded Levenshtein distance.
 * Recovers misspelled typed words or minor OCR glitches (e.g. "ubiqitous" -> "ubiquitous").
 */
object FuzzyWordMatcher {

    private const val RESULT_LIMIT = 4
    private const val BATCH_SIZE = 800
    private val plainWord = Regex("[a-z]{3,48}")

    // Check the whole word using the dictionary's primary key first. Restricting the
    // first letters before this pass would lose corrections like "ntropy" -> "entropy".
    internal fun candidates(
        term: String,
        query: (sql: String, args: Array<String>) -> List<String>
    ): List<String> {
        if (!plainWord.matches(term)) return emptyList()
        fun rank(words: List<String>): List<String> {
            val placeholders = List(words.size) { "?" }.joinToString(",")
            return query(
                "SELECT sw FROM entries WHERE sw IN ($placeholders) ORDER BY rank DESC, sw LIMIT $RESULT_LIMIT",
                words.toTypedArray()
            )
        }

        // A long word can exceed SQLite's parameter limit. Each batch contributes at
        // most four hits, which we rank together once more if there are multiple batches.
        val batches = singleEdits(term).chunked(BATCH_SIZE)
        val hits = batches.flatMap(::rank)
        if (hits.isNotEmpty()) return if (batches.size == 1) hits else rank(hits)
        if (term.length <= 4) return emptyList()

        // Only the two-edit fallback uses a prefix scan. Android rawQuery binds
        // selectionArgs as text, so compare length() against explicit integers.
        fun fetch(prefix: String, core: Boolean): List<String> {
            val upper = prefix.dropLast(1) + (prefix.last() + 1)
            val filter = if (core) "rank > 0 AND " else ""
            val sql = "SELECT sw FROM entries WHERE ${filter}sw >= ? AND sw < ? " +
                "AND length(sw) BETWEEN CAST(? AS INTEGER) AND CAST(? AS INTEGER) LIMIT 600"
            return query(sql, arrayOf(prefix, upper, (term.length - 2).toString(), (term.length + 2).toString()))
        }

        val core = fetch(term.take(2), core = true).toMutableSet()
        if (core.size < 60) core.addAll(fetch(term.take(1), core = true))
        return bestMatches(term, core.toList(), limit = RESULT_LIMIT).ifEmpty {
            bestMatches(term, fetch(term.take(3), core = false), limit = RESULT_LIMIT)
        }
    }

    private fun singleEdits(term: String): Set<String> = buildSet {
        for (i in 0..term.length) {
            val left = term.substring(0, i)
            val right = term.substring(i)
            for (letter in 'a'..'z') add(left + letter + right)
            if (right.isEmpty()) continue

            val tail = right.substring(1)
            add(left + tail)
            for (letter in 'a'..'z') {
                if (letter != right[0]) add(left + letter + tail)
            }
            if (right.length > 1 && right[0] != right[1]) {
                add(left + right[1] + right[0] + right.substring(2))
            }
        }
    }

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
