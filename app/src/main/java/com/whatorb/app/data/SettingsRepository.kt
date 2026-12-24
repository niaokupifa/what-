package com.whatorb.app.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): AiConfig {
        val provider = AiProvider.fromId(prefs.getString(KEY_PROVIDER, AiProvider.DEEPSEEK.id))
        val apiKey = prefs.getString(KEY_API_KEY, "") ?: ""
        val baseUrl = prefs.getString(KEY_BASE_URL, provider.defaultBaseUrl)
            ?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl
        val model = prefs.getString(KEY_MODEL, provider.defaultModel)
            ?.takeIf { it.isNotBlank() } ?: provider.defaultModel
        val speechLang = prefs.getString(KEY_SPEECH_LANG, "zh-CN") ?: "zh-CN"
        val autoSpeak = prefs.getBoolean(KEY_AUTO_SPEAK, false)
        val orbSizeDp = prefs.getInt(KEY_ORB_SIZE_DP, 58).coerceIn(46, 76)

        return AiConfig(
            provider = provider,
            apiKey = apiKey,
            baseUrl = baseUrl,
            model = model,
            speechLanguage = speechLang,
            autoSpeak = autoSpeak,
            orbSizeDp = orbSizeDp
        )
    }

    fun saveConfig(config: AiConfig) {
        prefs.edit()
            .putString(KEY_PROVIDER, config.provider.id)
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_MODEL, config.model.trim())
            .putString(KEY_SPEECH_LANG, config.speechLanguage)
            .putBoolean(KEY_AUTO_SPEAK, config.autoSpeak)
            .putInt(KEY_ORB_SIZE_DP, config.orbSizeDp.coerceIn(46, 76))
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
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        WordHistoryItem(
                            id = obj.optLong("id", i.toLong()),
                            query = obj.optString("query"),
                            answer = obj.optString("answer"),
                            timestamp = obj.optLong("timestamp", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addHistoryItem(query: String, answer: String) {
        val trimmedQuery = query.trim()
        val trimmedAnswer = answer.trim()
        if (trimmedQuery.isEmpty() || trimmedAnswer.isEmpty()) return

        val existing = loadHistory().toMutableList()
        val now = System.currentTimeMillis()
        existing.add(0, WordHistoryItem(now, trimmedQuery, trimmedAnswer, now))
        val capped = existing.take(MAX_HISTORY_ITEMS)

        val jsonArray = JSONArray()
        capped.forEach { item ->
            jsonArray.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("query", item.query)
                    put("answer", item.answer)
                    put("timestamp", item.timestamp)
                }
            )
        }
        prefs.edit().putString(KEY_HISTORY, jsonArray.toString()).apply()
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    companion object {
        private const val PREFS_NAME = "what_orb_prefs"
        private const val KEY_PROVIDER = "ai_provider"
        private const val KEY_API_KEY = "ai_api_key"
        private const val KEY_BASE_URL = "ai_base_url"
        private const val KEY_MODEL = "ai_model"
        private const val KEY_SPEECH_LANG = "speech_lang"
        private const val KEY_AUTO_SPEAK = "auto_speak"
        private const val KEY_ORB_SIZE_DP = "orb_size_dp"
        private const val KEY_ORB_X = "orb_x"
        private const val KEY_ORB_Y = "orb_y"
        private const val KEY_HISTORY = "word_history"
        private const val MAX_HISTORY_ITEMS = 40
    }
}
