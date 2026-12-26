package com.whatorb.app.data

import com.whatorb.app.srs.SrsEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class HistoryArchiveTest {
    private val card = WordHistoryItem(87L, "entropy", "熵\tΔS\n<term> ＆ 🧊", 1_780_000_000_000,
        true, repetitions = 4, intervalDays = 17, easeFactor = 2.41f,
        nextReviewAt = 1_781_000_000_000, reviewCount = 8)

    private fun export(items: List<WordHistoryItem>, tsv: Boolean = false): String =
        ByteArrayOutputStream().also { HistoryArchive.write(items, it, tsv) }.toString("UTF-8")

    @Test
    fun portableBackupPreservesProgressAndUnicodeWithoutDeviceIds() {
        val backup = export(listOf(card))
        val rows = HistoryArchive.read(backup.byteInputStream())
        assertTrue(rows.hasProgress)
        assertEquals(card.copy(id = 0), rows.cards.single())
        val fields = JSONObject(backup.lines()[1]).keys().asSequence().toSet()
        assertEquals(setOf("query", "answer", "timestamp", "starred", "repetitions",
            "intervalDays", "easeFactor", "nextReviewAt", "reviewCount"), fields)
    }

    @Test
    fun legacyAnkiTextReadsStarsLineBreaksAndNoSchedule() {
        val data = "\uFEFFentropy\t熵<br>n.\tWhatOrb_Starred\r\nheat\t热量\tWhatOrb\r\n"
        val archive = HistoryArchive.readText(data)
        assertFalse(archive.hasProgress)
        assertEquals(listOf("熵\nn.", "热量"), archive.cards.map { it.answer })
        assertEquals(listOf(true, false), archive.cards.map { it.starred })
        assertTrue(archive.cards.all { it.nextReviewAt == 0L && it.reviewCount == 0 })
    }

    @Test
    fun ankiUsesThreeColumnsAndEscapesLiteralHtml() {
        val text = export(listOf(card), tsv = true)
        assertEquals(3, text.trim().split('\t').size)
        assertTrue(text.contains("熵 ΔS<br>&lt;term&gt;"))
        assertEquals(card.answer.replace('\t', ' '), HistoryArchive.readText(text).cards.single().answer)
    }

    @Test
    fun invalidInputsNeverProduceAPartialDeck() {
        val lines = export(listOf(card, card.copy(query = "pressure"))).lines()
        val malformed = listOf("", "word\tanswer\tother", lines.first(), lines.take(2).joinToString("\n"),
            "word\tanswer\tWhatOrb\nbroken", """{"format":"WhatOrb","version":2,"count":1}""" + "\n" + lines[1],
            lines.take(2).joinToString("\n") + "\n" + JSONObject(lines[2]).put("reviewCount", -1))
        malformed.forEach { assertTrue(runCatching { HistoryArchive.readText(it) }.isFailure) }
    }

    @Test
    fun largeDeckRoundTripsWithoutIntentText() {
        val items = List(2000) { card.copy(id = 0, query = "term$it", answer = "释义".repeat(128)) }
        val file = export(items)
        assertTrue(file.toByteArray().size > 1_000_000)
        assertEquals(items, HistoryArchive.readText(file).cards)
    }

    @Test
    fun reviewScopeMatchesTheVisibleList() {
        val other = card.copy(id = 2, query = "enthalpy", answer = "焓", starred = false)
        val words = listOf(card, other)
        val now = card.nextReviewAt + 1
        assertEquals(listOf(card), SrsEngine.getDueItems(HistoryPolicy.filter(words, true, ""), now))
        assertEquals(listOf(other), HistoryPolicy.filter(words, false, "焓"))
        assertTrue(HistoryPolicy.filter(words, true, "ENTHALPY").isEmpty())
        assertTrue(SrsEngine.getDueItems(HistoryPolicy.filter(words, true, "Entropy"), now - 2).isEmpty())
    }
}
