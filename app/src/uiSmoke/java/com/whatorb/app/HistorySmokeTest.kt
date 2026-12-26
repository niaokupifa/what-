package com.whatorb.app

import android.content.Context
import com.whatorb.app.data.HistoryStore
import com.whatorb.app.data.WordHistoryItem
import com.whatorb.app.srs.ReviewQuality
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Run against the same Android SQLiteOpenHelper used by the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class HistorySmokeTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("what_orb_prefs", Context.MODE_PRIVATE)
    private lateinit var db: HistoryStore
    private val card = WordHistoryItem(0, "entropy", "熵", 10, true, 2, 6, 2.5f, 20, 2)

    @Before fun create() {
        db = HistoryStore(app)
    }

    @After fun close() {
        db.close()
    }

    @Test fun migrationCommitsOnceAndSurvivesReopen() = runBlocking {
        val json = """[{"id":8,"query":"entropy","answer":"熵","timestamp":10,"starred":true,
            "repetitions":2,"intervalDays":6,"easeFactor":2.5,"nextReviewAt":20,"reviewCount":2}]"""
        prefs.edit().putString("word_history", json).commit()
        val migrated = db.list().single()
        assertEquals(card, migrated.copy(id = 0))
        assertFalse(prefs.contains("word_history"))
        db.close()
        db = HistoryStore(app)
        assertEquals(listOf(migrated), db.list())
    }

    @Test fun malformedLegacyDataIsPreservedForRecovery() {
        val bad = """[{"query":"entropy","answer":"熵","timestamp":10},{}]"""
        prefs.edit().putString("word_history", bad).commit()
        assertTrue(runCatching { db.writableDatabase }.isFailure)
        assertEquals(bad, prefs.getString("word_history", null))
        prefs.edit().putString("word_history", """[{"query":"retry","answer":"重试","timestamp":12}]""").commit()
        assertEquals("retry", runBlocking { db.list().single().query })
    }

    @Test fun importDoesNotOverwriteOrEvictAnything() = runBlocking {
        val existing = List(120) { card.copy(query = "word$it", starred = false) }
        assertEquals(120, db.restore(existing)?.added)
        val incoming = listOf(card, card.copy(query = "WORD0"), card.copy(query = "heat", starred = false))
        assertEquals(HistoryStore.Imported(1, 1, 1), db.restore(incoming))
        assertEquals(HistoryStore.Imported(0, 2, 1), db.restore(incoming))
        assertEquals(HistoryStore.Counts(121, 1), db.counts())
        assertFalse(db.find("word0")!!.starred)
        assertEquals(card, db.find("entropy")!!.copy(id = 0))
        assertNull(db.find("heat"))
        assertEquals(120, db.clearRecent())
        assertEquals(HistoryStore.Counts(1, 1), db.counts())
    }

    @Test fun midImportFailureRollsBackTheWholeTransaction() = runBlocking {
        db.restore(listOf(card))
        db.writableDatabase.execSQL("""CREATE TRIGGER fail_import BEFORE INSERT ON cards
            WHEN new.term='stop' BEGIN SELECT RAISE(ABORT, 'simulated failure'); END""")
        assertNull(db.restore(listOf(card.copy(query = "stop"), card.copy(query = "partial"))))
        assertEquals(listOf("entropy"), db.list().map { it.query })
    }

    @Test fun thousandsOfFavoritesSurviveLookupAndGradingWithoutBulkRewrites() = runBlocking {
        val deck = List(2000) { card.copy(query = "saved$it") }
        assertEquals(2000, db.restore(deck)?.added)
        db.writableDatabase.execSQL("""CREATE TRIGGER no_bulk_updates BEFORE UPDATE ON cards
            WHEN old.term_key='saved1999' BEGIN SELECT RAISE(ABORT, 'unrelated card touched'); END""")
        db.writableDatabase.execSQL("""CREATE TRIGGER no_bulk_deletes BEFORE DELETE ON cards
            WHEN old.term_key='saved1999' BEGIN SELECT RAISE(ABORT, 'unrelated card deleted'); END""")
        for (i in 1..300) requireNotNull(db.remember("word$i", "definition", i.toLong()))
        assertEquals(HistoryStore.Counts(2120, 2000), db.counts())
        assertNull(db.find("word180"))
        assertEquals("word300", db.recentTerms().first())
        assertEquals(5, db.recentTerms().size)
        val item = db.remember(" SAVED0 ", "updated", 500)!!
        assertTrue(item.starred)
        assertEquals(2, item.reviewCount)
        assertEquals(item, db.due(501).first)
        val attempts = coroutineScope {
            List(3) { async { db.review(item.id, ReviewQuality.EASY, 501) } }.awaitAll()
        }
        assertEquals(1, attempts.count { it != null })
        assertEquals(3, db.find("saved0")!!.reviewCount)
        assertEquals(2119, db.due(501).count)
        assertEquals(120, db.prune(1, 100_000_000))
        db.close()
        db = HistoryStore(app)
        assertEquals(HistoryStore.Counts(2000, 2000), db.counts())
        assertEquals(3, db.find("saved0")!!.reviewCount)
    }

    @Test fun simultaneousEntriesAreDistinctAndRepeatedQueriesKeepTheId() = runBlocking {
        assertNull(db.remember(" ", "blank term"))
        assertNull(db.remember("empty", " "))
        val prefix = "This text shares the first sixty-four characters with another sentence. "
        val a = db.remember(prefix + "one", "一", 100)!!
        val b = db.remember(prefix + "two", "二", 100)!!
        assertTrue(a.id != b.id)
        assertTrue(db.setStar(a.id, true))
        val updated = db.remember(" ${prefix}ONE ", "更新", 200)!!
        assertEquals(a.id, updated.id)
        assertTrue(db.find(a.query)!!.starred)
        assertTrue(db.remove(b.id))
        assertNull(db.find(b.query))
        assertEquals(listOf(updated), db.list())
    }
}
