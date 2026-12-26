package com.whatorb.app.data

internal object HistoryPolicy {
    const val MAX_RECENT = 120

    /** History is newest first. A favourite never competes for a recent-history slot. */
    fun retain(items: List<WordHistoryItem>): List<WordHistoryItem> {
        if (items.size <= MAX_RECENT) return items
        var recent = 0
        return items.filter { it.starred || ++recent <= MAX_RECENT }
    }

    fun filter(items: List<WordHistoryItem>, stars: Boolean, query: String): List<WordHistoryItem> {
        val text = query.trim()
        if (text.isEmpty() && !stars) return items
        return items.filter { item ->
            (!stars || item.starred) && (text.isEmpty() ||
                item.query.contains(text, ignoreCase = true) || item.answer.contains(text, ignoreCase = true))
        }
    }

    /** Use the full term for lookup, migration and duplicate detection during restore. */
    fun termKey(query: String): String = query.trim().lowercase()
}
