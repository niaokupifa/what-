package com.whatorb.app.dict

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.LookupMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class LocalLookupResult(
    val headword: String,
    val sourceLabel: String,
    val formattedText: String,
    val elapsedMs: Long
)

/**
 * Coordinates both local dictionary engines:
 * 1) User-imported MDict (.mdx) dictionary (e.g. Oxford OALD, Longman, Collins)
 * 2) Built-in graduate-level ECDICT SQLite database (81k entries: 考研/GRE/雅思/托福/牛津核心)
 */
class DictionaryManager(private val context: Context) {

    private val builtIn = BuiltInDictionary(context)

    @Volatile
    private var cachedMdxPath: String = ""

    @Volatile
    private var cachedMdxReader: MdxDictionaryReader? = null

    private val mdxLock = Any()

    /**
     * Warm up the built-in SQLite database in the background so the very first tap is <2ms.
     */
    suspend fun warmUp(config: AiConfig) = withContext(Dispatchers.IO) {
        try {
            builtIn.ensureReady()
        } catch (_: Exception) {
        }
        if (config.mdxFilePath.isNotBlank()) {
            try {
                getOrOpenMdx(config.mdxFilePath)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Copies a user-selected .mdx file into app-private storage, validates its header/index,
     * and returns its metadata (title, entry count, persisted path).
     */
    suspend fun importMdxFromUri(uri: Uri): Triple<String, String, Long> = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "imported.mdx"
        if (!displayName.lowercase().endsWith(".mdx")) {
            throw IOException("请选择扩展名为 .mdx 的词典文件")
        }

        val mdxDir = File(context.filesDir, "mdx").apply { mkdirs() }
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fff]"), "_")
        val destFile = File(mdxDir, safeName)
        val tmpFile = File(mdxDir, "$safeName.tmp")

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tmpFile).use { output ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                }
                output.flush()
            }
        } ?: throw IOException("无法读取所选文件，请重试")

        // Validate by parsing header and block index before committing
        val reader = try {
            MdxDictionaryReader(tmpFile)
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        }

        // Clean older imported mdx files to save phone storage
        mdxDir.listFiles()?.forEach { old ->
            if (old != tmpFile && old.name.endsWith(".mdx")) {
                old.delete()
            }
        }
        if (destFile.exists()) destFile.delete()
        if (!tmpFile.renameTo(destFile)) {
            tmpFile.delete()
            throw IOException("保存词典文件失败")
        }

        synchronized(mdxLock) {
            cachedMdxPath = destFile.absolutePath
            cachedMdxReader = MdxDictionaryReader(destFile)
        }

        Triple(destFile.absolutePath, reader.metadata.title, reader.metadata.entryCount)
    }

    fun removeImportedMdx(filePath: String) {
        synchronized(mdxLock) {
            cachedMdxPath = ""
            cachedMdxReader = null
        }
        if (filePath.isNotBlank()) {
            try {
                File(filePath).delete()
            } catch (_: Exception) {
            }
        }
    }

    suspend fun analyzeSentenceOffline(text: String): com.whatorb.app.lens.SentenceXRayReport =
        withContext(Dispatchers.IO) {
            com.whatorb.app.lens.SentenceXRayAnalyzer.analyzeOffline(text, builtIn)
        }

    /**
     * Performs a local lookup according to the user's selected LookupMode.
     * Returns null when the query should be handled by AI (e.g. AI_ONLY mode, sentence question, or miss).
     */
    suspend fun lookupLocal(config: AiConfig, rawQuery: String): LocalLookupResult? = withContext(Dispatchers.IO) {
        if (config.lookupMode == LookupMode.AI_ONLY) return@withContext null
        val start = System.currentTimeMillis()

        val term = WordQueryParser.extractLookupTerm(rawQuery)
        if (term == null) {
            // v8.0.0: Offline Bi-Directional CN -> EN reverse lookup!
            val cnTerm = WordQueryParser.extractChineseLookupTerm(rawQuery) ?: return@withContext null
            if (config.lookupMode == LookupMode.MDX_ONLY) return@withContext null
            val hits = try {
                builtIn.lookupChineseToEnglish(cnTerm, limit = 6)
            } catch (_: Exception) {
                emptyList()
            }
            if (hits.isEmpty()) return@withContext null

            val formatted = buildString {
                append("🔄 汉英反查「").append(cnTerm).append("」（精选 ${hits.size} 个地道表达）\n")
                for (e in hits) {
                    val badges = BuiltInDictionary.buildBadges(e).take(3).joinToString("·")
                    val shortCn = e.translation.lines().firstOrNull().orEmpty().take(34)
                    append("\n• ").append(e.word)
                    if (e.phonetic.isNotBlank()) {
                        append(" /").append(e.phonetic.replace("^", "ɡ")).append("/")
                    }
                    if (badges.isNotBlank()) {
                        append(" [").append(badges).append("]")
                    }
                    append("\n  ").append(shortCn)
                }
            }.trim()

            return@withContext LocalLookupResult(
                headword = hits.first().word,
                sourceLabel = "离线汉英反查",
                formattedText = formatted,
                elapsedMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        }

        when (config.lookupMode) {
            LookupMode.MDX_ONLY -> {
                lookupInMdx(config, term, start)
            }
            LookupMode.BUILTIN_ONLY -> {
                lookupInBuiltIn(config, term, start)
            }
            LookupMode.LOCAL_FIRST -> {
                // 1. Try user-imported MDX first (e.g., Oxford OALD) if configured
                lookupInMdx(config, term, start)
                    // 2. Fall back immediately to built-in 考研/GRE SQLite dictionary
                    ?: lookupInBuiltIn(config, term, start)
            }
            LookupMode.AI_ONLY -> null
        }
    }

    private fun lookupInMdx(config: AiConfig, term: String, startMs: Long): LocalLookupResult? {
        val path = config.mdxFilePath
        if (path.isBlank()) return null
        val reader = try {
            getOrOpenMdx(path)
        } catch (_: Exception) {
            null
        } ?: return null

        val hit = reader.lookup(term)
            ?: BuiltInDictionary.generateMorphCandidates(term.lowercase())
                .firstNotNullOfOrNull { reader.lookup(it) }
            ?: return null

        val title = config.mdxTitle.ifBlank { reader.metadata.title }
        return LocalLookupResult(
            headword = hit.first,
            sourceLabel = "MDX · $title",
            formattedText = "${hit.first}\n${hit.second}",
            elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    suspend fun suggestPrefix(prefix: String, limit: Int = 5): List<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            try {
                builtIn.suggestPrefix(prefix, limit)
            } catch (_: Exception) {
                emptyList()
            }
        }

    private fun lookupInBuiltIn(config: AiConfig, term: String, startMs: Long): LocalLookupResult? {
        val pair = try {
            builtIn.lookup(term)
        } catch (_: Exception) {
            null
        }
        if (pair != null) {
            val formatted = BuiltInDictionary.formatEntry(pair.first, pair.second, config.showEnglishDef)
            return LocalLookupResult(
                headword = pair.first.word,
                sourceLabel = "内置考研/GRE词库",
                formattedText = formatted,
                elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            )
        }

        // v6.0.0: Offline fuzzy spell-correction for typos or minor OCR glitches
        val fuzzy = try {
            builtIn.lookupFuzzy(term)
        } catch (_: Exception) {
            null
        } ?: return null

        val (bestEntry, alternatives) = fuzzy
        val body = BuiltInDictionary.formatEntry(bestEntry, null, config.showEnglishDef)
        val altHint = if (alternatives.isNotEmpty()) {
            "\n\n相近拼写：${alternatives.joinToString(" · ")}"
        } else {
            ""
        }
        val formatted = "✨ 拼写纠错：$term → ${bestEntry.word}\n$body$altHint"
        return LocalLookupResult(
            headword = bestEntry.word,
            sourceLabel = "拼写纠错 · 内置词库",
            formattedText = formatted,
            elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    private fun getOrOpenMdx(path: String): MdxDictionaryReader? {
        val file = File(path)
        if (!file.exists()) return null
        synchronized(mdxLock) {
            if (cachedMdxPath == path && cachedMdxReader != null) {
                return cachedMdxReader
            }
            val reader = MdxDictionaryReader(file)
            cachedMdxPath = path
            cachedMdxReader = reader
            return reader
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    fun trimMemory() {
        synchronized(mdxLock) {
            cachedMdxReader = null
            cachedMdxPath = ""
        }
    }

    fun close() {
        builtIn.close()
        synchronized(mdxLock) {
            cachedMdxReader = null
            cachedMdxPath = ""
        }
    }
}
