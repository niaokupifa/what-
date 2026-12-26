package com.whatorb.app.ai

import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.AiProvider
import com.whatorb.app.lens.SentenceXRayAnalyzer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class AiDictionaryClient(
    private val httpClient: OkHttpClient = defaultClient()
) {

    fun askStream(
        config: AiConfig,
        query: String,
        systemPrompt: String = SYSTEM_PROMPT
    ): Flow<String> = callbackFlow {
        val cleanQuery = query.trim()
        require(cleanQuery.isNotEmpty()) { "请输入或说出要查询的单词" }
        require(config.apiKey.isNotBlank()) { "请先在 App 设置中填写 API Key" }

        val request = when (config.provider) {
            AiProvider.GEMINI -> buildGeminiRequest(config, cleanQuery, systemPrompt)
            AiProvider.DEEPSEEK, AiProvider.OPENAI, AiProvider.CUSTOM ->
                buildOpenAiRequest(config, cleanQuery, systemPrompt)
        }

        val url = request.url
        // Local HTTP is only used by JVM mock-server tests. The Android manifest disallows cleartext.
        require(url.isHttps || url.host in setOf("localhost", "127.0.0.1", "::1")) {
            "AI 接口需要使用 HTTPS，请检查「词典」页的接口地址"
        }
        val call = httpClient.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        readAnswer(it, config) { chunk -> trySendBlocking(chunk).isSuccess }
                    }
                    close()
                } catch (e: Exception) {
                    close(e)
                }
            }
        })
        // A new word or a dismissed card should also stop a blocked socket read.
        awaitClose { call.cancel() }
    }

    private fun readAnswer(response: Response, config: AiConfig, send: (String) -> Boolean) {
        if (!response.isSuccessful) {
            val detail = extractErrorMessage(response.peekBody(8192).string())
                .replace(config.apiKey.trim(), "•••")
            throw IOException("请求失败 (${response.code})${if (detail.isNotBlank()) "：$detail" else ""}")
        }
        val body = response.body ?: throw IOException("服务端返回空响应")
        val source = body.source()
        val type = response.header("Content-Type").orEmpty()
        val gemini = config.provider == AiProvider.GEMINI
        val stream = type.contains("text/event-stream", ignoreCase = true) ||
            source.rangeEquals(0, SSE_PREFIX)
        if (!stream) {
            val raw = body.string()
            val fullText = if (gemini) parseGeminiChunk(raw) else parseOpenAiNonStream(raw)
            if (fullText.isNullOrBlank()) throw IOException("AI 返回内容为空")
            send(fullText)
            return
        }

        var emitted = false
        while (true) {
            val line = source.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload == "[DONE]") break
            if (payload.isEmpty()) continue
            val chunk = if (gemini) parseGeminiChunk(payload) else parseOpenAiChunk(payload)
            if (!chunk.isNullOrEmpty()) {
                if (!send(chunk)) return
                emitted = true
            }
        }
        if (!emitted) throw IOException("AI 未返回有效内容，请检查模型名称或稍后重试")
    }

    fun explain(config: AiConfig, query: String): Flow<String> = askStream(
        config, query,
        if (SentenceXRayAnalyzer.isSentence(query)) SENTENCE_SYSTEM_PROMPT else SYSTEM_PROMPT
    )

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
        val url = "$base/models/$model:streamGenerateContent?alt=sse"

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
            .header("x-goog-api-key", config.apiKey.trim())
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

        private val SSE_PREFIX = "data:".encodeUtf8()
        private val sharedClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build()
        }

        fun defaultClient(): OkHttpClient = sharedClient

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
