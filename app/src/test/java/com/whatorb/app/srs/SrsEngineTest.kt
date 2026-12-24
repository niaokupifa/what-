package com.whatorb.app.srs

import com.whatorb.app.data.WordHistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SrsEngineTest {

    @Test
    fun progressesSm2IntervalsAndResetsOnLapse() {
        val now = 1_750_000_000_000L
        var item = WordHistoryItem(1, "ephemeral", "短暂的", now)

        item = SrsEngine.applyReview(item, ReviewQuality.EASY, now)
        assertEquals(1, item.repetitions)
        assertEquals(1, item.intervalDays)

        item = SrsEngine.applyReview(item, ReviewQuality.EASY, now)
        assertEquals(2, item.repetitions)
        assertEquals(6, item.intervalDays)

        item = SrsEngine.applyReview(item, ReviewQuality.EASY, now)
        assertEquals(3, item.repetitions)
        assertTrue(item.intervalDays >= 15)
        assertTrue(SrsEngine.masteryLabel(item).contains("已掌握"))

        // Lapse resets repetitions cleanly
        item = SrsEngine.applyReview(item, ReviewQuality.FORGOT, now)
        assertEquals(0, item.repetitions)
        assertEquals(0, item.intervalDays)
        assertEquals(now + 10 * 60 * 1000L, item.nextReviewAt)
    }

    @Test
    fun filtersDueItemsAndExportsAnkiTsv() {
        val now = 1_750_000_000_000L
        val items = listOf(
            WordHistoryItem(1, "ubiquitous", "无处不在的\nadj.", now, starred = true, nextReviewAt = 0L),
            WordHistoryItem(2, "paradigm", "范式", now, starred = false, nextReviewAt = now + 86_400_000L)
        )

        val due = SrsEngine.getDueItems(items, now)
        assertEquals(listOf(1L), due.map { it.id })

        val tsv = SrsEngine.exportAnkiTsv(items)
        assertTrue(tsv.contains("ubiquitous\t无处不在的<br>adj.\tWhatOrb_Starred"))
    }
}
