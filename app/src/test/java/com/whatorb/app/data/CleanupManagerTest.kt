package com.whatorb.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupManagerTest {

    private val dayMs = 24L * 60L * 60L * 1000L

    @Test
    fun prunesExpiredUnstarredWordsWhileProtectingStarredWords() {
        val now = 1_750_000_000_000L
        val items = listOf(
            WordHistoryItem(1, "ephemeral", "短暂的", now - 2 * dayMs, starred = false),
            WordHistoryItem(2, "ubiquitous", "无处不在的", now - 10 * dayMs, starred = false),
            WordHistoryItem(3, "paradigm", "范式", now - 20 * dayMs, starred = true),
            WordHistoryItem(4, "mitigate", "缓和", now - 8 * dayMs, starred = false)
        )

        val (kept, removed) = CleanupManager.pruneExpiredItems(items, retentionDays = 7, nowMs = now)
        assertEquals(2, removed)
        assertEquals(listOf(1L, 3L), kept.map { it.id })
    }

    @Test
    fun retentionZeroDisablesAutoExpiration() {
        val now = 1_750_000_000_000L
        val items = listOf(
            WordHistoryItem(1, "old", "旧词", now - 100 * dayMs, starred = false)
        )

        val (kept, removed) = CleanupManager.pruneExpiredItems(items, retentionDays = 0, nowMs = now)
        assertEquals(0, removed)
        assertEquals(1, kept.size)
    }

    @Test
    fun formatsBytesHumanReadably() {
        assertEquals("512 B", CleanupManager.formatBytes(512))
        assertTrue(CleanupManager.formatBytes(2048).contains("KB"))
        assertTrue(CleanupManager.formatBytes(5 * 1024 * 1024).contains("MB"))
    }
}
