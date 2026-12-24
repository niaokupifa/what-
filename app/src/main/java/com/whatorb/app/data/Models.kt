package com.whatorb.app.data

enum class AiProvider(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String
) {
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat"
    ),
    GEMINI(
        id = "gemini",
        displayName = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-2.5-flash"
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini"
    ),
    CUSTOM(
        id = "custom",
        displayName = "自定义兼容",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini"
    );

    companion object {
        fun fromId(id: String?): AiProvider =
            entries.firstOrNull { it.id == id } ?: DEEPSEEK
    }
}

data class AiConfig(
    val provider: AiProvider = AiProvider.DEEPSEEK,
    val apiKey: String = "",
    val baseUrl: String = AiProvider.DEEPSEEK.defaultBaseUrl,
    val model: String = AiProvider.DEEPSEEK.defaultModel,
    val speechLanguage: String = "zh-CN",
    val autoSpeak: Boolean = false,
    val orbSizeDp: Int = 58
)

data class WordHistoryItem(
    val id: Long,
    val query: String,
    val answer: String,
    val timestamp: Long
)
