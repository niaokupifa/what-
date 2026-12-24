package com.whatorb.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.whatorb.app.ai.AiDictionaryClient
import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.AiProvider
import com.whatorb.app.data.SettingsRepository
import com.whatorb.app.databinding.ActivityMainBinding
import com.whatorb.app.overlay.FloatingOrbService
import com.whatorb.app.overlay.OrbState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settingsRepo: SettingsRepository
    private val aiClient = AiDictionaryClient()

    private var selectedProvider: AiProvider = AiProvider.DEEPSEEK
    private var testJob: Job? = null
    private var suppressProviderAutoFill = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionUI()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Notification permission is optional but helps foreground notification visibility
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsRepo = SettingsRepository(this)

        setupOrbPreview()
        setupPermissionButtons()
        setupConfigControls()
        setupHistoryControls()
        loadConfigIntoUi()
        observeOrbServiceState()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUI()
        renderHistory()
    }

    private fun setupOrbPreview() {
        var demoIdx = 0
        val states = listOf(OrbState.IDLE, OrbState.LISTENING, OrbState.THINKING, OrbState.ANSWERING)
        binding.previewOrb.setOnClickListener {
            demoIdx = (demoIdx + 1) % states.size
            val next = states[demoIdx]
            binding.previewOrb.orbState = next
            binding.previewOrb.setAudioLevel(if (next == OrbState.LISTENING) 0.72f else 0f)
        }

        binding.btnToggleOrb.setOnClickListener {
            if (FloatingOrbService.isRunning.value) {
                FloatingOrbService.stop(this)
            } else {
                saveConfigFromUi(silent = true)
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "请先授予「悬浮窗权限」后再开启", Toast.LENGTH_SHORT).show()
                    openOverlayPermissionSettings()
                    return@setOnClickListener
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
                FloatingOrbService.start(this)
            }
        }
    }

    private fun setupPermissionButtons() {
        binding.btnGrantOverlay.setOnClickListener {
            openOverlayPermissionSettings()
        }

        binding.btnGrantMic.setOnClickListener {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun setupConfigControls() {
        binding.chipGroupProvider.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val newProvider = when (checkedId) {
                R.id.chipGemini -> AiProvider.GEMINI
                R.id.chipOpenAi -> AiProvider.OPENAI
                R.id.chipCustom -> AiProvider.CUSTOM
                else -> AiProvider.DEEPSEEK
            }
            if (newProvider != selectedProvider) {
                selectedProvider = newProvider
                if (!suppressProviderAutoFill) {
                    binding.etBaseUrl.setText(newProvider.defaultBaseUrl)
                    binding.etModel.setText(newProvider.defaultModel)
                }
            }
        }

        binding.sliderOrbSize.addOnChangeListener { _, value, _ ->
            binding.tvOrbSizeLabel.text = "悬浮球大小 (${value.toInt()}dp)"
        }

        binding.btnSaveConfig.setOnClickListener {
            saveConfigFromUi(silent = false)
        }

        binding.btnTestConnection.setOnClickListener {
            val cfg = buildConfigFromUi()
            settingsRepo.saveConfig(cfg)
            FloatingOrbService.refreshConfig(this)

            if (cfg.apiKey.isBlank()) {
                binding.tvTestResult.visibility = View.VISIBLE
                binding.tvTestResult.setTextColor(getColor(R.color.status_warn))
                binding.tvTestResult.text = "请先填写 API Key 再测试连接"
                return@setOnClickListener
            }

            testJob?.cancel()
            binding.tvTestResult.visibility = View.VISIBLE
            binding.tvTestResult.setTextColor(getColor(R.color.text_secondary))
            binding.tvTestResult.text = "正在测试连接（查词示例：serendipity）…"
            binding.btnTestConnection.isEnabled = false

            testJob = lifecycleScope.launch {
                val sb = StringBuilder()
                try {
                    aiClient.askStream(cfg, "serendipity 是什么意思").collect { chunk ->
                        sb.append(chunk)
                        binding.tvTestResult.setTextColor(getColor(R.color.status_ok))
                        binding.tvTestResult.text = "连接成功：\n${sb.toString().trim()}"
                    }
                } catch (e: Exception) {
                    binding.tvTestResult.setTextColor(getColor(R.color.status_error))
                    binding.tvTestResult.text = "连接失败：${e.message ?: "请检查网络或配置"}"
                } finally {
                    binding.btnTestConnection.isEnabled = true
                }
            }
        }
    }

    private fun setupHistoryControls() {
        binding.btnClearHistory.setOnClickListener {
            settingsRepo.clearHistory()
            renderHistory()
            Toast.makeText(this, "已清空查词记录", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadConfigIntoUi() {
        val cfg = settingsRepo.loadConfig()
        suppressProviderAutoFill = true
        selectedProvider = cfg.provider
        val chipId = when (cfg.provider) {
            AiProvider.DEEPSEEK -> R.id.chipDeepSeek
            AiProvider.GEMINI -> R.id.chipGemini
            AiProvider.OPENAI -> R.id.chipOpenAi
            AiProvider.CUSTOM -> R.id.chipCustom
        }
        binding.chipGroupProvider.check(chipId)
        suppressProviderAutoFill = false

        binding.etApiKey.setText(cfg.apiKey)
        binding.etBaseUrl.setText(cfg.baseUrl)
        binding.etModel.setText(cfg.model)

        if (cfg.speechLanguage.startsWith("en", ignoreCase = true)) {
            binding.chipGroupLang.check(R.id.chipLangEn)
        } else {
            binding.chipGroupLang.check(R.id.chipLangZh)
        }

        binding.switchAutoSpeak.isChecked = cfg.autoSpeak
        val sliderVal = cfg.orbSizeDp.coerceIn(48, 72).toFloat()
        binding.sliderOrbSize.value = sliderVal
        binding.tvOrbSizeLabel.text = "悬浮球大小 (${sliderVal.toInt()}dp)"
    }

    private fun buildConfigFromUi(): AiConfig {
        val speechLang = if (binding.chipGroupLang.checkedChipId == R.id.chipLangEn) {
            "en-US"
        } else {
            "zh-CN"
        }
        return AiConfig(
            provider = selectedProvider,
            apiKey = binding.etApiKey.text?.toString()?.trim().orEmpty(),
            baseUrl = binding.etBaseUrl.text?.toString()?.trim()
                ?.ifBlank { selectedProvider.defaultBaseUrl }
                ?: selectedProvider.defaultBaseUrl,
            model = binding.etModel.text?.toString()?.trim()
                ?.ifBlank { selectedProvider.defaultModel }
                ?: selectedProvider.defaultModel,
            speechLanguage = speechLang,
            autoSpeak = binding.switchAutoSpeak.isChecked,
            orbSizeDp = binding.sliderOrbSize.value.toInt()
        )
    }

    private fun saveConfigFromUi(silent: Boolean) {
        val cfg = buildConfigFromUi()
        settingsRepo.saveConfig(cfg)
        FloatingOrbService.refreshConfig(this)
        if (!silent) {
            Toast.makeText(this, "配置已保存", Toast.LENGTH_SHORT).show()
        }
    }

    private fun observeOrbServiceState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                FloatingOrbService.isRunning.collect { running ->
                    if (running) {
                        binding.tvOrbStatus.text = "悬浮球已开启 · 现在切到桌面或任意 App 试试吧"
                        binding.tvOrbStatus.setTextColor(getColor(R.color.status_ok))
                        binding.btnToggleOrb.text = "关闭悬浮球"
                        binding.btnToggleOrb.setBackgroundColor(getColor(R.color.bg_surface_elevated))
                        binding.previewOrb.orbState = OrbState.ANSWERING
                    } else {
                        binding.tvOrbStatus.text = "悬浮球未开启 · 点击下方按钮启动"
                        binding.tvOrbStatus.setTextColor(getColor(R.color.text_secondary))
                        binding.btnToggleOrb.text = "开启桌面悬浮球"
                        binding.btnToggleOrb.setBackgroundColor(getColor(R.color.accent_violet))
                        binding.previewOrb.orbState = OrbState.IDLE
                    }
                }
            }
        }
    }

    private fun updatePermissionUI() {
        val hasOverlay = Settings.canDrawOverlays(this)
        if (hasOverlay) {
            binding.tvOverlayPermStatus.text = "已授权 · 悬浮球可显示在桌面与任意应用上方"
            binding.tvOverlayPermStatus.setTextColor(getColor(R.color.status_ok))
            binding.btnGrantOverlay.text = "已开启"
            binding.btnGrantOverlay.isEnabled = false
        } else {
            binding.tvOverlayPermStatus.text = "未授权 · 允许悬浮在其他应用上方"
            binding.tvOverlayPermStatus.setTextColor(getColor(R.color.status_warn))
            binding.btnGrantOverlay.text = "去授权"
            binding.btnGrantOverlay.isEnabled = true
        }

        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            binding.tvMicPermStatus.text = "已授权 · 点击悬浮球即可像 Siri 一样语音提问"
            binding.tvMicPermStatus.setTextColor(getColor(R.color.status_ok))
            binding.btnGrantMic.text = "已开启"
            binding.btnGrantMic.isEnabled = false
        } else {
            binding.tvMicPermStatus.text = "未授权 · 开启后支持点击悬浮球语音查词"
            binding.tvMicPermStatus.setTextColor(getColor(R.color.status_warn))
            binding.btnGrantMic.text = "去授权"
            binding.btnGrantMic.isEnabled = true
        }
    }

    private fun renderHistory() {
        val items = settingsRepo.loadHistory()
        binding.historyContainer.removeAllViews()
        if (items.isEmpty()) {
            binding.tvHistoryEmpty.visibility = View.VISIBLE
            return
        }
        binding.tvHistoryEmpty.visibility = View.GONE
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        val inflater = LayoutInflater.from(this)

        items.forEach { item ->
            val card = inflater.inflate(R.layout.item_history, binding.historyContainer, false)
            card.findViewById<TextView>(R.id.tvHistoryQuery).text = item.query
            card.findViewById<TextView>(R.id.tvHistoryAnswer).text = item.answer
            card.findViewById<TextView>(R.id.tvHistoryTime).text =
                if (item.timestamp > 0) fmt.format(Date(item.timestamp)) else ""

            card.setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText(item.query, item.answer))
                Toast.makeText(this, "已复制释义", Toast.LENGTH_SHORT).show()
            }
            binding.historyContainer.addView(card)
        }
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }
}
