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

enum class LookupMode(
    val id: String,
    val displayName: String
) {
    LOCAL_FIRST("local_first", "本地优先"),
    BUILTIN_ONLY("builtin_only", "仅内置词库"),
    MDX_ONLY("mdx_only", "仅MDX词典"),
    AI_ONLY("ai_only", "仅 AI");

    val usesBuiltIn get() = this == LOCAL_FIRST || this == BUILTIN_ONLY
    val usesMdx get() = this == LOCAL_FIRST || this == MDX_ONLY

    companion object {
        fun fromId(id: String?): LookupMode =
            entries.firstOrNull { it.id == id } ?: LOCAL_FIRST
    }
}

enum class OrbTheme(
    val id: String,
    val displayName: String
) {
    AURORA("aurora", "Siri 极光"),
    CYBER("cyber", "赛博青霓"),
    SUNSET("sunset", "琥珀暖金"),
    INK("ink", "极简护眼");

    companion object {
        fun fromId(id: String?): OrbTheme =
            entries.firstOrNull { it.id == id } ?: AURORA
    }
}

data class AiConfig(
    val provider: AiProvider = AiProvider.DEEPSEEK,
    val apiKey: String = "",
    val baseUrl: String = AiProvider.DEEPSEEK.defaultBaseUrl,
    val model: String = AiProvider.DEEPSEEK.defaultModel,
    val speechLanguage: String = "zh-CN",
    val autoSpeak: Boolean = false,
    val orbSizeDp: Int = 58,
    val orbTheme: OrbTheme = OrbTheme.AURORA,
    val orbIdleOpacityPercent: Int = 88,
    val lookupMode: LookupMode = LookupMode.LOCAL_FIRST,
    val showEnglishDef: Boolean = true,
    val mdxFilePath: String = "",
    val mdxTitle: String = "",
    val mdxEntryCount: Long = 0L,
    val historyRetentionDays: Int = 7,
    val lastCleanupTimestamp: Long = 0L
)

data class WordHistoryItem(
    val id: Long,
    val query: String,
    val answer: String,
    val timestamp: Long,
    val starred: Boolean = false,
    val repetitions: Int = 0,
    val intervalDays: Int = 0,
    val easeFactor: Float = 2.5f,
    val nextReviewAt: Long = 0L,
    val reviewCount: Int = 0
)
