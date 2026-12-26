package com.whatorb.app.data

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.whatorb.app.R
import com.whatorb.app.srs.ReviewQuality
import com.whatorb.app.srs.SrsEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** The three lookup surfaces share one database. Only the deck screen and export read all cards. */
internal class HistoryStore(private val app: Application) :
    SQLiteOpenHelper(app, "vocabulary.db", null, 1) {

    data class Counts(val total: Int, val starred: Int)
    data class Due(val count: Int, val first: WordHistoryItem?)
    data class Imported(val added: Int, val duplicates: Int, val full: Int)

    private val prefs = app.getSharedPreferences("what_orb_prefs", Context.MODE_PRIVATE)
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE cards (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            term_key TEXT NOT NULL UNIQUE,
            term TEXT NOT NULL, answer TEXT NOT NULL, looked_at INTEGER NOT NULL,
            starred INTEGER NOT NULL, repetitions INTEGER NOT NULL, interval_days INTEGER NOT NULL,
            ease REAL NOT NULL, next_review INTEGER NOT NULL, reviews INTEGER NOT NULL
        )""")
        db.execSQL("CREATE INDEX recent ON cards(starred,looked_at DESC,id DESC)")
        db.execSQL("CREATE INDEX due ON cards(starred DESC,next_review,looked_at DESC,id DESC)")

        // SQLiteOpenHelper runs onCreate in a transaction. An invalid legacy record aborts
        // migration; never turn a decode failure into an empty, successfully migrated deck.
        val raw = prefs.getString(LEGACY, null) ?: return
        val items = HistoryArchive.legacy(raw)
        for (item in HistoryPolicy.retain(items).asReversed()) db.insertCard(item)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // This callback runs only after the migration transaction has committed.
        if (!db.isReadOnly && prefs.contains(LEGACY)) prefs.edit().remove(LEGACY).apply()
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw SQLiteException("Unsupported vocabulary schema $oldVersion -> $newVersion")
    }

    private suspend fun <T> read(fallback: T, action: SQLiteDatabase.() -> T): T = withContext(Dispatchers.IO) {
        try {
            writableDatabase.action()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A full disk or unreadable old deck must not take down dictionary lookups.
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(app, R.string.history_unavailable, Toast.LENGTH_LONG).show()
            }
            fallback
        }
    }

    private suspend fun <T> write(fallback: T, action: SQLiteDatabase.() -> T): T = read(fallback) {
        beginTransaction()
        val result = try {
            val value = action()
            setTransactionSuccessful()
            value
        } finally {
            endTransaction()
        }
        revision.update { it + 1 }
        result
    }

    suspend fun list(): List<WordHistoryItem> = read(emptyList()) {
        rawQuery("SELECT $COLUMNS FROM cards ORDER BY looked_at DESC,id DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(c.card()) }
        }
    }

    suspend fun counts() = read(Counts(0, 0)) {
        rawQuery("SELECT count(*),coalesce(sum(starred),0) FROM cards", null).use {
            it.moveToFirst()
            Counts(it.getInt(0), it.getInt(1))
        }
    }

    suspend fun find(query: String): WordHistoryItem? = read(null) { byTerm(query) }

    suspend fun recentTerms(): List<String> = read(emptyList()) {
        rawQuery("""SELECT term FROM cards WHERE length(term) BETWEEN 2 AND 24
            AND instr(term, char(10)) = 0 ORDER BY looked_at DESC,id DESC LIMIT 5""", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
    }

    suspend fun due(now: Long = System.currentTimeMillis()): Due = read(Due(0, null)) {
        val sql = """SELECT $COLUMNS,(SELECT count(*) FROM cards WHERE next_review<=?)
            FROM cards WHERE next_review<=?
            ORDER BY starred DESC,next_review,looked_at DESC,id DESC LIMIT 1"""
        rawQuery(sql, arrayOf(now.toString(), now.toString())).use { c ->
            if (c.moveToFirst()) Due(c.getInt(10), c.card()) else Due(0, null)
        }
    }

    suspend fun remember(query: String, answer: String, now: Long = System.currentTimeMillis()): WordHistoryItem? {
        val term = query.trim()
        val text = answer.trim()
        if (term.isEmpty() || text.isEmpty()) return null
        return write(null) {
            val old = byTerm(term)
            if (old == null) {
                val item = WordHistoryItem(0L, term, text, now)
                val id = insertCard(item)
                trimRecent()
                item.copy(id = id)
            } else {
                val updated = old.copy(query = term, answer = text, timestamp = now)
                update("cards", ContentValues().apply {
                    put("term", term)
                    put("answer", text)
                    put("looked_at", now)
                }, "id=?", arrayOf(old.id.toString()))
                updated
            }
        }
    }

    suspend fun setStar(id: Long, starred: Boolean): Boolean = write(false) {
        val changed = update("cards", ContentValues().apply { put("starred", starred) },
            "id=?", arrayOf(id.toString())) == 1
        if (changed && !starred) trimRecent()
        changed
    }

    suspend fun review(id: Long, grade: ReviewQuality, now: Long = System.currentTimeMillis()): WordHistoryItem? =
        write(null) {
            val item = rawQuery("SELECT $COLUMNS FROM cards WHERE id=? AND next_review<=?",
                arrayOf(id.toString(), now.toString())).use { c ->
                if (!c.moveToFirst()) return@write null
                c.card()
            }
            val next = SrsEngine.applyReview(item, grade, now)
            update("cards", next.schedule(), "id=?", arrayOf(id.toString()))
            next
        }

    suspend fun remove(id: Long) = write(false) { delete("cards", "id=?", arrayOf(id.toString())) == 1 }

    suspend fun clearRecent(): Int = write(-1) { delete("cards", "starred=0", null) }

    suspend fun prune(days: Int, now: Long): Int {
        if (days <= 0) return 0
        val cutoff = now - days * 86_400_000L
        return write(0) { delete("cards", "starred=0 AND looked_at<?", arrayOf(cutoff.toString())) }
    }

    /** Merge-only import. No replacement, eviction of local records or partially restored decks. */
    suspend fun restore(cards: List<WordHistoryItem>): Imported? = write(null) {
        var slots = HistoryPolicy.MAX_RECENT - rawQuery(
            "SELECT count(*) FROM cards WHERE starred=0", null
        ).use { it.moveToFirst(); it.getInt(0) }
        var added = 0
        var duplicates = 0
        var full = 0
        val keys = rawQuery("SELECT term_key FROM cards", null).use { c ->
            HashSet<String>().apply { while (c.moveToNext()) add(c.getString(0)) }
        }
        val accepted = ArrayList<WordHistoryItem>()
        for (item in cards) {
            val key = HistoryPolicy.termKey(item.query)
            when {
                key in keys -> duplicates++
                !item.starred && slots <= 0 -> full++
                else -> {
                    if (!item.starred) slots--
                    keys.add(key)
                    accepted.add(item)
                }
            }
        }
        for (item in accepted.asReversed()) {
            insertCard(item)
            added++
        }
        Imported(added, duplicates, full)
    }

    private fun SQLiteDatabase.byTerm(word: String): WordHistoryItem? =
        rawQuery("SELECT $COLUMNS FROM cards WHERE term_key=?", arrayOf(HistoryPolicy.termKey(word))).use {
            if (it.moveToFirst()) it.card() else null
        }

    private fun SQLiteDatabase.trimRecent() {
        execSQL("""DELETE FROM cards WHERE id IN (SELECT id FROM cards WHERE starred=0
            ORDER BY looked_at DESC,id DESC LIMIT -1 OFFSET ${HistoryPolicy.MAX_RECENT})""")
    }

    private fun SQLiteDatabase.insertCard(item: WordHistoryItem): Long =
        insertOrThrow("cards", null, item.schedule().apply {
            put("term_key", HistoryPolicy.termKey(item.query))
            put("term", item.query.trim())
            put("answer", item.answer)
            put("looked_at", item.timestamp)
            put("starred", item.starred)
        })

    private fun WordHistoryItem.schedule() = ContentValues().apply {
        put("repetitions", repetitions)
        put("interval_days", intervalDays)
        put("ease", easeFactor)
        put("next_review", nextReviewAt)
        put("reviews", reviewCount)
    }

    private fun Cursor.card() = WordHistoryItem(
        getLong(0), getString(1), getString(2), getLong(3), getInt(4) != 0,
        getInt(5), getInt(6), getFloat(7), getLong(8), getInt(9)
    )

    companion object {
        private const val LEGACY = "word_history"
        private const val COLUMNS = "id,term,answer,looked_at,starred,repetitions,interval_days,ease,next_review,reviews"
        private var shared: HistoryStore? = null

        @Synchronized
        fun get(context: Context): HistoryStore {
            val app = context.applicationContext as Application
            return shared?.takeIf { it.app === app } ?: HistoryStore(app).also { shared = it }
        }
    }
}
