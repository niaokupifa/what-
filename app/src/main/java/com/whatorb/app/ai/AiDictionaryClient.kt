package com.whatorb.app.ai

import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.AiProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class AiDictionaryClient(
    private val httpClient: OkHttpClient = defaultClient()
) {

    fun askStream(
        config: AiConfig,
        query: String,
        systemPrompt: String = SYSTEM_PROMPT
    ): Flow<String> = flow {
        val cleanQuery = query.trim()
        require(cleanQuery.isNotEmpty()) { "请输入或说出要查询的单词" }
        require(config.apiKey.isNotBlank()) { "请先在 App 设置中填写 API Key" }

        val request = when (config.provider) {
            AiProvider.GEMINI -> buildGeminiRequest(config, cleanQuery, systemPrompt)
            AiProvider.DEEPSEEK, AiProvider.OPENAI, AiProvider.CUSTOM ->
                buildOpenAiRequest(config, cleanQuery, systemPrompt)
        }

        val call = httpClient.newCall(request)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                val errorBody = response.body?.string().orEmpty()
                val detail = extractErrorMessage(errorBody)
                throw IOException("请求失败 (${response.code})${if (detail.isNotBlank()) "：$detail" else ""}")
            }

            val body = response.body ?: throw IOException("服务端返回空响应")
            val contentType = response.header("Content-Type").orEmpty().lowercase()

            // Handle standard SSE streaming responses
            if (contentType.contains("text/event-stream") || contentType.contains("stream")) {
                val source = body.source()
                var emittedAny = false
                while (coroutineContext.isActive && !source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload.isEmpty() || payload == "[DONE]") continue

                    val chunk = when (config.provider) {
                        AiProvider.GEMINI -> parseGeminiChunk(payload)
                        else -> parseOpenAiChunk(payload)
                    }
                    if (!chunk.isNullOrEmpty()) {
                        emittedAny = true
                        emit(chunk)
                    }
                }
                if (!emittedAny) {
                    throw IOException("AI 未返回有效内容，请检查模型名称或稍后重试")
                }
            } else {
                // Graceful fallback for non-streaming JSON proxies or SSE without content-type header
                val raw = body.string()
                if (raw.contains("data:")) {
                    var emittedAny = false
                    raw.lineSequence().forEach { line ->
                        if (line.startsWith("data:")) {
                            val payload = line.removePrefix("data:").trim()
                            if (payload.isNotEmpty() && payload != "[DONE]") {
                                val chunk = when (config.provider) {
                                    AiProvider.GEMINI -> parseGeminiChunk(payload)
                                    else -> parseOpenAiChunk(payload)
                                }
                                if (!chunk.isNullOrEmpty()) {
                                    emittedAny = true
                                    emit(chunk)
                                }
                            }
                        }
                    }
                    if (!emittedAny) throw IOException("无法解析模型返回的流式数据")
                } else {
                    val fullText = when (config.provider) {
                        AiProvider.GEMINI -> parseGeminiChunk(raw)
                        else -> parseOpenAiNonStream(raw)
                    }
                    if (fullText.isNullOrBlank()) {
                        throw IOException("AI 返回内容为空")
                    }
                    emit(fullText)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    fun askSentenceBreakdownStream(config: AiConfig, sentence: String): Flow<String> =
        askStream(config, sentence, SENTENCE_SYSTEM_PROMPT)

    internal fun buildOpenAiRequest(
        config: AiConfig,
        query: String,
        systemPrompt: String = SYSTEM_PROMPT
    ): Request {
        val url = resolveOpenAiUrl(config.baseUrl)
        val payload = JSONObject().apply {
            put("model", config.model.ifBlank { config.provider.defaultModel })
            put("stream", true)
            put("temperature", 0.3)
            put("max_tokens", 360)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", query)
                    })
                }
            )
        }

        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    internal fun buildGeminiRequest(
        config: AiConfig,
        query: String,
        systemPrompt: String = SYSTEM_PROMPT
    ): Request {
        val base = config.baseUrl.trim().trimEnd('/')
            .ifBlank { AiProvider.GEMINI.defaultBaseUrl }
        val model = config.model.trim().ifBlank { AiProvider.GEMINI.defaultModel }
        val url = "$base/models/$model:streamGenerateContent?alt=sse&key=${config.apiKey.trim()}"

        val payload = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().apply {
                    put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemPrompt))
                    )
                }
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", query))
                        )
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.3)
                    put("maxOutputTokens", 320)
                }
            )
        }

        return Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        const val SYSTEM_PROMPT = """你是手机桌面上的“悬浮词灵”语音查词助手，回答会直接显示在悬浮球右侧的小对话条里。
规则：
1. 回答必须简明、清晰、直击重点，适合手机悬浮条一眼看懂，不要寒暄废话。
2. 当用户询问单词、短语或表达（如“ephemeral 是什么意思”、“这个词怎么读”）时，优先用紧凑格式回复：
单词 /音标/ · 词性
释义：1-2 个最常用中文意思
例句：1 句简短实用例句（附简短中文翻译）
3. 若用户问近义词辨析或其他语言问题，用 2-4 行精炼回答。
4. 保持纯文本排版干净，不使用 ### 标题或 Markdown 表格。"""

        const val SENTENCE_SYSTEM_PROMPT = """你是考研/学术论文长难句拆解专家，回答显示在手机悬浮条中，必须紧凑清晰、不使用 ### 符号：
严格按以下结构输出：
【精准译文】自然流畅的中文翻译
【句子主干】提炼主语 + 谓语 + 宾语（附简译）
【结构拆解】1-3 条关键从句/修饰成分说明
【关键词义】挑出 2-3 个语境高频词给精准中文义"""

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        internal fun resolveOpenAiUrl(baseUrl: String): String {
            val cleaned = baseUrl.trim().trimEnd('/')
            return when {
                cleaned.endsWith("/chat/completions") -> cleaned
                cleaned.endsWith("/v1") -> "$cleaned/chat/completions"
                cleaned.matches(Regex(".*/v\\d+$")) -> "$cleaned/chat/completions"
                else -> "$cleaned/v1/chat/completions"
            }
        }

        internal fun parseOpenAiChunk(jsonStr: String): String? {
            return try {
                val obj = JSONObject(jsonStr)
                val choices = obj.optJSONArray("choices") ?: return null
                if (choices.length() == 0) return null
                val first = choices.getJSONObject(0)
                val delta = first.optJSONObject("delta") ?: return null
                if (delta.isNull("content")) null else delta.optString("content", "")
            } catch (_: Exception) {
                null
            }
        }

        internal fun parseOpenAiNonStream(jsonStr: String): String? {
            return try {
                val obj = JSONObject(jsonStr)
                val choices = obj.optJSONArray("choices") ?: return null
                if (choices.length() == 0) return null
                val msg = choices.getJSONObject(0).optJSONObject("message") ?: return null
                if (msg.isNull("content")) null else msg.optString("content", "")
            } catch (_: Exception) {
                null
            }
        }

        internal fun parseGeminiChunk(jsonStr: String): String? {
            return try {
                val obj = JSONObject(jsonStr)
                val candidates = obj.optJSONArray("candidates") ?: return null
                if (candidates.length() == 0) return null
                val content = candidates.getJSONObject(0).optJSONObject("content") ?: return null
                val parts = content.optJSONArray("parts") ?: return null
                val sb = StringBuilder()
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i)
                    if (part != null && !part.isNull("text")) {
                        sb.append(part.optString("text", ""))
                    }
                }
                sb.toString().takeIf { it.isNotEmpty() }
            } catch (_: Exception) {
                null
            }
        }

        internal fun extractErrorMessage(body: String): String {
            if (body.isBlank()) return ""
            return try {
                val obj = JSONObject(body)
                val err = obj.optJSONObject("error")
                when {
                    err != null -> err.optString("message", "").take(120)
                    obj.has("message") -> obj.optString("message", "").take(120)
                    else -> body.take(120)
                }
            } catch (_: Exception) {
                body.take(120)
            }
        }
    }
}
