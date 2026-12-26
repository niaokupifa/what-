package com.whatorb.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.chip.Chip
import com.whatorb.app.MainActivity
import com.whatorb.app.R
import com.whatorb.app.ai.AiDictionaryClient
import com.whatorb.app.data.LookupMode
import com.whatorb.app.databinding.FragmentHomeBinding
import com.whatorb.app.overlay.FloatingOrbService
import com.whatorb.app.overlay.OrbState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val aiClient = AiDictionaryClient()
    private var quickSearchJob: Job? = null
    private var suggestJob: Job? = null
    private var lookupTerm = ""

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
                getString(R.string.capture_hint, getString(R.string.capture_label)),
                android.widget.Toast.LENGTH_LONG
            ).show()
        }

        binding.btnOpenQuickSearch.setOnClickListener {
            expandQuickSearch(focusKeyboard = true)
        }

        binding.btnCloseQuickSearch.setOnClickListener {
            collapseQuickSearch()
        }

        binding.btnQuickSearch.setOnClickListener {
            runQuickSearch()
        }

        binding.btnQuickAi.setOnClickListener { runQuickSearch(askAi = true) }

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
                lookupTerm = ""
                binding.spellingAlternatives.visibility = View.GONE
                suggestJob?.cancel()
                quickSearchJob?.cancel()
                binding.suggestionList.visibility = View.GONE
                binding.quickActions.visibility = View.GONE
                binding.wordGraphView.visibility = View.GONE
                binding.tvQuickResult.visibility = View.GONE
                binding.tvQuickSource.visibility = View.GONE
                val input = s?.toString()?.trim().orEmpty()
                if (input.length !in 2..64 || !input.first().isLetter() ||
                    input.first().code > 127 || !host.settingsRepo.loadConfig().lookupMode.usesBuiltIn
                ) return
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
                            val density = resources.displayMetrics.density
                            val inset = (14 * density).toInt()
                            setPadding(inset, 0, inset, 0)
                            minHeight = (48 * density).toInt()
                            gravity = android.view.Gravity.CENTER_VERTICAL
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
                launch { FloatingOrbService.isRunning.collect { updateOrbUi(it) } }
                launch {
                    host.settingsRepo.history.changes.collectLatest {
                        if (!isHidden) refreshCounts()
                    }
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
        b.tvHomeModePill.text = if (cfg.lookupMode == LookupMode.LOCAL_FIRST && cfg.apiKey.isNotBlank()) {
            "本地优先 · AI 补查"
        } else cfg.lookupMode.displayName
        b.previewOrb.orbTheme = cfg.orbTheme
        if (!isHidden) viewLifecycleOwner.lifecycleScope.launch { refreshCounts() }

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
            b.tvA11yPermStatus.text = "已开启 · 框选确认后在本机识别文字"
            b.tvA11yPermStatus.setTextColor(ctx.getColor(R.color.status_ok))
            b.btnGrantA11y.text = "已开启"
            b.btnGrantA11y.isEnabled = false
        } else if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            b.tvA11yPermStatus.text = "Android 11 以下需通过系统授权截屏"
            b.tvA11yPermStatus.setTextColor(ctx.getColor(R.color.text_muted))
            b.btnGrantA11y.text = "无需"
            b.btnGrantA11y.isEnabled = false
        } else {
            b.tvA11yPermStatus.text = "可选。也可在框选时按系统提示授权截屏"
            b.tvA11yPermStatus.setTextColor(ctx.getColor(R.color.status_warn))
            b.btnGrantA11y.text = "去开启"
            b.btnGrantA11y.isEnabled = true
        }
    }

    private fun expandQuickSearch(focusKeyboard: Boolean) {
        val b = _binding ?: return
        b.btnOpenQuickSearch.visibility = View.GONE
        b.searchInputRow.visibility = View.VISIBLE
        if (focusKeyboard) {
            b.etQuickSearch.requestFocus()
            b.etQuickSearch.post {
                val win = activity?.window ?: return@post
                androidx.core.view.WindowCompat.getInsetsController(win, b.etQuickSearch)
                    .show(androidx.core.view.WindowInsetsCompat.Type.ime())
            }
        }
    }

    private fun collapseQuickSearch() {
        val b = _binding ?: return
        activity?.window?.let { win ->
            androidx.core.view.WindowCompat.getInsetsController(win, b.root)
                .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        }
        b.etQuickSearch.clearFocus()
        b.homeRootContainer.requestFocus()
        b.suggestionList.visibility = View.GONE
        b.searchInputRow.visibility = View.GONE
        b.btnOpenQuickSearch.visibility = View.VISIBLE
    }

    private fun updateOrbUi(running: Boolean) {
        val ctx = context ?: return
        if (running) {
            binding.tvOrbStatus.text = "词灵已悬于桌面 · 切回任意应用即可使用"
            binding.tvOrbStatus.setTextColor(ctx.getColor(R.color.status_ok))
            binding.btnToggleOrb.text = "●  悬浮词灵运行中 · 点击收起"
            binding.btnToggleOrb.setTextColor(ctx.getColor(R.color.status_ok))
            binding.btnToggleOrb.setBackgroundResource(R.drawable.bg_folio_cta_running)
            binding.previewOrb.lowPowerIdle = true
            binding.previewOrb.orbState = OrbState.IDLE
        } else {
            binding.tvOrbStatus.text = "词灵静候书页间 · 一键召唤至桌面"
            binding.tvOrbStatus.setTextColor(ctx.getColor(R.color.text_secondary))
            binding.btnToggleOrb.text = "✦  开启桌面悬浮词灵"
            binding.btnToggleOrb.setTextColor(ctx.getColor(R.color.book_ivory))
            binding.btnToggleOrb.setBackgroundResource(R.drawable.bg_folio_cta)
            binding.previewOrb.lowPowerIdle = false
            binding.previewOrb.orbState = OrbState.IDLE
        }
    }

    private fun runQuickSearch(askAi: Boolean = false) {
        val query = if (askAi) lookupTerm else binding.etQuickSearch.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) {
            expandQuickSearch(focusKeyboard = true)
            return
        }
        suggestJob?.cancel()
        quickSearchJob?.cancel()
        binding.suggestionList.visibility = View.GONE
        binding.wordGraphView.visibility = View.GONE
        binding.quickActions.visibility = View.GONE
        binding.spellingAlternatives.visibility = View.GONE
        binding.etQuickSearch.clearFocus()
        androidx.core.view.WindowCompat.getInsetsController(host.window, binding.root)
            .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        val cfg = host.settingsRepo.loadConfig()
        binding.tvQuickSource.visibility = View.VISIBLE
        binding.tvQuickResult.visibility = View.VISIBLE
        binding.tvQuickSource.text = "正在查询…"
        binding.tvQuickResult.text = ""

        quickSearchJob = viewLifecycleOwner.lifecycleScope.launch {
            if (!askAi) {
                val hit = host.dictionaryManager.lookupLocal(cfg, query)
                if (hit != null) {
                    binding.tvQuickSource.text = "${hit.sourceLabel} · ${hit.elapsedMs} ms"
                    binding.tvQuickResult.text = if (!hit.isError && !hit.isSentence && hit.formattedText.startsWith(hit.headword)) {
                        styleEntry(hit.formattedText, hit.headword)
                    } else hit.formattedText
                    if (hit.isError) return@launch
                    if (hit.alternatives.isNotEmpty()) showAlternatives(hit.alternatives)
                    val morph = if (hit.isSentence) null else com.whatorb.app.graph.MorphRootAnalyzer.analyze(hit.headword)
                    if (morph != null && morph.cognates.isNotEmpty()) {
                        val rootLabel = morph.rootKey?.let { "$it(${morph.rootMeaning.orEmpty()})" }.orEmpty()
                        binding.wordGraphView.setGraph(hit.headword, rootLabel, morph.cognates)
                        binding.wordGraphView.visibility = View.VISIBLE
                    }
                    rememberResult(hit.lookupTerm, hit.formattedText, showAi = cfg.apiKey.isNotBlank())
                    return@launch
                }
            }

            if (!askAi && (cfg.lookupMode == LookupMode.BUILTIN_ONLY || cfg.lookupMode == LookupMode.MDX_ONLY)) {
                binding.tvQuickSource.text = "本地词典未命中"
                binding.tvQuickResult.text = "没有找到「$query」。请检查拼写，或到「词典」切换查词模式。"
                return@launch
            }

            if (cfg.apiKey.isBlank()) {
                binding.tvQuickSource.text = if (cfg.lookupMode == LookupMode.AI_ONLY) "尚未配置 AI" else "离线词库未命中"
                binding.tvQuickResult.text = "请检查拼写，或在「词典」页配置 AI。只用离线词库时请选择「本地优先」。"
                return@launch
            }

            binding.tvQuickSource.text = "✨ AI · ${cfg.provider.displayName} (${cfg.model})"
            val sb = StringBuilder()
            try {
                aiClient.explain(cfg, query).collect { chunk ->
                    sb.append(chunk)
                    binding.tvQuickResult.text = sb.toString().trim()
                }
                if (sb.isNotBlank()) {
                    rememberResult(query, sb.toString().trim(), showAi = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.tvQuickResult.text = e.message ?: "查询失败"
            }
        }
    }

    private fun showAlternatives(words: List<String>) = with(binding.spellingAlternatives) {
        removeAllViews()
        for (word in words) {
            addView(Chip(context).apply {
                text = word
                isCheckable = false
                setOnClickListener {
                    binding.etQuickSearch.setText(word)
                    binding.etQuickSearch.setSelection(word.length)
                    runQuickSearch()
                }
            })
        }
        visibility = View.VISIBLE
    }

    private fun styleEntry(text: String, word: String) = SpannableString(text).apply {
        val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, word.length, flags)
        setSpan(RelativeSizeSpan(1.35f), 0, word.length, flags)
        val details = text.indexOf("\n\n")
        if (details >= 0) {
            setSpan(RelativeSizeSpan(0.88f), details, length, flags)
            setSpan(ForegroundColorSpan(requireContext().getColor(R.color.text_secondary)), details, length, flags)
        }
    }

    private suspend fun refreshCounts() {
        val history = host.settingsRepo.history
        val counts = history.counts()
        val b = _binding ?: return
        b.tvStatHistory.text = counts.total.toString()
        b.tvStatStarred.text = counts.starred.toString()
        if (b.quickActions.visibility == View.VISIBLE) {
            val term = lookupTerm
            val item = history.find(term)
            if (term == lookupTerm && b.quickActions.visibility == View.VISIBLE) {
                b.btnQuickStar.bindFavorite(history, viewLifecycleOwner.lifecycleScope, item)
            }
        }
    }

    private suspend fun rememberResult(query: String, answer: String, showAi: Boolean) {
        val history = host.settingsRepo.history
        val card = history.remember(query, answer)
        lookupTerm = query
        binding.btnQuickStar.bindFavorite(history, viewLifecycleOwner.lifecycleScope, card)
        binding.quickActions.visibility = View.VISIBLE
        binding.btnQuickAi.visibility = if (showAi) View.VISIBLE else View.GONE
    }

    override fun onDestroyView() {
        suggestJob?.cancel()
        quickSearchJob?.cancel()
        _binding = null
        super.onDestroyView()
    }
}
