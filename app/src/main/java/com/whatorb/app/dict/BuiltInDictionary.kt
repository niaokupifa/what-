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
 * Built-in full offline SQLite dictionary built from MIT-licensed ECDICT
 * (770,611 entries including 366,599 phrases/collocations, 59,137 exam/frequency core words,
 * Oxford 3000, Collins star ratings, and 160,884 WordNet English definitions).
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
            if (!dbFile.exists() || dbFile.length() < 10_000_000L) {
                extractDatabase(dbFile)
            }
            val opened = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            )
            db = opened
            return opened
        }
    }

    fun lookup(rawTerm: String): Pair<DictEntry, DictEntry?>? {
        val term = rawTerm.trim().replace(Regex("\\s+"), " ").lowercase()
        if (term.isEmpty()) return null

        val database = ensureReady()
        // 1. Direct exact hit (covers single words + 366k multi-word phrases & hyphenated terms)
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

        // 2. Smart morphological fallback for inflected single words (-ies, -es, -s, -ied, -ed, -ing)
        if (' ' !in term) {
            for (candidate in generateMorphCandidates(term)) {
                val found = queryExact(database, candidate)
                if (found != null) {
                    return found to null
                }
            }
        }
        return null
    }

    /**
     * Sub-millisecond prefix autocomplete:
     * 1) Prioritizes high-frequency / exam core words via covering partial index idx_core_sw(sw, rank).
     * 2) Supplements from the full 770,611-entry table for specialized terms and multi-word phrases.
     */
    fun suggestPrefix(rawPrefix: String, limit: Int = 5): List<Pair<String, String>> {
        val prefix = rawPrefix.trim().replace(Regex("\\s+"), " ").lowercase()
        if (prefix.length < 2) return emptyList()
        val database = ensureReady()
        val upper = prefix.dropLast(1) + (prefix.last() + 1)
        val out = ArrayList<Pair<String, String>>(limit)
        val seen = HashSet<String>(limit * 2)

        // Stage 1: Core & high-frequency words ranked by authority/frequency
        database.rawQuery(
            """
            SELECT word, translation FROM entries
            WHERE rank > 0 AND sw >= ? AND sw < ?
            ORDER BY rank DESC, length(sw) ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(prefix, upper, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val word = c.getString(0)
                val shortCn = c.getString(1).orEmpty().lines().firstOrNull().orEmpty().take(24)
                if (seen.add(word.lowercase())) {
                    out.add(word to shortCn)
                }
            }
        }

        // Stage 2: Supplement from the full 770k dictionary (rare terms, phrases, abbreviations)
        if (out.size < limit) {
            val remaining = limit - out.size
            database.rawQuery(
                "SELECT word, translation FROM entries WHERE sw >= ? AND sw < ? LIMIT ?",
                arrayOf(prefix, upper, (remaining + seen.size).toString())
            ).use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val word = c.getString(0)
                    if (seen.add(word.lowercase())) {
                        val shortCn = c.getString(1).orEmpty().lines().firstOrNull().orEmpty().take(24)
                        out.add(word to shortCn)
                    }
                }
            }
        }
        return out
    }

    /**
     * Fast two-stage offline spell-correction across 770,611 entries when exact lookup misses.
     * Stage 1 scans core vocabulary first for crisp, relevant fixes; Stage 2 falls back to full 770k entries.
     */
    fun lookupFuzzy(rawTerm: String): Pair<DictEntry, List<String>>? {
        val term = rawTerm.trim().lowercase().replace(Regex("[^a-z]"), "")
        if (term.length < 3) return null
        val database = ensureReady()
        val minLen = (term.length - 2).coerceAtLeast(2)
        val maxLen = term.length + 2

        // Stage 1: Core vocabulary candidates (fast & high-signal)
        val coreCandidates = LinkedHashSet<String>()
        val corePrefixes = buildList {
            if (term.length >= 2) add(term.substring(0, 2))
            add(term.substring(0, 1))
        }
        for (p in corePrefixes) {
            val upper = p.dropLast(1) + (p.last() + 1)
            database.rawQuery(
                "SELECT sw FROM entries WHERE rank > 0 AND sw >= ? AND sw < ? AND length(sw) BETWEEN ? AND ? LIMIT 600",
                arrayOf(p, upper, minLen.toString(), maxLen.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    coreCandidates.add(c.getString(0))
                }
            }
            if (coreCandidates.size >= 60) break
        }

        var matches = FuzzyWordMatcher.bestMatches(term, coreCandidates.toList(), maxDistance = 2, limit = 4)

        // Stage 2: Full 770k dictionary fallback using 3-letter prefix for technical/rare words
        if (matches.isEmpty()) {
            val p3 = term.substring(0, minOf(3, term.length))
            val upper3 = p3.dropLast(1) + (p3.last() + 1)
            val fullCandidates = ArrayList<String>(256)
            database.rawQuery(
                "SELECT sw FROM entries WHERE sw >= ? AND sw < ? AND length(sw) BETWEEN ? AND ? LIMIT 600",
                arrayOf(p3, upper3, minLen.toString(), maxLen.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    fullCandidates.add(c.getString(0))
                }
            }
            matches = FuzzyWordMatcher.bestMatches(term, fullCandidates, maxDistance = 2, limit = 4)
        }

        val bestWord = matches.firstOrNull() ?: return null
        val bestEntry = queryExact(database, bestWord) ?: return null
        return bestEntry to matches.drop(1)
    }

    /**
     * Offline Chinese -> English reverse lookup:
     * Stage 1 searches 59k core/exam/high-frequency words first;
     * Stage 2 supplements from the remaining 711k specialized terms & multi-word phrases.
     */
    fun lookupChineseToEnglish(cnTerm: String, limit: Int = 6): List<DictEntry> {
        val term = cnTerm.trim()
        if (term.isEmpty()) return emptyList()
        val database = ensureReady()
        val pattern = "%$term%"
        val found = ArrayList<DictEntry>(limit)
        val seen = HashSet<String>(limit * 2)

        database.rawQuery(
            """
            SELECT word, phonetic, translation, definition, tag, oxford, collins, exchange
            FROM entries
            WHERE rank > 0 AND translation LIKE ?
            ORDER BY rank DESC, length(sw) ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(pattern, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val entry = readEntry(c)
                if (seen.add(entry.word.lowercase())) {
                    found.add(entry)
                }
            }
        }

        if (found.size < limit) {
            val remaining = limit - found.size
            database.rawQuery(
                """
                SELECT word, phonetic, translation, definition, tag, oxford, collins, exchange
                FROM entries
                WHERE rank = 0 AND translation LIKE ?
                ORDER BY length(sw) ASC
                LIMIT ?
                """.trimIndent(),
                arrayOf(pattern, remaining.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val entry = readEntry(c)
                    if (seen.add(entry.word.lowercase())) {
                        found.add(entry)
                    }
                }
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
        // Remove older version database files when upgrading to v3 full dictionary
        for (legacyName in LEGACY_DB_FILES) {
            val legacyFile = File(context.filesDir, legacyName)
            if (legacyFile.exists()) legacyFile.delete()
        }

        val tempFile = File(context.filesDir, "$DB_FILE_NAME.tmp")
        context.assets.open(ASSET_ZDB_NAME).use { raw ->
            GZIPInputStream(raw).use { gz ->
                FileOutputStream(tempFile).use { out ->
                    val buf = ByteArray(64 * 1024)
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
            return readEntry(c)
        }
    }

    private fun readEntry(c: android.database.Cursor): DictEntry = DictEntry(
        word = c.getString(0),
        phonetic = c.getString(1).orEmpty(),
        translation = c.getString(2).orEmpty(),
        definition = c.getString(3).orEmpty(),
        tag = c.getString(4).orEmpty(),
        oxford = c.getInt(5) == 1,
        collins = c.getInt(6),
        exchange = c.getString(7).orEmpty()
    )

    companion object {
        private const val ASSET_ZDB_NAME = "dict.zdb"
        const val DB_FILE_NAME = "ecdict_ultra_v3.db"
        val LEGACY_DB_FILES = setOf("ecdict_grad_v1.db", "ecdict_grad_v2.db")
        const val ENTRY_COUNT_LABEL = "770,611 全量词条（含 36.6 万短语词组 · 考研/GRE/专业全覆盖）"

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
