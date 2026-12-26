package com.whatorb.app.dict

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.LookupMode
import com.whatorb.app.lens.SentenceXRayAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class LocalLookupResult(
    val headword: String,
    val sourceLabel: String,
    val formattedText: String,
    val elapsedMs: Long,
    val isSentence: Boolean = false,
    val isError: Boolean = false,
    // A flashcard uses the resolved entry, never a prompt or a typo. In a reverse
    // lookup the spoken English suggestion differs from the Chinese search term.
    val lookupTerm: String = headword,
    val alternatives: List<String> = emptyList()
) {
    // Keep other candidate words out of saved definitions and review cards.
    val linkedText: String
        get() = if (alternatives.isEmpty()) formattedText
        else "其他拼写  ${alternatives.joinToString(" · ")}\n\n$formattedText"
}

/**
 * Coordinates both local dictionary engines:
 * 1) User-imported MDict (.mdx) dictionary (e.g. Oxford OALD, Longman, Collins)
 * 2) Built-in graduate-level ECDICT SQLite database (ECDICT, with multi-word expressions)
 */
class DictionaryManager(private val context: Context) {

    private val builtIn = BuiltInDictionary(context)

    @Volatile
    private var cachedMdxPath: String = ""

    @Volatile
    private var cachedMdxReader: MdxDictionaryReader? = null

    private val mdxLock = Any()

    // Warm only the engines selected by the user. A failed warm-up can be retried on demand.
    suspend fun warmUp(config: AiConfig) = withContext(Dispatchers.IO) {
        if (config.lookupMode.usesBuiltIn) {
            runCatching { builtIn.ensureReady() }
        }
        if (config.lookupMode.usesMdx && config.mdxFilePath.isNotBlank()) {
            runCatching { getOrOpenMdx(config.mdxFilePath) }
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

    suspend fun lookupLocal(config: AiConfig, rawQuery: String): LocalLookupResult? =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            try {
                LookupRouter.lookup(
                    config.lookupMode, rawQuery,
                    mdx = { term ->
                        try {
                            lookupInMdx(config, term, start)
                        } catch (e: IOException) {
                            if (config.lookupMode == LookupMode.MDX_ONLY) throw e
                            null
                        }
                    },
                    builtIn = { lookupInBuiltIn(config, it, start) },
                    reverse = { lookupChinese(it, start) },
                    sentence = { text ->
                        val report = SentenceXRayAnalyzer.analyzeOffline(text, builtIn)
                        LocalLookupResult(text, "离线长句分析", SentenceXRayAnalyzer.formatReport(report),
                            report.elapsedMs, isSentence = true)
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An installation or read failure is not a miss. Never trigger online fallback for it.
                val message = if (config.lookupMode == LookupMode.MDX_ONLY) {
                    "无法读取导入的词典，请在「词典」页重新导入。"
                } else {
                    "无法读取离线词库，请检查可用空间后重试。"
                }
                LocalLookupResult(rawQuery, "词库暂不可用", message, 0, isError = true)
            }
        }

    private fun lookupChinese(cnTerm: String, start: Long): LocalLookupResult? {
        val hits = builtIn.lookupChineseToEnglish(cnTerm, limit = 6)
        if (hits.isEmpty()) return null

        val formatted = buildString {
            append("汉英反查「").append(cnTerm).append("」 · ${hits.size} 条匹配\n")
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

        return LocalLookupResult(
            headword = hits.first().word,
            lookupTerm = cnTerm,
            sourceLabel = "离线汉英反查",
            formattedText = formatted,
            elapsedMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        )
    }

    private fun lookupInMdx(config: AiConfig, term: String, startMs: Long): LocalLookupResult? {
        val path = config.mdxFilePath
        if (path.isBlank()) return null
        val reader = getOrOpenMdx(path) ?: return null
        val hit = reader.lookup(term) ?: if (' ' in term) null else {
            BuiltInDictionary.generateMorphCandidates(term.lowercase())
                .firstNotNullOfOrNull { reader.lookup(it) }
        }
        if (hit == null) return null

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
        val pair = builtIn.lookup(term)
        if (pair != null) {
            val formatted = BuiltInDictionary.formatEntry(pair.first, pair.second, config.showEnglishDef)
            return LocalLookupResult(
                headword = pair.first.word,
                sourceLabel = "内置词库",
                formattedText = formatted,
                elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            )
        }

        // v6.0.0: Offline fuzzy spell-correction for typos or minor OCR glitches
        val fuzzy = builtIn.lookupFuzzy(term) ?: return null

        val (bestEntry, alternatives) = fuzzy
        val body = BuiltInDictionary.formatEntry(bestEntry, null, config.showEnglishDef)
        return LocalLookupResult(
            headword = bestEntry.word,
            sourceLabel = "拼写建议 · 内置词库",
            formattedText = body,
            alternatives = alternatives,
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
