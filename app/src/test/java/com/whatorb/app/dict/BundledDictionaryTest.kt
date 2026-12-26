package com.whatorb.app.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.sql.DriverManager
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class BundledDictionaryTest {
    @get:Rule val temp = TemporaryFolder()
    private val database get() = File(temp.root, "dict.db")

    @Test
    fun concurrentInstallAndRealAndroidStyleFuzzyQueries() {
        val opens = AtomicInteger()
        val pool = Executors.newFixedThreadPool(3)
        try {
            List(3) {
                pool.submit {
                    DictionaryInstaller.install(database) {
                        opens.incrementAndGet()
                        File("src/main/assets/dict.zdb").inputStream()
                    }
                }
            }.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, opens.get())
        DriverManager.getConnection("jdbc:sqlite:${database.absolutePath}").use { db ->
            fun suggest(term: String) = FuzzyWordMatcher.candidates(term) { sql, args ->
                db.prepareStatement(sql).use { statement ->
                    // Same string bindings as Android SQLiteDatabase.rawQuery().
                    args.forEachIndexed { i, arg -> statement.setString(i + 1, arg) }
                    statement.executeQuery().use { rows ->
                        buildList { while (rows.next()) add(rows.getString(1)) }
                    }
                }
            }
            assertEquals("thermodynamics", suggest("thermodynamcs").first())
            assertEquals("thermodynamics", suggest("thermdynamcs").first()) // two-edit fallback
            assertEquals("entropy", suggest("ntropy").first())
            assertEquals("pressure", suggest("presure").first())
            assertEquals("receive", suggest("recieve").first())
            assertEquals("ubiquitous", suggest("ubiqitous").first())
            assertEquals("ephemeral", suggest("ephemral").first())
            assertTrue(suggest("a long phrase").isEmpty())

            // A single typo can produce several real words. Preserve alternatives
            // such as convection, even if the more common convention ranks first.
            val sample = listOf(
                "entropy", "enthalpy", "thermodynamics", "turbine", "compressor",
                "condenser", "boiler", "efficiency", "pressure", "temperature",
                "adiabatic", "isothermal", "reversible", "viscosity", "conduction",
                "convection", "radiation", "evaporation", "combustion", "saturation"
            )
            for (word in sample) {
                val i = word.length / 2
                val typo = word.removeRange(i, i + 1)
                assertTrue("missing $word for $typo", word in suggest(typo))
            }
        }
    }

    @Test
    fun failedExtractionPreservesOldFileAndRemovesStaging() {
        database.writeText("old")
        val failed = runCatching { DictionaryInstaller.install(database) { "invalid".byteInputStream() } }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertEquals("old", database.readText())
        assertFalse(File(temp.root, "dict.db.installing").exists())
    }
}
