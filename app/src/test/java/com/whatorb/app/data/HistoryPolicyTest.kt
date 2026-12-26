package com.whatorb.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
            items = HistoryPolicy.retain(HistoryPolicy.upsert(items, "query$i", "answer", i))
        }
        assertEquals(121, items.size)
        assertEquals(saved, items.last())
        assertEquals("query301", items.first().query)
        assertEquals("query182", items[119].query)
        val updated = HistoryPolicy.retain(HistoryPolicy.upsert(items, " Entropy ", "new", 400))
        assertEquals(121, updated.size)
        assertEquals(saved.copy(query = "Entropy", answer = "new", timestamp = 400), updated.first())
    }

    @Test
    fun evenAnEntireDeckOfFavouritesIsPreserved() {
        val all = List(150) { saved.copy(id = it.toLong(), query = "word$it") }
        assertEquals(all, HistoryPolicy.retain(all))
        assertSame(all, HistoryPolicy.upsert(all, " ", "ignored", 300))
    }

    @Test
    fun sameMillisecondAndSameSentencePrefixDoNotMergeTwoCards() {
        val prefix = "This text shares the first sixty-four characters with another sentence. "
        val first = HistoryPolicy.upsert(emptyList(), prefix + "one", "1", 10)
        val both = HistoryPolicy.upsert(first, prefix + "two", "2", 10)
        assertEquals(2, both.distinctBy { it.id }.size)
    }
}
