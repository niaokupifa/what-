package com.whatorb.app.data

import android.content.Context
import android.content.SharedPreferences
import com.whatorb.app.srs.ReviewQuality
import com.whatorb.app.srs.SrsEngine
import org.json.JSONArray
import org.json.JSONObject

class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): AiConfig {
        cachedConfig?.let { return it }
        synchronized(cacheLock) {
            cachedConfig?.let { return it }
            val provider = AiProvider.fromId(prefs.getString(KEY_PROVIDER, AiProvider.DEEPSEEK.id))
            val apiKey = prefs.getString(KEY_API_KEY, "") ?: ""
            val baseUrl = prefs.getString(KEY_BASE_URL, provider.defaultBaseUrl)
                ?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl
            val model = prefs.getString(KEY_MODEL, provider.defaultModel)
                ?.takeIf { it.isNotBlank() } ?: provider.defaultModel
            val speechLang = prefs.getString(KEY_SPEECH_LANG, "zh-CN") ?: "zh-CN"
            val autoSpeak = prefs.getBoolean(KEY_AUTO_SPEAK, false)
            val orbSizeDp = prefs.getInt(KEY_ORB_SIZE_DP, 58).coerceIn(46, 76)
            val orbTheme = OrbTheme.fromId(prefs.getString(KEY_ORB_THEME, OrbTheme.AURORA.id))
            val orbOpacity = prefs.getInt(KEY_ORB_OPACITY, 88).coerceIn(40, 100)
            val lookupMode = LookupMode.fromId(prefs.getString(KEY_LOOKUP_MODE, LookupMode.LOCAL_FIRST.id))
            val showEnglishDef = prefs.getBoolean(KEY_SHOW_EN_DEF, true)
            val mdxFilePath = prefs.getString(KEY_MDX_PATH, "") ?: ""
            val mdxTitle = prefs.getString(KEY_MDX_TITLE, "") ?: ""
            val mdxEntryCount = prefs.getLong(KEY_MDX_COUNT, 0L)
            val retentionDays = prefs.getInt(KEY_RETENTION_DAYS, 7).coerceAtLeast(0)
            val lastCleanup = prefs.getLong(KEY_LAST_CLEANUP, 0L)

            val loaded = AiConfig(
                provider = provider,
                apiKey = apiKey,
                baseUrl = baseUrl,
                model = model,
                speechLanguage = speechLang,
                autoSpeak = autoSpeak,
                orbSizeDp = orbSizeDp,
                orbTheme = orbTheme,
                orbIdleOpacityPercent = orbOpacity,
                lookupMode = lookupMode,
                showEnglishDef = showEnglishDef,
                mdxFilePath = mdxFilePath,
                mdxTitle = mdxTitle,
                mdxEntryCount = mdxEntryCount,
                historyRetentionDays = retentionDays,
                lastCleanupTimestamp = lastCleanup
            )
            cachedConfig = loaded
            return loaded
        }
    }

    fun saveConfig(config: AiConfig) {
        val normalized = config.copy(
            apiKey = config.apiKey.trim(),
            baseUrl = config.baseUrl.trim(),
            model = config.model.trim(),
            orbSizeDp = config.orbSizeDp.coerceIn(46, 76),
            orbIdleOpacityPercent = config.orbIdleOpacityPercent.coerceIn(40, 100),
            historyRetentionDays = config.historyRetentionDays.coerceAtLeast(0)
        )
        synchronized(cacheLock) {
            cachedConfig = normalized
        }
        prefs.edit()
            .putString(KEY_PROVIDER, normalized.provider.id)
            .putString(KEY_API_KEY, normalized.apiKey)
            .putString(KEY_BASE_URL, normalized.baseUrl)
            .putString(KEY_MODEL, normalized.model)
            .putString(KEY_SPEECH_LANG, normalized.speechLanguage)
            .putBoolean(KEY_AUTO_SPEAK, normalized.autoSpeak)
            .putInt(KEY_ORB_SIZE_DP, normalized.orbSizeDp)
            .putString(KEY_ORB_THEME, normalized.orbTheme.id)
            .putInt(KEY_ORB_OPACITY, normalized.orbIdleOpacityPercent)
            .putString(KEY_LOOKUP_MODE, normalized.lookupMode.id)
            .putBoolean(KEY_SHOW_EN_DEF, normalized.showEnglishDef)
            .putString(KEY_MDX_PATH, normalized.mdxFilePath)
            .putString(KEY_MDX_TITLE, normalized.mdxTitle)
            .putLong(KEY_MDX_COUNT, normalized.mdxEntryCount)
            .putInt(KEY_RETENTION_DAYS, normalized.historyRetentionDays)
            .apply()
    }

    fun saveRetentionDays(days: Int) {
        val safeDays = days.coerceAtLeast(0)
        synchronized(cacheLock) {
            cachedConfig = cachedConfig?.copy(historyRetentionDays = safeDays)
        }
        prefs.edit().putInt(KEY_RETENTION_DAYS, safeDays).apply()
    }

    fun saveLastCleanupTimestamp(timestamp: Long) {
        synchronized(cacheLock) {
            cachedConfig = cachedConfig?.copy(lastCleanupTimestamp = timestamp)
        }
        prefs.edit().putLong(KEY_LAST_CLEANUP, timestamp).apply()
    }

    fun saveMdxInfo(filePath: String, title: String, entryCount: Long) {
        synchronized(cacheLock) {
            cachedConfig = cachedConfig?.copy(
                mdxFilePath = filePath,
                mdxTitle = title,
                mdxEntryCount = entryCount
            )
        }
        prefs.edit()
            .putString(KEY_MDX_PATH, filePath)
            .putString(KEY_MDX_TITLE, title)
            .putLong(KEY_MDX_COUNT, entryCount)
            .apply()
    }

    fun clearMdxInfo() {
        synchronized(cacheLock) {
            cachedConfig = cachedConfig?.copy(mdxFilePath = "", mdxTitle = "", mdxEntryCount = 0L)
        }
        prefs.edit()
            .remove(KEY_MDX_PATH)
            .remove(KEY_MDX_TITLE)
            .remove(KEY_MDX_COUNT)
            .apply()
    }

    fun loadOrbPosition(defaultX: Int, defaultY: Int): Pair<Int, Int> {
        val x = prefs.getInt(KEY_ORB_X, defaultX)
        val y = prefs.getInt(KEY_ORB_Y, defaultY)
        return x to y
    }

    fun saveOrbPosition(x: Int, y: Int) {
        prefs.edit()
            .putInt(KEY_ORB_X, x)
            .putInt(KEY_ORB_Y, y)
            .apply()
    }

    fun loadHistory(): List<WordHistoryItem> {
        cachedHistory?.let { return it }
        synchronized(historyLock) {
            cachedHistory?.let { return it }
            val raw = prefs.getString(KEY_HISTORY, null)
            val parsed = if (raw == null) {
                emptyList()
            } else {
                try {
                    val array = JSONArray(raw)
                    buildList(array.length()) {
                        for (i in 0 until array.length()) {
                            val obj = array.getJSONObject(i)
                            add(
                                WordHistoryItem(
                                    id = obj.optLong("id", i.toLong()),
                                    query = obj.optString("query"),
                                    answer = obj.optString("answer"),
                                    timestamp = obj.optLong("timestamp", 0L),
                                    starred = obj.optBoolean("starred", false),
                                    repetitions = obj.optInt("repetitions", 0),
                                    intervalDays = obj.optInt("intervalDays", 0),
                                    easeFactor = obj.optDouble("easeFactor", 2.5).toFloat(),
                                    nextReviewAt = obj.optLong("nextReviewAt", 0L),
                                    reviewCount = obj.optInt("reviewCount", 0)
                                )
                            )
                        }
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            }
            cachedHistory = parsed
            return parsed
        }
    }

    // All writers, including scheduled cleanup, hold the same lock for the
    // complete read/modify/write cycle, even across repository instances.
    private fun saveHistory(items: List<WordHistoryItem>) {
        val capped = HistoryPolicy.retain(items)
        val jsonArray = JSONArray()
        capped.forEach { item ->
            jsonArray.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("query", item.query)
                    put("answer", item.answer)
                    put("timestamp", item.timestamp)
                    put("starred", item.starred)
                    put("repetitions", item.repetitions)
                    put("intervalDays", item.intervalDays)
                    put("easeFactor", item.easeFactor.toDouble())
                    put("nextReviewAt", item.nextReviewAt)
                    put("reviewCount", item.reviewCount)
                }
            )
        }
        prefs.edit().putString(KEY_HISTORY, jsonArray.toString()).apply()
        cachedHistory = capped
    }

    fun addHistoryItem(query: String, answer: String) = synchronized(historyLock) {
        val items = loadHistory()
        val updated = HistoryPolicy.upsert(items, query, answer, System.currentTimeMillis())
        if (updated !== items) saveHistory(updated)
    }

    fun pruneExpiredHistory(retentionDays: Int, nowMs: Long): Int = synchronized(historyLock) {
        val (kept, removed) = CleanupManager.pruneExpiredItems(loadHistory(), retentionDays, nowMs)
        if (removed != 0) saveHistory(kept)
        removed
    }

    fun recordSrsReview(itemId: Long, quality: ReviewQuality): WordHistoryItem? = synchronized(historyLock) {
        val items = loadHistory().toMutableList()
        val idx = items.indexOfFirst { it.id == itemId }
        val now = System.currentTimeMillis()
        if (idx < 0 || items[idx].nextReviewAt > now) return null
        val updated = SrsEngine.applyReview(items[idx], quality, now)
        items[idx] = updated
        saveHistory(items)
        updated
    }

    fun toggleStar(itemId: Long): Boolean = synchronized(historyLock) {
        val items = loadHistory().toMutableList()
        val idx = items.indexOfFirst { it.id == itemId }
        if (idx < 0) return false
        val updated = items[idx].copy(starred = !items[idx].starred)
        items[idx] = updated
        saveHistory(items)
        updated.starred
    }

    fun deleteHistoryItem(itemId: Long) = synchronized(historyLock) {
        saveHistory(loadHistory().filterNot { it.id == itemId })
    }

    fun clearUnstarredHistory(): Int = synchronized(historyLock) {
        val all = loadHistory()
        val kept = all.filter { it.starred }
        saveHistory(kept)
        all.size - kept.size
    }

    fun clearHistory() = synchronized(historyLock) {
        prefs.edit().remove(KEY_HISTORY).apply()
        cachedHistory = emptyList()
    }

    companion object {
        private val cacheLock = Any()
        @Volatile
        private var cachedConfig: AiConfig? = null
        @Volatile
        private var cachedHistory: List<WordHistoryItem>? = null

        fun trimCache() {
            synchronized(historyLock) {
                cachedHistory = null
            }
        }
        private const val PREFS_NAME = "what_orb_prefs"
        private const val KEY_PROVIDER = "ai_provider"
        private const val KEY_API_KEY = "ai_api_key"
        private const val KEY_BASE_URL = "ai_base_url"
        private const val KEY_MODEL = "ai_model"
        private const val KEY_SPEECH_LANG = "speech_lang"
        private const val KEY_AUTO_SPEAK = "auto_speak"
        private const val KEY_ORB_SIZE_DP = "orb_size_dp"
        private const val KEY_ORB_THEME = "orb_theme"
        private const val KEY_ORB_OPACITY = "orb_idle_opacity"
        private const val KEY_LOOKUP_MODE = "lookup_mode"
        private const val KEY_SHOW_EN_DEF = "show_en_def"
        private const val KEY_MDX_PATH = "mdx_file_path"
        private const val KEY_MDX_TITLE = "mdx_title"
        private const val KEY_MDX_COUNT = "mdx_entry_count"
        private const val KEY_RETENTION_DAYS = "history_retention_days"
        private const val KEY_LAST_CLEANUP = "last_cleanup_ts"
        private const val KEY_ORB_X = "orb_x"
        private const val KEY_ORB_Y = "orb_y"
        private const val KEY_HISTORY = "word_history"
        private val historyLock = Any()
    }
}
