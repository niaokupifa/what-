package com.whatorb.app.popup

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.whatorb.app.ai.AiDictionaryClient
import com.whatorb.app.data.LookupMode
import com.whatorb.app.data.SettingsRepository
import com.whatorb.app.databinding.ActivityQuickPopupBinding
import com.whatorb.app.dict.DictionaryManager
import com.whatorb.app.lens.SentenceXRayAnalyzer
import com.whatorb.app.ui.bindFavorite
import kotlinx.coroutines.CancellationException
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

        val dm = resources.displayMetrics
        val maxCardPx = (440f * dm.density).toInt()
        val availablePx = dm.widthPixels - (40f * dm.density).toInt()
        if (availablePx > maxCardPx) {
            binding.popupCard.layoutParams = binding.popupCard.layoutParams.apply {
                width = maxCardPx
            }
        }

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
        setIntent(intent)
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
        lookupJob?.cancel()
        tts?.stop()
        currentQuery = rawText
        currentSpeakTarget = rawText
        currentAnswer = ""
        binding.tvPopupWord.text = rawText
        binding.tvPopupBadge.text = "正在查询…"
        binding.tvPopupAnswer.text = ""
        binding.popupScroll.scrollTo(0, 0)
        binding.btnPopupCopy.text = "复制"
        binding.btnPopupStar.visibility = View.GONE
        binding.btnPopupCopy.isEnabled = false
        binding.btnPopupAi.isEnabled = true

        val cfg = settingsRepo.loadConfig()
        lookupJob = lifecycleScope.launch {
            val hit = dictionaryManager.lookupLocal(cfg, rawText)
            if (hit != null) {
                currentSpeakTarget = hit.headword
                binding.tvPopupBadge.text = "${hit.sourceLabel} · ${hit.elapsedMs} ms"
                if (hit.isError) {
                    binding.tvPopupAnswer.text = hit.formattedText
                    return@launch
                }
                currentAnswer = hit.formattedText
                renderClickableAnswer(hit.linkedText, hit.headword)
                currentQuery = hit.lookupTerm
                rememberAnswer(hit.lookupTerm)
                if (cfg.autoSpeak && isTtsReady && !hit.isSentence) {
                    tts?.language = Locale.US
                    tts?.speak(hit.headword, TextToSpeech.QUEUE_FLUSH, null, "popup_auto_tts")
                }
                return@launch
            }

            // This activity is exported. Receiving an intent is not consent to use a paid API.
            binding.tvPopupBadge.text = if (cfg.lookupMode == LookupMode.AI_ONLY) "等待确认" else "本地词典未收录"
            binding.tvPopupAnswer.text = if (cfg.apiKey.isNotBlank()) {
                "点「AI 详解」后才会将文本发送给 ${cfg.provider.displayName}。"
            } else {
                "请检查拼写，或在「词典」页配置 AI。"
            }
        }
    }

    private suspend fun rememberAnswer(query: String) {
        val history = settingsRepo.history
        val item = history.remember(query, currentAnswer)
        binding.btnPopupStar.bindFavorite(history, lifecycleScope, item)
        binding.btnPopupCopy.isEnabled = true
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
        binding.btnPopupAi.isEnabled = false
        binding.btnPopupStar.visibility = View.GONE
        binding.btnPopupCopy.isEnabled = false
        binding.btnPopupCopy.text = "复制"
        binding.popupScroll.scrollTo(0, 0)
        currentAnswer = ""

        lookupJob = lifecycleScope.launch {
            val sb = StringBuilder()
            try {
                aiClient.explain(cfg, query).collect { chunk ->
                    sb.append(chunk)
                    currentAnswer = sb.toString().trim()
                    binding.tvPopupAnswer.text = currentAnswer
                }
                if (currentAnswer.isNotBlank()) {
                    rememberAnswer(query)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.tvPopupAnswer.text = e.message ?: "请求失败"
            }
            binding.btnPopupAi.isEnabled = true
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
            val fromSend = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            return (fromProcess ?: fromSend).orEmpty().trim().take(400)
        }
    }
}
