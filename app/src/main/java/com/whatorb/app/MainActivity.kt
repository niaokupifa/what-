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
import com.whatorb.app.data.LookupMode
import com.whatorb.app.data.SettingsRepository
import com.whatorb.app.databinding.ActivityMainBinding
import com.whatorb.app.dict.DictionaryManager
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
    private lateinit var dictionaryManager: DictionaryManager
    private val aiClient = AiDictionaryClient()

    private var selectedProvider: AiProvider = AiProvider.DEEPSEEK
    private var selectedLookupMode: LookupMode = LookupMode.LOCAL_FIRST
    private var testJob: Job? = null
    private var suppressProviderAutoFill = false
    private var suppressModeSave = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionUI()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
    }

    private val mdxPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            handleMdxImport(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsRepo = SettingsRepository(this)
        dictionaryManager = DictionaryManager(this)

        setupOrbPreview()
        setupPermissionButtons()
        setupDictionaryControls()
        setupConfigControls()
        setupHistoryControls()
        loadConfigIntoUi()
        observeOrbServiceState()

        // Warm up built-in offline SQLite DB on app open so first lookup is instant
        lifecycleScope.launch {
            dictionaryManager.warmUp(settingsRepo.loadConfig())
        }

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

    override fun onDestroy() {
        dictionaryManager.close()
        super.onDestroy()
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

    private fun setupDictionaryControls() {
        binding.chipGroupLookupMode.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            selectedLookupMode = when (id) {
                R.id.chipModeBuiltinOnly -> LookupMode.BUILTIN_ONLY
                R.id.chipModeMdxOnly -> LookupMode.MDX_ONLY
                R.id.chipModeAiOnly -> LookupMode.AI_ONLY
                else -> LookupMode.LOCAL_FIRST
            }
            updateLookupModeDesc()
            if (!suppressModeSave) {
                saveConfigFromUi(silent = true)
            }
        }

        binding.switchShowEnDef.setOnCheckedChangeListener { _, _ ->
            if (!suppressModeSave) {
                saveConfigFromUi(silent = true)
            }
        }

        binding.btnTestOffline.setOnClickListener {
            val cfg = buildConfigFromUi().copy(lookupMode = LookupMode.BUILTIN_ONLY)
            binding.tvOfflineTestResult.visibility = View.VISIBLE
            binding.tvOfflineTestResult.text = "正在本地秒查 ubiquitous…"
            lifecycleScope.launch {
                val res = dictionaryManager.lookupLocal(cfg, "ubiquitous")
                if (res != null) {
                    binding.tvOfflineTestResult.text =
                        "⚡ ${res.sourceLabel}（耗时 ${res.elapsedMs}ms）：\n${res.formattedText}"
                } else {
                    binding.tvOfflineTestResult.text = "离线词库加载失败，请重试"
                }
            }
        }

        binding.btnImportMdx.setOnClickListener {
            try {
                mdxPickerLauncher.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRemoveMdx.setOnClickListener {
            val cur = settingsRepo.loadConfig()
            dictionaryManager.removeImportedMdx(cur.mdxFilePath)
            settingsRepo.clearMdxInfo()
            FloatingOrbService.refreshConfig(this)
            updateMdxStatusUi(settingsRepo.loadConfig())
            Toast.makeText(this, "已移除自定义 MDX 词典", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleMdxImport(uri: Uri) {
        binding.btnImportMdx.isEnabled = false
        binding.tvMdxStatus.text = "正在导入并解析 MDX 词典索引，请稍候…"
        binding.tvMdxStatus.setTextColor(getColor(R.color.accent_cyan))

        lifecycleScope.launch {
            try {
                val (path, title, entryCount) = dictionaryManager.importMdxFromUri(uri)
                settingsRepo.saveMdxInfo(path, title, entryCount)
                FloatingOrbService.refreshConfig(this@MainActivity)
                updateMdxStatusUi(settingsRepo.loadConfig())
                Toast.makeText(
                    this@MainActivity,
                    "导入成功：$title（$entryCount 词条）",
                    Toast.LENGTH_LONG
                ).show()
            } catch (e: Exception) {
                updateMdxStatusUi(settingsRepo.loadConfig())
                Toast.makeText(
                    this@MainActivity,
                    "导入失败：${e.message ?: "文件格式不受支持"}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                binding.btnImportMdx.isEnabled = true
            }
        }
    }

    private fun updateLookupModeDesc() {
        binding.tvLookupModeDesc.text = when (selectedLookupMode) {
            LookupMode.LOCAL_FIRST ->
                "当前：优先查导入的 MDX → 内置 8.1 万考研/GRE 词库（毫秒秒出），未命中或复杂句子自动走 AI"
            LookupMode.BUILTIN_ONLY ->
                "当前：纯离线查内置 8.1 万考研/GRE/雅思/托福/牛津核心词库，零流量零等待"
            LookupMode.MDX_ONLY ->
                "当前：纯离线查你导入的 MDX 词典（如牛津高阶），在对话条仍可一键点 AI 详解"
            LookupMode.AI_ONLY ->
                "当前：跳过本地词典，每次直接流式调用 DeepSeek / Gemini / OpenAI 解答"
        }
    }

    private fun updateMdxStatusUi(cfg: AiConfig) {
        if (cfg.mdxFilePath.isNotBlank()) {
            val title = cfg.mdxTitle.ifBlank { "已导入词典" }
            val countText = if (cfg.mdxEntryCount > 0) " · ${cfg.mdxEntryCount} 词条" else ""
            binding.tvMdxStatus.text = "已导入：$title$countText（离线秒查已就绪）"
            binding.tvMdxStatus.setTextColor(getColor(R.color.status_ok))
            binding.btnImportMdx.text = "更换 .mdx 词典"
            binding.btnRemoveMdx.visibility = View.VISIBLE
        } else {
            binding.tvMdxStatus.text = "未导入 · 支持导入牛津高阶（OALD）、朗文、柯林斯等标准 .mdx 词典文件，离线毫秒直查"
            binding.tvMdxStatus.setTextColor(getColor(R.color.text_secondary))
            binding.btnImportMdx.text = "导入 .mdx 词典"
            binding.btnRemoveMdx.visibility = View.GONE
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
                binding.tvTestResult.text = "请先填写 API Key 再测试连接（若只用离线词典可不填）"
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

        suppressModeSave = true
        selectedLookupMode = cfg.lookupMode
        val modeChipId = when (cfg.lookupMode) {
            LookupMode.LOCAL_FIRST -> R.id.chipModeLocalFirst
            LookupMode.BUILTIN_ONLY -> R.id.chipModeBuiltinOnly
            LookupMode.MDX_ONLY -> R.id.chipModeMdxOnly
            LookupMode.AI_ONLY -> R.id.chipModeAiOnly
        }
        binding.chipGroupLookupMode.check(modeChipId)
        binding.switchShowEnDef.isChecked = cfg.showEnglishDef
        suppressModeSave = false
        updateLookupModeDesc()
        updateMdxStatusUi(cfg)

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
        val currentStored = settingsRepo.loadConfig()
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
            orbSizeDp = binding.sliderOrbSize.value.toInt(),
            lookupMode = selectedLookupMode,
            showEnglishDef = binding.switchShowEnDef.isChecked,
            mdxFilePath = currentStored.mdxFilePath,
            mdxTitle = currentStored.mdxTitle,
            mdxEntryCount = currentStored.mdxEntryCount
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
