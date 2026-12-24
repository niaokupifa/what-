package com.whatorb.app.popup

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.whatorb.app.ai.AiDictionaryClient
import com.whatorb.app.data.LookupMode
import com.whatorb.app.data.SettingsRepository
import com.whatorb.app.databinding.ActivityQuickPopupBinding
import com.whatorb.app.dict.DictionaryManager
import com.whatorb.app.lens.SentenceXRayAnalyzer
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Translucent floating popup triggered directly from Android's system text-selection toolbar
 * ("What? 查词" via ACTION_PROCESS_TEXT) or Share menu (ACTION_SEND).
 * Lets users look up words inside any browser, PDF, WeChat, or reader without leaving the app!
 */
class QuickLookupPopupActivity : AppCompatActivity() {

    private lateinit var binding: ActivityQuickPopupBinding
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var dictionaryManager: DictionaryManager
    private val aiClient = AiDictionaryClient()

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var lookupJob: Job? = null

    private var currentQuery: String = ""
    private var currentSpeakTarget: String = ""
    private var currentAnswer: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityQuickPopupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsRepo = SettingsRepository(this)
        dictionaryManager = DictionaryManager(this)
        tts = TextToSpeech(this) { status ->
            isTtsReady = status == TextToSpeech.SUCCESS
            if (isTtsReady) tts?.language = Locale.US
        }

        binding.popupBackdrop.setOnClickListener { finish() }
        binding.btnPopupClose.setOnClickListener { finish() }

        binding.btnPopupAi.setOnClickListener {
            if (currentQuery.isNotBlank()) {
                streamAiAnswer(currentQuery)
            }
        }

        binding.btnPopupStar.setOnClickListener {
            val top = settingsRepo.loadHistory().firstOrNull {
                it.query.equals(currentQuery.take(64), ignoreCase = true)
            }
            if (top != null) {
                val starred = settingsRepo.toggleStar(top.id)
                binding.btnPopupStar.text = if (starred) "⭐ 已收藏" else "☆ 收藏"
                Toast.makeText(this, if (starred) "已永久收藏到生词本" else "已取消收藏", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnPopupSpeak.setOnClickListener {
            val target = currentSpeakTarget.ifBlank { currentQuery }
            if (isTtsReady && target.isNotBlank()) {
                val hasZh = target.any { it in '\u4E00'..'\u9FFF' }
                tts?.language = if (hasZh) Locale.CHINA else Locale.US
                tts?.speak(target, TextToSpeech.QUEUE_FLUSH, null, "popup_tts")
            }
        }

        binding.btnPopupCopy.setOnClickListener {
            if (currentAnswer.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("WhatOrb", currentAnswer))
                binding.btnPopupCopy.text = "已复制"
            }
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        lookupJob?.cancel()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        dictionaryManager.close()
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val rawText = extractTextFromIntent(intent)
        if (rawText.isBlank()) {
            finish()
            return
        }
        currentQuery = rawText
        currentSpeakTarget = rawText
        currentAnswer = ""
        binding.tvPopupWord.text = rawText
        binding.tvPopupBadge.text = "正在秒查…"
        binding.tvPopupAnswer.text = ""
        binding.btnPopupCopy.text = "复制"

        val cfg = settingsRepo.loadConfig()
        lookupJob?.cancel()
        lookupJob = lifecycleScope.launch {
            if (cfg.lookupMode != LookupMode.AI_ONLY && SentenceXRayAnalyzer.isSentence(rawText)) {
                val report = dictionaryManager.analyzeSentenceOffline(rawText)
                val formatted = SentenceXRayAnalyzer.formatReport(report)
                currentAnswer = formatted
                binding.tvPopupBadge.text = "🔬 划词长难句 X-Ray · ${report.elapsedMs}ms（点击任意蓝词可跳查）"
                renderClickableAnswer(formatted, rawText)
                settingsRepo.addHistoryItem(rawText.take(64), formatted)
                return@launch
            }

            if (cfg.lookupMode != LookupMode.AI_ONLY) {
                val hit = dictionaryManager.lookupLocal(cfg, rawText)
                if (hit != null) {
                    currentSpeakTarget = hit.headword
                    currentAnswer = hit.formattedText
                    binding.tvPopupBadge.text = "⚡ 划词秒查 · ${hit.sourceLabel} · ${hit.elapsedMs}ms（点词可连查）"
                    renderClickableAnswer(hit.formattedText, hit.headword)
                    settingsRepo.addHistoryItem(rawText.take(64), hit.formattedText)
                    if (cfg.autoSpeak && isTtsReady) {
                        tts?.language = Locale.US
                        tts?.speak(hit.headword, TextToSpeech.QUEUE_FLUSH, null, "popup_auto_tts")
                    }
                    return@launch
                }
            }

            if (cfg.apiKey.isNotBlank() && (cfg.lookupMode == LookupMode.LOCAL_FIRST || cfg.lookupMode == LookupMode.AI_ONLY)) {
                streamAiAnswer(rawText)
            } else {
                binding.tvPopupBadge.text = "本地词典未收录"
                binding.tvPopupAnswer.text = "未在本地词典中查到「$rawText」。可在 App「词典」页填入 AI API Key 开启自动兜底。"
            }
        }
    }

    private fun streamAiAnswer(query: String) {
        val cfg = settingsRepo.loadConfig()
        if (cfg.apiKey.isBlank()) {
            Toast.makeText(this, "请先在「词典」页填入 AI API Key", Toast.LENGTH_SHORT).show()
            return
        }
        lookupJob?.cancel()
        val isSentence = SentenceXRayAnalyzer.isSentence(query)
        binding.tvPopupBadge.text = "✨ AI ${if (isSentence) "长难句拆解" else "详解"} · ${cfg.provider.displayName}"
        binding.tvPopupAnswer.text = "正在生成…"

        lookupJob = lifecycleScope.launch {
            val sb = StringBuilder()
            try {
                val flow = if (isSentence) {
                    aiClient.askSentenceBreakdownStream(cfg, query)
                } else {
                    aiClient.askStream(cfg, query)
                }
                flow.collect { chunk ->
                    sb.append(chunk)
                    currentAnswer = sb.toString().trim()
                    binding.tvPopupAnswer.text = currentAnswer
                }
                if (currentAnswer.isNotBlank()) {
                    settingsRepo.addHistoryItem(query.take(64), currentAnswer)
                }
            } catch (e: Exception) {
                binding.tvPopupAnswer.text = e.message ?: "请求失败"
            }
        }
    }

    private fun renderClickableAnswer(text: String, currentWord: String) {
        binding.tvPopupAnswer.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        binding.tvPopupAnswer.highlightColor = android.graphics.Color.TRANSPARENT
        binding.tvPopupAnswer.text = com.whatorb.app.overlay.ClickableWordFormatter.linkify(
            text = text,
            currentWord = currentWord,
            onWordClick = { tappedWord ->
                val jumpIntent = Intent().putExtra(Intent.EXTRA_TEXT, tappedWord)
                handleIncomingIntent(jumpIntent)
            }
        )
    }

    companion object {
        internal fun extractTextFromIntent(intent: Intent?): String {
            if (intent == null) return ""
            val fromProcess = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            val fromSend = intent.getStringExtra(Intent.EXTRA_TEXT)
            return (fromProcess ?: fromSend).orEmpty().trim().take(400)
        }
    }
}
