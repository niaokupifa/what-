package com.whatorb.app.ai

import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.AiProvider
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AiDictionaryClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: AiDictionaryClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = AiDictionaryClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun resolveOpenAiUrlHandlesAllCommonFormats() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiDictionaryClient.resolveOpenAiUrl("https://api.deepseek.com")
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiDictionaryClient.resolveOpenAiUrl("https://api.deepseek.com/v1/")
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiDictionaryClient.resolveOpenAiUrl("https://api.openai.com/v1/chat/completions")
        )
    }

    @Test
    fun streamsOpenAiCompatibleSseChunks() = runTest {
        val sseBody = """
            data: {"choices":[{"delta":{"content":"ephemeral "}}]}
            
            data: {"choices":[{"delta":{"content":"短暂的"}}]}
            
            data: [DONE]
        """.trimIndent()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody(sseBody)
        )

        val config = AiConfig(
            provider = AiProvider.DEEPSEEK,
            apiKey = "sk-test-key",
            baseUrl = server.url("/v1").toString(),
            model = "deepseek-chat"
        )

        val chunks = client.askStream(config, "ephemeral 是什么意思").toList()
        assertEquals(listOf("ephemeral ", "短暂的"), chunks)

        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-test-key", recorded.getHeader("Authorization"))
    }

    @Test
    fun streamsGeminiNativeSseChunks() = runTest {
        val sseBody = """
            data: {"candidates":[{"content":{"parts":[{"text":"serendipity "}]}}]}
            
            data: {"candidates":[{"content":{"parts":[{"text":"意外惊喜"}]}}]}
        """.trimIndent()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody(sseBody)
        )

        val config = AiConfig(
            provider = AiProvider.GEMINI,
            apiKey = "gemini-test-key",
            baseUrl = server.url("/v1beta").toString(),
            model = "gemini-2.5-flash"
        )

        val chunks = client.askStream(config, "serendipity").toList()
        assertEquals(listOf("serendipity ", "意外惊喜"), chunks)

        val recorded = server.takeRequest()
        assertTrue(recorded.path!!.contains("/v1beta/models/gemini-2.5-flash:streamGenerateContent"))
        assertTrue(recorded.path!!.contains("alt=sse"))
        assertTrue(!recorded.path!!.contains("gemini-test-key"))
        assertEquals("gemini-test-key", recorded.getHeader("x-goog-api-key"))
    }

    @Test
    fun handlesNonStreamingOpenAiJsonFallback() = runTest {
        val jsonBody = """
            {"choices":[{"message":{"role":"assistant","content":"ubiquitous 无处不在的"}}]}
        """.trimIndent()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(jsonBody)
        )

        val config = AiConfig(
            provider = AiProvider.OPENAI,
            apiKey = "sk-test",
            baseUrl = server.url("/v1").toString(),
            model = "gpt-4o-mini"
        )

        val chunks = client.askStream(config, "ubiquitous").toList()
        assertEquals(listOf("ubiquitous 无处不在的"), chunks)
    }

    @Test
    fun parsesReadableErrorMessageOnHttpFailure() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"message":"Invalid API key provided"}}""")
        )

        val config = AiConfig(
            provider = AiProvider.DEEPSEEK,
            apiKey = "bad-key",
            baseUrl = server.url("/v1").toString(),
            model = "deepseek-chat"
        )

        var caughtMessage = ""
        try {
            client.askStream(config, "hello").toList()
        } catch (e: Exception) {
            caughtMessage = e.message.orEmpty()
        }

        assertTrue(caughtMessage.contains("401"))
        assertTrue(caughtMessage.contains("Invalid API key provided"))
    }

    @Test
    fun respectsStreamTerminatorEvenIfMoreEventsFollow() = runTest {
        server.enqueue(MockResponse().setBody("""
            data: {"choices":[{"delta":{"content":"first"}}]}
            data: [DONE]
            data: {"choices":[{"delta":{"content":"stale"}}]}
        """.trimIndent()))
        val config = AiConfig(apiKey = "test", baseUrl = server.url("/v1").toString())
        assertEquals(listOf("first"), client.askStream(config, "hello").toList())
    }

    @Test
    fun jsonWithDataInTheAnswerIsNotAnEventStream() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"data: 数据"}}]}"""))
        val config = AiConfig(apiKey = "test", baseUrl = server.url("/v1").toString())
        assertEquals(listOf("data: 数据"), client.askStream(config, "data").toList())
    }

    @Test
    fun redactsEchoedKeyAndDoesNotFollowRedirects() = runTest {
        val cfg = AiConfig(apiKey = "private-test", baseUrl = server.url("/v1").toString())
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/next")
            .setBody("""{"error":{"message":"bad private-test"}}"""))
        val failure = runCatching { client.askStream(cfg, "hello").toList() }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("307"))
        assertTrue(!failure?.message.orEmpty().contains("private-test"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun disallowsRemoteCleartextBeforeMakingARequest() = runTest {
        val cfg = AiConfig(apiKey = "private-test", baseUrl = "http://example.invalid/v1")
        val failure = runCatching { client.askStream(cfg, "hello").toList() }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }
}
