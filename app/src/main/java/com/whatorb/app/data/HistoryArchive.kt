package com.whatorb.app.data

import com.whatorb.app.srs.SrsEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.io.StringReader

/** A portable vocabulary backup. It never reads provider settings, credentials or device IDs. */
internal object HistoryArchive {
    private const val FORMAT = "WhatOrb"
    private const val VERSION = 1
    private const val MAX_CHARS = 24 * 1024 * 1024
    private const val MAX_FIELD = 256 * 1024
    private const val MAX_ROWS = 50_000

    data class Snapshot(val cards: List<WordHistoryItem>, val hasProgress: Boolean)

    fun write(items: List<WordHistoryItem>, output: OutputStream, anki: Boolean) {
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            var chars = 0L
            fun line(value: String) {
                chars += value.length + 1
                if (!anki && chars > MAX_CHARS) throw IOException("备份文件过大")
                writer.write(value)
                writer.write("\n")
            }
            if (!anki) {
                require(items.size <= MAX_ROWS)
                line(JSONObject().put("format", FORMAT).put("version", VERSION)
                    .put("count", items.size).toString())
            }
            for (card in items) {
                if (anki) {
                    line(SrsEngine.ankiRow(card))
                } else {
                    validate(card)
                    line(JSONObject().apply {
                        put("query", card.query)
                        put("answer", card.answer)
                        put("timestamp", card.timestamp)
                        put("starred", card.starred)
                        put("repetitions", card.repetitions)
                        put("intervalDays", card.intervalDays)
                        put("easeFactor", card.easeFactor.toDouble())
                        put("nextReviewAt", card.nextReviewAt)
                        put("reviewCount", card.reviewCount)
                    }.toString())
                }
            }
        }
    }

    fun read(input: InputStream): Snapshot =
        java.io.InputStreamReader(input, Charsets.UTF_8.newDecoder()).use { read(it) }

    fun readText(text: String) = read(StringReader(text))

    // Bound even a file with no line breaks. Reject incomplete files before writing to SQLite.
    private fun read(source: Reader): Snapshot {
        val reader = BufferedReader(object : java.io.FilterReader(source) {
            private var remaining = MAX_CHARS
            override fun read(buf: CharArray, off: Int, len: Int): Int {
                val n = super.read(buf, off, len)
                if (n > 0) {
                    remaining -= n
                    require(remaining >= 0) { "文件过大" }
                }
                return n
            }
        })
        val first = requireNotNull(reader.readLine()).removePrefix("\uFEFF")
        val isBackup = first.startsWith("{") && !first.contains('\t')
        val count = if (isBackup) {
            val header = JSONObject(first)
            require(header.getString("format") == FORMAT && header.getInt("version") == VERSION)
            header.getInt("count").also { require(it in 1..MAX_ROWS) }
        } else null
        val rows = ArrayList<WordHistoryItem>()
        var line: String? = if (isBackup) reader.readLine() else first
        val now = System.currentTimeMillis()
        while (line != null) {
            if (line.isNotBlank()) {
                require(rows.size < MAX_ROWS)
                val card = if (isBackup) fromJson(JSONObject(line)) else fromTsv(line, now - rows.size)
                rows.add(card)
            }
            line = reader.readLine()
        }
        require(rows.isNotEmpty() && (count == null || rows.size == count))
        return Snapshot(rows, isBackup)
    }

    private fun fromTsv(line: String, time: Long): WordHistoryItem {
        val fields = line.split('\t')
        require(fields.size == 3 && fields[2].trim() in setOf("WhatOrb", "WhatOrb_Starred"))
        fun unpack(s: String) = s.replace("<br>", "\n").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&amp;", "&").trim()
        return validate(WordHistoryItem(
            0, unpack(fields[0]), unpack(fields[1]), time, fields[2].trim() == "WhatOrb_Starred"
        ))
    }

    private fun fromJson(o: JSONObject, old: Boolean = false): WordHistoryItem {
        require(o.get("query") is String && o.get("answer") is String)
        return validate(WordHistoryItem(
            id = 0,
            query = o.getString("query").trim(),
            answer = o.getString("answer"),
            timestamp = o.getLong("timestamp"),
            starred = if (old) o.optBoolean("starred", false) else o.getBoolean("starred"),
            repetitions = if (old) o.optInt("repetitions", 0) else o.getInt("repetitions"),
            intervalDays = if (old) o.optInt("intervalDays", 0) else o.getInt("intervalDays"),
            easeFactor = (if (old) o.optDouble("easeFactor", 2.5) else o.getDouble("easeFactor")).toFloat(),
            nextReviewAt = if (old) o.optLong("nextReviewAt", 0L) else o.getLong("nextReviewAt"),
            reviewCount = if (old) o.optInt("reviewCount", 0) else o.getInt("reviewCount")
        ))
    }

    private fun validate(card: WordHistoryItem): WordHistoryItem {
        require(card.query.isNotBlank() && card.query.length <= MAX_FIELD && '\u0000' !in card.query)
        require(card.answer.isNotBlank() && card.answer.length <= MAX_FIELD && '\u0000' !in card.answer)
        require(card.timestamp >= 0 && card.nextReviewAt >= 0)
        require(card.repetitions in 0 until Int.MAX_VALUE && card.reviewCount in 0 until Int.MAX_VALUE)
        require(card.intervalDays in 0 until Int.MAX_VALUE && card.easeFactor in 1.0f..5.0f)
        return card
    }

    fun legacy(raw: String): List<WordHistoryItem> {
        val rows = JSONArray(raw)
        return List(rows.length()) { i -> fromJson(rows.getJSONObject(i), old = true) }
    }
}
