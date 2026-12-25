package com.whatorb.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.whatorb.app.MainActivity
import com.whatorb.app.R
import com.whatorb.app.ai.AiDictionaryClient
import com.whatorb.app.data.LookupMode
import com.whatorb.app.databinding.FragmentHomeBinding
import com.whatorb.app.overlay.FloatingOrbService
import com.whatorb.app.overlay.OrbState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val aiClient = AiDictionaryClient()
    private var quickSearchJob: Job? = null
    private var suggestJob: Job? = null

    private val host: MainActivity
        get() = requireActivity() as MainActivity

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Tapping either the giant centerpiece orb or the prominent CTA launches/stops the floating orb
        binding.previewOrb.setOnClickListener { orb ->
            orb.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            orb.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80L).withEndAction {
                orb.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
            }.start()
            host.toggleFloatingOrb()
        }

        binding.btnToggleOrb.setOnClickListener { btn ->
            btn.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            host.toggleFloatingOrb()
        }

        binding.cardQuickBoxOcr.setOnClickListener {
            if (FloatingOrbService.isRunning.value) {
                val intent = android.content.Intent(requireContext(), FloatingOrbService::class.java).apply {
                    action = FloatingOrbService.ACTION_START_BOX_OCR
                }
                requireContext().startService(intent)
            } else {
                host.toggleFloatingOrb()
            }
        }

        binding.btnGrantOverlay.setOnClickListener {
            host.openOverlayPermissionSettings()
        }

        binding.btnGrantMic.setOnClickListener {
            host.requestMicPermission()
        }

        binding.btnGrantA11y.setOnClickListener {
            val intent = android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            startActivity(intent)
            android.widget.Toast.makeText(
                requireContext(),
                "请在「已下载的应用 / 已安装的服务」中打开「What? 悬浮词灵 · 免弹窗识屏」",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }

        binding.btnQuickSearch.setOnClickListener {
            runQuickSearch()
        }

        binding.etQuickSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                runQuickSearch()
                true
            } else {
                false
            }
        }

        binding.etQuickSearch.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                suggestJob?.cancel()
                val input = s?.toString()?.trim().orEmpty()
                if (input.length < 2) {
                    binding.suggestionList.visibility = View.GONE
                    return
                }
                suggestJob = viewLifecycleOwner.lifecycleScope.launch {
                    kotlinx.coroutines.delay(80L)
                    val suggestions = host.dictionaryManager.suggestPrefix(input, limit = 5)
                    val b = _binding ?: return@launch
                    b.suggestionList.removeAllViews()
                    if (suggestions.isEmpty()) {
                        b.suggestionList.visibility = View.GONE
                        return@launch
                    }
                    b.suggestionList.visibility = View.VISIBLE
                    val ctx = context ?: return@launch
                    for ((word, gloss) in suggestions) {
                        val tv = android.widget.TextView(ctx).apply {
                            text = "$word  ·  $gloss"
                            setTextColor(ctx.getColor(R.color.text_secondary))
                            textSize = 12.5f
                            setPadding(24, 14, 24, 14)
                            setOnClickListener {
                                b.etQuickSearch.setText(word)
                                b.etQuickSearch.setSelection(word.length)
                                b.suggestionList.visibility = View.GONE
                                runQuickSearch()
                            }
                        }
                        b.suggestionList.addView(tv)
                    }
                }
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        binding.wordGraphView.onNodeClickListener = { clickedWord ->
            binding.etQuickSearch.setText(clickedWord)
            binding.suggestionList.visibility = View.GONE
            runQuickSearch()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                FloatingOrbService.isRunning.collect { running ->
                    updateOrbUi(running)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDashboard()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            refreshDashboard()
        }
    }

    fun refreshDashboard() {
        val b = _binding ?: return
        val ctx = context ?: return

        val cfg = host.settingsRepo.loadConfig()
        b.tvHomeModePill.text = cfg.lookupMode.displayName
        b.previewOrb.orbTheme = cfg.orbTheme

        val history = host.settingsRepo.loadHistory()
        b.tvStatHistory.text = history.size.toString()
        b.tvStatStarred.text = history.count { it.starred }.toString()

        val hasOverlay = Settings.canDrawOverlays(ctx)
        if (hasOverlay) {
            b.tvOverlayPermStatus.text = "已授权 · 悬浮球可显示在桌面与任意应用上方"
            b.tvOverlayPermStatus.setTextColor(ctx.getColor(R.color.status_ok))
            b.btnGrantOverlay.text = "已开启"
            b.btnGrantOverlay.isEnabled = false
        } else {
            b.tvOverlayPermStatus.text = "未授权 · 允许悬浮在其他应用上方"
            b.tvOverlayPermStatus.setTextColor(ctx.getColor(R.color.status_warn))
            b.btnGrantOverlay.text = "去授权"
            b.btnGrantOverlay.isEnabled = true
        }

        val hasMic = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            b.tvMicPermStatus.text = "已授权 · 点击悬浮球语音提问"
            b.tvMicPermStatus.setTextColor(ctx.getColor(R.color.status_ok))
            b.btnGrantMic.text = "已开启"
            b.btnGrantMic.isEnabled = false
        } else {
            b.tvMicPermStatus.text = "未授权 · 开启后支持点击悬浮球语音查词"
            b.tvMicPermStatus.setTextColor(ctx.getColor(R.color.status_warn))
            b.btnGrantMic.text = "去授权"
            b.btnGrantMic.isEnabled = true
        }

        val hasA11y = com.whatorb.app.ocr.HawkEyeAccessibilityService.isAvailable()
        if (hasA11y) {
            b.tvA11yPermStatus.text = "已开启 · 长按右滑拉框识屏永久免弹窗！"
            b.tvA11yPermStatus.setTextColor(ctx.getColor(R.color.status_ok))
            b.btnGrantA11y.text = "已开启"
            b.btnGrantA11y.isEnabled = false
        } else if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            b.tvA11yPermStatus.text = "当前系统低于 Android 11，已启用会话持久化免重复授权"
            b.tvA11yPermStatus.setTextColor(ctx.getColor(R.color.text_muted))
            b.btnGrantA11y.text = "无需"
            b.btnGrantA11y.isEnabled = false
        } else {
            b.tvA11yPermStatus.text = "未开启 · 开一次后拉框识屏永久不再弹授权"
            b.tvA11yPermStatus.setTextColor(ctx.getColor(R.color.status_warn))
            b.btnGrantA11y.text = "去开启"
            b.btnGrantA11y.isEnabled = true
        }
    }

    private fun updateOrbUi(running: Boolean) {
        val ctx = context ?: return
        if (running) {
            binding.tvOrbStatus.text = "词灵已悬于桌面 · 切回任意应用即可使用"
            binding.tvOrbStatus.setTextColor(ctx.getColor(R.color.status_ok))
            binding.btnToggleOrb.text = "●  悬浮词灵运行中 · 点击收起"
            binding.btnToggleOrb.setTextColor(ctx.getColor(R.color.status_ok))
            binding.btnToggleOrb.setBackgroundResource(R.drawable.bg_folio_cta_running)
            binding.previewOrb.orbState = OrbState.ANSWERING
        } else {
            binding.tvOrbStatus.text = "词灵静候书页间 · 一键召唤至桌面"
            binding.tvOrbStatus.setTextColor(ctx.getColor(R.color.text_secondary))
            binding.btnToggleOrb.text = "✦  启动桌面悬浮词灵"
            binding.btnToggleOrb.setTextColor(ctx.getColor(R.color.book_ivory))
            binding.btnToggleOrb.setBackgroundResource(R.drawable.bg_folio_cta)
            binding.previewOrb.orbState = OrbState.IDLE
        }
    }

    private fun runQuickSearch() {
        val query = binding.etQuickSearch.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) return

        quickSearchJob?.cancel()
        val cfg = host.settingsRepo.loadConfig()
        binding.tvQuickSource.visibility = View.VISIBLE
        binding.tvQuickResult.visibility = View.VISIBLE
        binding.tvQuickSource.text = "正在查询…"
        binding.tvQuickResult.text = ""

        quickSearchJob = viewLifecycleOwner.lifecycleScope.launch {
            if (cfg.lookupMode != LookupMode.AI_ONLY &&
                com.whatorb.app.lens.SentenceXRayAnalyzer.isSentence(query)
            ) {
                val report = host.dictionaryManager.analyzeSentenceOffline(query)
                val formatted = com.whatorb.app.lens.SentenceXRayAnalyzer.formatReport(report)
                binding.tvQuickSource.text = "🔬 离线长难句 X-Ray · ${report.elapsedMs}ms"
                binding.tvQuickResult.text = formatted
                host.settingsRepo.addHistoryItem(query.take(64), formatted)
                refreshDashboard()
                return@launch
            }

            if (cfg.lookupMode != LookupMode.AI_ONLY) {
                val localHit = host.dictionaryManager.lookupLocal(cfg, query)
                if (localHit != null) {
                    binding.tvQuickSource.text = "⚡ ${localHit.sourceLabel} · ${localHit.elapsedMs}ms"
                    binding.tvQuickResult.text = localHit.formattedText
                    val morph = com.whatorb.app.graph.MorphRootAnalyzer.analyze(localHit.headword)
                    if (morph != null && morph.cognates.isNotEmpty()) {
                        val rootLabel = morph.rootKey?.let { "$it(${morph.rootMeaning.orEmpty()})" }.orEmpty()
                        binding.wordGraphView.setGraph(localHit.headword, rootLabel, morph.cognates)
                        binding.wordGraphView.visibility = View.VISIBLE
                    } else {
                        binding.wordGraphView.visibility = View.GONE
                    }
                    host.settingsRepo.addHistoryItem(query, localHit.formattedText)
                    refreshDashboard()
                    return@launch
                }
            }
            binding.wordGraphView.visibility = View.GONE

            if (cfg.lookupMode == LookupMode.BUILTIN_ONLY || cfg.lookupMode == LookupMode.MDX_ONLY) {
                binding.tvQuickSource.text = "本地词典未命中"
                binding.tvQuickResult.text = "当前纯离线模式下未收录「$query」，可切换到「本地秒查+AI」模式。"
                return@launch
            }

            if (cfg.apiKey.isBlank()) {
                binding.tvQuickSource.text = "离线词库未命中"
                binding.tvQuickResult.text = "内置词库未收录该表达；在「词典」页填入 AI API Key 后可自动解答长句或冷门词。"
                return@launch
            }

            binding.tvQuickSource.text = "✨ AI · ${cfg.provider.displayName} (${cfg.model})"
            val sb = StringBuilder()
            try {
                aiClient.askStream(cfg, query).collect { chunk ->
                    sb.append(chunk)
                    binding.tvQuickResult.text = sb.toString().trim()
                }
                if (sb.isNotBlank()) {
                    host.settingsRepo.addHistoryItem(query, sb.toString().trim())
                    refreshDashboard()
                }
            } catch (e: Exception) {
                binding.tvQuickResult.text = e.message ?: "查询失败"
            }
        }
    }

    override fun onDestroyView() {
        quickSearchJob?.cancel()
        _binding = null
        super.onDestroyView()
    }
}
