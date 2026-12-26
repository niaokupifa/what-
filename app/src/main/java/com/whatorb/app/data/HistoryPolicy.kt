package com.whatorb.app.data

internal object HistoryPolicy {
    const val MAX_RECENT = 120

    /** History is newest first. A favourite never competes for a recent-history slot. */
    fun retain(items: List<WordHistoryItem>): List<WordHistoryItem> {
        if (items.size <= MAX_RECENT) return items
        var recent = 0
        return items.filter { it.starred || ++recent <= MAX_RECENT }
    }

    fun upsert(
        items: List<WordHistoryItem>,
        query: String,
        answer: String,
        now: Long
    ): List<WordHistoryItem> {
        val word = query.trim()
        val text = answer.trim()
        if (word.isEmpty() || text.isEmpty()) return items
        val previous = items.firstOrNull { it.query.equals(word, ignoreCase = true) }
        val current = if (previous != null) {
            previous.copy(query = word, answer = text, timestamp = now)
        } else {
            // Two entry points can complete in the same millisecond.
            var id = now
            while (items.any { it.id == id }) id++
            WordHistoryItem(id, word, text, now)
        }
        return buildList {
            add(current)
            items.filterNotTo(this) { it.query.equals(word, ignoreCase = true) }
        }
    }
}
