package com.whatorb.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class HistoryPolicyTest {
    private val saved = WordHistoryItem(
        1, "entropy", "熵", 1, starred = true, repetitions = 3,
        intervalDays = 16, easeFactor = 2.6f, nextReviewAt = 42_000, reviewCount = 5
    )

    @Test
    fun oldFavouritesAndReviewProgressSurviveHundredsOfNewLookups() {
        var items = listOf(saved)
        for (i in 2L..301L) {
            val latest = WordHistoryItem(i, "query$i", "answer", i)
            items = HistoryPolicy.retain(listOf(latest) + items)
        }
        assertEquals(121, items.size)
        assertEquals(saved, items.last())
        assertEquals("query301", items.first().query)
        assertEquals("query182", items[119].query)
    }

    @Test
    fun evenAnEntireDeckOfFavouritesIsPreserved() {
        val all = List(150) { saved.copy(id = it.toLong(), query = "word$it") }
        assertEquals(all, HistoryPolicy.retain(all))
        assertEquals(all, HistoryPolicy.filter(all, true, ""))
    }

    @Test
    fun keysIgnoreOuterSpacesAndCaseButKeepTheWholeSentence() {
        val prefix = "This text shares the first sixty-four characters with another sentence. "
        assertEquals("entropy", HistoryPolicy.termKey(" Entropy "))
        assertNotEquals(HistoryPolicy.termKey(prefix + "one"), HistoryPolicy.termKey(prefix + "two"))
    }
}
