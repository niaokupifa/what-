package com.whatorb.app.srs

import com.whatorb.app.data.WordHistoryItem
import kotlin.math.roundToInt

enum class ReviewQuality {
    FORGOT,
    HARD,
    EASY
}

/**
 * Ebbinghaus / SM-2 Spaced Repetition Engine.
 * Schedules optimal memory review intervals for every looked-up word and exports Anki decks.
 */
object SrsEngine {

    private const val MINUTE_MS = 60L * 1000L
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun applyReview(
        item: WordHistoryItem,
        quality: ReviewQuality,
        nowMs: Long = System.currentTimeMillis()
    ): WordHistoryItem {
        return when (quality) {
            ReviewQuality.FORGOT -> {
                val newEase = (item.easeFactor - 0.25f).coerceAtLeast(1.3f)
                item.copy(
                    repetitions = 0,
                    intervalDays = 0,
                    easeFactor = newEase,
                    nextReviewAt = nowMs + 10L * MINUTE_MS,
                    reviewCount = item.reviewCount + 1
                )
            }
            ReviewQuality.HARD -> {
                val nextReps = (item.repetitions + 1).coerceAtLeast(1)
                val nextInterval = when (item.intervalDays) {
                    0 -> 1
                    1 -> 2
                    else -> (item.intervalDays * 1.3f).roundToInt().coerceAtLeast(item.intervalDays + 1)
                }
                val newEase = (item.easeFactor - 0.08f).coerceAtLeast(1.3f)
                item.copy(
                    repetitions = nextReps,
                    intervalDays = nextInterval,
                    easeFactor = newEase,
                    nextReviewAt = nowMs + nextInterval * DAY_MS,
                    reviewCount = item.reviewCount + 1
                )
            }
            ReviewQuality.EASY -> {
                val nextReps = item.repetitions + 1
                val nextInterval = when (nextReps) {
                    1 -> 1
                    2 -> 6
                    else -> (item.intervalDays.coerceAtLeast(1) * item.easeFactor).roundToInt().coerceAtLeast(7)
                }
                val newEase = (item.easeFactor + 0.12f).coerceAtMost(3.2f)
                item.copy(
                    repetitions = nextReps,
                    intervalDays = nextInterval,
                    easeFactor = newEase,
                    nextReviewAt = nowMs + nextInterval * DAY_MS,
                    reviewCount = item.reviewCount + 1
                )
            }
        }
    }

    fun getDueItems(
        items: List<WordHistoryItem>,
        nowMs: Long = System.currentTimeMillis()
    ): List<WordHistoryItem> {
        return items
            .filter { it.nextReviewAt <= nowMs }
            .sortedWith(
                compareByDescending<WordHistoryItem> { it.starred }
                    .thenBy { it.nextReviewAt }
                    .thenByDescending { it.timestamp }
            )
    }

    fun masteryLabel(item: WordHistoryItem): String = when {
        item.intervalDays >= 14 -> "已掌握 · 间隔${item.intervalDays}天"
        item.repetitions >= 2 -> "巩固中 · 间隔${item.intervalDays}天"
        item.reviewCount > 0 -> "初记中"
        else -> "待首轮记忆"
    }

    fun countMastered(items: List<WordHistoryItem>): Int =
        items.count { it.intervalDays >= 14 }

    /**
     * Generates a clean Anki-importable TSV (Tab-Separated Values) text deck.
     */
    fun exportAnkiTsv(items: List<WordHistoryItem>): String {
        val sb = StringBuilder()
        for (item in items) {
            val front = item.query.replace("\t", " ").replace("\n", " ").trim()
            val back = item.answer.replace("\t", " ").replace("\n", "<br>").trim()
            val tag = if (item.starred) "WhatOrb_Starred" else "WhatOrb"
            if (front.isNotEmpty() && back.isNotEmpty()) {
                sb.append(front).append('\t').append(back).append('\t').append(tag).append('\n')
            }
        }
        return sb.toString()
    }
}
