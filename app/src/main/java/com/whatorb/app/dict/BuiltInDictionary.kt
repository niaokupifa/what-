package com.whatorb.app.dict

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream

data class DictEntry(
    val word: String,
    val phonetic: String,
    val translation: String,
    val definition: String,
    val tag: String,
    val oxford: Boolean,
    val collins: Int,
    val exchange: String
)

/**
 * Built-in graduate/postgraduate-level (考研 / GRE / IELTS / TOEFL / CET-6 / Oxford 3000 / Collins)
 * offline SQLite dictionary curated from MIT-licensed ECDICT (81,104 high-authority entries).
 */
class BuiltInDictionary(private val context: Context) {

    @Volatile
    private var db: SQLiteDatabase? = null
    private val lock = Any()

    fun ensureReady(): SQLiteDatabase {
        db?.takeIf { it.isOpen }?.let { return it }
        synchronized(lock) {
            db?.takeIf { it.isOpen }?.let { return it }
            val dbFile = File(context.filesDir, DB_FILE_NAME)
            if (!dbFile.exists() || dbFile.length() < 100_000L) {
                extractDatabase(dbFile)
            }
            val opened = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            )
            db = opened
            return opened
        }
    }

    fun lookup(rawTerm: String): Pair<DictEntry, DictEntry?>? {
        val term = rawTerm.trim().lowercase()
        if (term.isEmpty()) return null

        val database = ensureReady()
        // 1. Direct exact hit
        val exact = queryExact(database, term)
        if (exact != null) {
            val lemmaRoot = extractLemmaRoot(exact.exchange)
            val rootEntry = if (lemmaRoot != null && !lemmaRoot.equals(exact.word, true)) {
                queryExact(database, lemmaRoot)
            } else {
                null
            }
            return exact to rootEntry
        }

        // 2. Smart morphological fallback for inflected forms (-ies, -es, -s, -ied, -ed, -ing)
        for (candidate in generateMorphCandidates(term)) {
            val found = queryExact(database, candidate)
            if (found != null) {
                return found to null
            }
        }
        return null
    }

    /**
     * Sub-millisecond prefix autocomplete using the clustered WITHOUT ROWID primary index.
     */
    fun suggestPrefix(rawPrefix: String, limit: Int = 5): List<Pair<String, String>> {
        val prefix = rawPrefix.trim().lowercase()
        if (prefix.length < 2) return emptyList()
        val database = ensureReady()
        val upper = prefix.dropLast(1) + (prefix.last() + 1)
        val out = ArrayList<Pair<String, String>>(limit)
        database.rawQuery(
            "SELECT word, translation FROM entries WHERE sw >= ? AND sw < ? LIMIT ?",
            arrayOf(prefix, upper, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val word = c.getString(0)
                val shortCn = c.getString(1).orEmpty().lines().firstOrNull().orEmpty().take(24)
                out.add(word to shortCn)
            }
        }
        return out
    }

    /**
     * Fast offline spell-correction when exact & morphological lookup misses.
     * Returns Pair(bestEntry, otherSuggestedWords).
     */
    fun lookupFuzzy(rawTerm: String): Pair<DictEntry, List<String>>? {
        val term = rawTerm.trim().lowercase().replace(Regex("[^a-z]"), "")
        if (term.length < 3) return null
        val database = ensureReady()

        val candidates = LinkedHashSet<String>()
        val prefixes = buildList {
            if (term.length >= 2) add(term.substring(0, 2))
            add(term.substring(0, 1))
        }
        val minLen = (term.length - 2).coerceAtLeast(2)
        val maxLen = term.length + 2

        for (p in prefixes) {
            val upper = p.dropLast(1) + (p.last() + 1)
            database.rawQuery(
                "SELECT sw FROM entries WHERE sw >= ? AND sw < ? AND length(sw) BETWEEN ? AND ? LIMIT 450",
                arrayOf(p, upper, minLen.toString(), maxLen.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    candidates.add(c.getString(0))
                }
            }
            if (candidates.size >= 40) break
        }

        val matches = FuzzyWordMatcher.bestMatches(term, candidates.toList(), maxDistance = 2, limit = 4)
        val bestWord = matches.firstOrNull() ?: return null
        val bestEntry = queryExact(database, bestWord) ?: return null
        return bestEntry to matches.drop(1)
    }

    /**
     * Offline Chinese -> English reverse lookup prioritizing Oxford core, Collins, 考研, GRE, IELTS, and TOEFL words.
     */
    fun lookupChineseToEnglish(cnTerm: String, limit: Int = 6): List<DictEntry> {
        val term = cnTerm.trim()
        if (term.isEmpty()) return emptyList()
        val database = ensureReady()
        val pattern = "%$term%"
        val found = ArrayList<DictEntry>()
        database.rawQuery(
            """
            SELECT word, phonetic, translation, definition, tag, oxford, collins, exchange
            FROM entries
            WHERE translation LIKE ?
            ORDER BY oxford DESC, collins DESC, (CASE WHEN tag != '' THEN 1 ELSE 0 END) DESC, length(sw) ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(pattern, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                found.add(
                    DictEntry(
                        word = c.getString(0),
                        phonetic = c.getString(1).orEmpty(),
                        translation = c.getString(2).orEmpty(),
                        definition = c.getString(3).orEmpty(),
                        tag = c.getString(4).orEmpty(),
                        oxford = c.getInt(5) == 1,
                        collins = c.getInt(6),
                        exchange = c.getString(7).orEmpty()
                    )
                )
            }
        }
        return found
    }

    fun close() {
        synchronized(lock) {
            try {
                db?.close()
            } catch (_: Exception) {
            }
            db = null
        }
    }

    private fun extractDatabase(targetFile: File) {
        // Remove older version database file if upgrading from v1.1.0
        val legacyFile = File(context.filesDir, "ecdict_grad_v1.db")
        if (legacyFile.exists()) legacyFile.delete()

        val tempFile = File(context.filesDir, "$DB_FILE_NAME.tmp")
        context.assets.open(ASSET_ZDB_NAME).use { raw ->
            GZIPInputStream(raw).use { gz ->
                FileOutputStream(tempFile).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = gz.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
        }
        if (targetFile.exists()) targetFile.delete()
        tempFile.renameTo(targetFile)
    }

    private fun queryExact(database: SQLiteDatabase, sw: String): DictEntry? {
        database.rawQuery(
            "SELECT word, phonetic, translation, definition, tag, oxford, collins, exchange FROM entries WHERE sw = ? LIMIT 1",
            arrayOf(sw)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return DictEntry(
                word = c.getString(0),
                phonetic = c.getString(1).orEmpty(),
                translation = c.getString(2).orEmpty(),
                definition = c.getString(3).orEmpty(),
                tag = c.getString(4).orEmpty(),
                oxford = c.getInt(5) == 1,
                collins = c.getInt(6),
                exchange = c.getString(7).orEmpty()
            )
        }
    }

    companion object {
        private const val ASSET_ZDB_NAME = "dict.zdb"
        const val DB_FILE_NAME = "ecdict_grad_v2.db"
        const val ENTRY_COUNT_LABEL = "44,058 词条（全考研/GRE/雅思/托福/牛津核心）"

        internal fun extractLemmaRoot(exchange: String): String? {
            if (exchange.isBlank()) return null
            for (part in exchange.split('/')) {
                if (part.startsWith("0:")) {
                    return part.substring(2).trim().lowercase().takeIf { it.isNotEmpty() }
                }
            }
            return null
        }

        internal fun generateMorphCandidates(word: String): List<String> {
            val out = LinkedHashSet<String>()
            if (word.endsWith("ies") && word.length > 4) out.add(word.dropLast(3) + "y")
            if (word.endsWith("es") && word.length > 3) out.add(word.dropLast(2))
            if (word.endsWith("s") && word.length > 3) out.add(word.dropLast(1))
            if (word.endsWith("ied") && word.length > 4) out.add(word.dropLast(3) + "y")
            if (word.endsWith("ed") && word.length > 3) {
                val base = word.dropLast(2)
                out.add(base)
                out.add(base + "e")
                if (base.length >= 3 && base.last() == base[base.length - 2]) {
                    out.add(base.dropLast(1))
                }
            }
            if (word.endsWith("ing") && word.length > 4) {
                val base = word.dropLast(3)
                out.add(base)
                out.add(base + "e")
                if (base.length >= 3 && base.last() == base[base.length - 2]) {
                    out.add(base.dropLast(1))
                }
            }
            return out.toList()
        }

        fun formatEntry(entry: DictEntry, rootEntry: DictEntry?, showEnglishDef: Boolean): String {
            val sb = StringBuilder()

            // Line 1: Headword + IPA phonetic
            sb.append(entry.word)
            if (entry.phonetic.isNotBlank()) {
                sb.append("  /").append(entry.phonetic.replace("^", "ɡ")).append("/")
            }

            // Line 2: Authoritative exam & dictionary badges
            val badges = buildBadges(entry)
            if (badges.isNotEmpty()) {
                sb.append("\n[").append(badges.joinToString(" · ")).append("]")
            }

            // Line 3: Chinese definitions
            if (entry.translation.isNotBlank()) {
                sb.append("\n").append(entry.translation.trim())
            }

            // If this is an inflected form (e.g. "went" -> "go"), show concise root meaning too
            if (rootEntry != null && rootEntry.translation.isNotBlank()) {
                sb.append("\n原形 ").append(rootEntry.word)
                if (rootEntry.phonetic.isNotBlank()) {
                    sb.append(" /").append(rootEntry.phonetic.replace("^", "ɡ")).append("/")
                }
                sb.append("：").append(rootEntry.translation.lines().take(2).joinToString("；"))
            }

            // Authoritative English-English definition (WordNet) for graduate/考研 precision
            if (showEnglishDef) {
                val enDef = entry.definition.ifBlank { rootEntry?.definition.orEmpty() }.trim()
                if (enDef.isNotBlank()) {
                    val compactEn = enDef.lines().take(2).joinToString("\n")
                    sb.append("\n\n英英：").append(compactEn)
                }
            }

            // Compact word forms (past / plural / participle)
            val forms = formatExchange(entry.exchange)
            if (forms.isNotBlank()) {
                sb.append("\n词形：").append(forms)
            }

            // v5.0.0: Offline prefix/root/suffix etymology & cognate family
            val morph = com.whatorb.app.graph.MorphRootAnalyzer.analyze(entry.word)
            if (morph != null) {
                sb.append("\n\n").append(com.whatorb.app.graph.MorphRootAnalyzer.formatCompact(morph))
            }

            // v8.0.0: High-band academic synonyms & collocations
            val collocations = AcademicCollocations.formatForWord(entry.word)
            if (collocations != null) {
                sb.append("\n\n").append(collocations)
            }

            return sb.toString().trim()
        }

        internal fun buildBadges(entry: DictEntry): List<String> {
            val tags = entry.tag.split(' ').filter { it.isNotBlank() }.toSet()
            val badges = ArrayList<String>()
            if ("ky" in tags) badges.add("考研")
            if ("gre" in tags) badges.add("GRE")
            if ("ielts" in tags) badges.add("雅思")
            if ("toefl" in tags) badges.add("托福")
            if ("cet6" in tags) badges.add("六级")
            if ("cet4" in tags && "cet6" !in tags) badges.add("四级")
            if (entry.oxford) badges.add("牛津核心")
            if (entry.collins in 1..5) badges.add("柯林斯${"★".repeat(entry.collins)}")
            return badges
        }

        internal fun formatExchange(exchange: String): String {
            if (exchange.isBlank()) return ""
            val map = linkedMapOf(
                "p" to "过去式",
                "d" to "过去分词",
                "i" to "现在分词",
                "3" to "三单",
                "s" to "复数",
                "r" to "比较级",
                "t" to "最高级"
            )
            val items = ArrayList<String>()
            for (part in exchange.split('/')) {
                val idx = part.indexOf(':')
                if (idx <= 0) continue
                val key = part.substring(0, idx)
                val value = part.substring(idx + 1).trim()
                val label = map[key]
                if (label != null && value.isNotEmpty()) {
                    items.add("$label $value")
                }
            }
            return items.take(4).joinToString(" · ")
        }
    }
}
