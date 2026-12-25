package com.whatorb.app.ui

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.whatorb.app.MainActivity
import com.whatorb.app.R
import com.whatorb.app.ai.AiDictionaryClient
import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.AiProvider
import com.whatorb.app.data.LookupMode
import com.whatorb.app.databinding.FragmentDictionaryBinding
import com.whatorb.app.overlay.FloatingOrbService
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class DictionaryFragment : Fragment() {

    private var _binding: FragmentDictionaryBinding? = null
    private val binding get() = _binding!!
    private val aiClient = AiDictionaryClient()

    private var selectedProvider: AiProvider = AiProvider.DEEPSEEK
    private var selectedLookupMode: LookupMode = LookupMode.LOCAL_FIRST
    private var suppressAutoSave = false
    private var suppressProviderAutoFill = false
    private var testJob: Job? = null

    private val host: MainActivity
        get() = requireActivity() as MainActivity

    private val mdxPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            handleMdxImport(uri)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentDictionaryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.chipGroupLookupMode.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            selectedLookupMode = when (id) {
                R.id.chipModeBuiltinOnly -> LookupMode.BUILTIN_ONLY
                R.id.chipModeMdxOnly -> LookupMode.MDX_ONLY
                R.id.chipModeAiOnly -> LookupMode.AI_ONLY
                else -> LookupMode.LOCAL_FIRST
            }
            updateLookupModeDesc()
            if (!suppressAutoSave) {
                persistCurrentConfig(silent = true)
            }
        }

        binding.switchShowEnDef.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoSave) {
                persistCurrentConfig(silent = true)
            }
        }

        binding.btnImportMdx.setOnClickListener {
            try {
                mdxPickerLauncher.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                Toast.makeText(requireContext(), "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRemoveMdx.setOnClickListener {
            val cur = host.settingsRepo.loadConfig()
            host.dictionaryManager.removeImportedMdx(cur.mdxFilePath)
            host.settingsRepo.clearMdxInfo()
            FloatingOrbService.refreshConfig(requireContext())
            updateMdxStatusUi(host.settingsRepo.loadConfig())
            Toast.makeText(requireContext(), "已移除自定义 MDX 词典", Toast.LENGTH_SHORT).show()
        }

        binding.chipGroupProvider.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val newProvider = when (id) {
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

        binding.btnSaveAiConfig.setOnClickListener {
            persistCurrentConfig(silent = false)
        }

        binding.btnTestConnection.setOnClickListener {
            val cfg = persistCurrentConfig(silent = true)
            if (cfg.apiKey.isBlank()) {
                binding.tvTestResult.visibility = View.VISIBLE
                binding.tvTestResult.setTextColor(requireContext().getColor(R.color.status_warn))
                binding.tvTestResult.text = "请先填写 API Key 再测试连接（若只用离线词典可不填）"
                return@setOnClickListener
            }

            testJob?.cancel()
            binding.tvTestResult.visibility = View.VISIBLE
            binding.tvTestResult.setTextColor(requireContext().getColor(R.color.text_secondary))
            binding.tvTestResult.text = "正在测试连接（示例：serendipity）…"
            binding.btnTestConnection.isEnabled = false

            testJob = viewLifecycleOwner.lifecycleScope.launch {
                val sb = StringBuilder()
                try {
                    aiClient.askStream(cfg, "serendipity 是什么意思").collect { chunk ->
                        sb.append(chunk)
                        binding.tvTestResult.setTextColor(requireContext().getColor(R.color.status_ok))
                        binding.tvTestResult.text = "连接成功：\n${sb.toString().trim()}"
                    }
                } catch (e: Exception) {
                    binding.tvTestResult.setTextColor(requireContext().getColor(R.color.status_error))
                    binding.tvTestResult.text = "连接失败：${e.message ?: "请检查网络或配置"}"
                } finally {
                    binding.btnTestConnection.isEnabled = true
                }
            }
        }

        loadStateFromRepo()
    }

    private fun loadStateFromRepo() {
        val cfg = host.settingsRepo.loadConfig()
        suppressAutoSave = true
        selectedLookupMode = cfg.lookupMode
        binding.chipGroupLookupMode.check(
            when (cfg.lookupMode) {
                LookupMode.LOCAL_FIRST -> R.id.chipModeLocalFirst
                LookupMode.BUILTIN_ONLY -> R.id.chipModeBuiltinOnly
                LookupMode.MDX_ONLY -> R.id.chipModeMdxOnly
                LookupMode.AI_ONLY -> R.id.chipModeAiOnly
            }
        )
        binding.switchShowEnDef.isChecked = cfg.showEnglishDef
        suppressAutoSave = false
        updateLookupModeDesc()
        updateMdxStatusUi(cfg)

        suppressProviderAutoFill = true
        selectedProvider = cfg.provider
        binding.chipGroupProvider.check(
            when (cfg.provider) {
                AiProvider.DEEPSEEK -> R.id.chipDeepSeek
                AiProvider.GEMINI -> R.id.chipGemini
                AiProvider.OPENAI -> R.id.chipOpenAi
                AiProvider.CUSTOM -> R.id.chipCustom
            }
        )
        suppressProviderAutoFill = false

        binding.etApiKey.setText(cfg.apiKey)
        binding.etBaseUrl.setText(cfg.baseUrl)
        binding.etModel.setText(cfg.model)
    }

    private fun persistCurrentConfig(silent: Boolean): AiConfig {
        val base = host.settingsRepo.loadConfig()
        val updated = base.copy(
            lookupMode = selectedLookupMode,
            showEnglishDef = binding.switchShowEnDef.isChecked,
            provider = selectedProvider,
            apiKey = binding.etApiKey.text?.toString()?.trim().orEmpty(),
            baseUrl = binding.etBaseUrl.text?.toString()?.trim()
                ?.ifBlank { selectedProvider.defaultBaseUrl }
                ?: selectedProvider.defaultBaseUrl,
            model = binding.etModel.text?.toString()?.trim()
                ?.ifBlank { selectedProvider.defaultModel }
                ?: selectedProvider.defaultModel
        )
        host.settingsRepo.saveConfig(updated)
        FloatingOrbService.refreshConfig(requireContext())
        if (!silent) {
            Toast.makeText(requireContext(), "配置已保存", Toast.LENGTH_SHORT).show()
        }
        return updated
    }

    private fun handleMdxImport(uri: Uri) {
        val ctx = context ?: return
        binding.btnImportMdx.isEnabled = false
        binding.tvMdxStatus.text = "正在导入并建立 MDX 词典索引，请稍候…"
        binding.tvMdxStatus.setTextColor(ctx.getColor(R.color.accent_cyan))

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (path, title, count) = host.dictionaryManager.importMdxFromUri(uri)
                host.settingsRepo.saveMdxInfo(path, title, count)
                FloatingOrbService.refreshConfig(ctx)
                updateMdxStatusUi(host.settingsRepo.loadConfig())
                Toast.makeText(ctx, "导入成功：$title（$count 词条）", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                updateMdxStatusUi(host.settingsRepo.loadConfig())
                Toast.makeText(ctx, "导入失败：${e.message ?: "格式不支持"}", Toast.LENGTH_LONG).show()
            } finally {
                _binding?.btnImportMdx?.isEnabled = true
            }
        }
    }

    private fun updateLookupModeDesc() {
        binding.tvLookupModeDesc.text = when (selectedLookupMode) {
            LookupMode.LOCAL_FIRST ->
                "优先查导入的 MDX → 内置 77 万全量词库（含短语词组，毫秒秒出），未命中或长句自动走 AI"
            LookupMode.BUILTIN_ONLY ->
                "纯离线查内置 770,611 全量权威词库（含 36.6 万词组短语），零流量零等待"
            LookupMode.MDX_ONLY ->
                "纯离线查你导入的牛津/朗文等 MDX 词典，对话条中仍可一键点 AI 详解"
            LookupMode.AI_ONLY ->
                "跳过本地词典，每次直接流式调用 DeepSeek / Gemini / OpenAI 解答"
        }
    }

    private fun updateMdxStatusUi(cfg: AiConfig) {
        val ctx = context ?: return
        if (cfg.mdxFilePath.isNotBlank()) {
            val title = cfg.mdxTitle.ifBlank { "已导入词典" }
            val countText = if (cfg.mdxEntryCount > 0) " · ${cfg.mdxEntryCount} 词条" else ""
            binding.tvMdxStatus.text = "已导入：$title$countText（离线秒查已就绪）"
            binding.tvMdxStatus.setTextColor(ctx.getColor(R.color.status_ok))
            binding.btnImportMdx.text = "更换 .mdx 词典"
            binding.btnRemoveMdx.visibility = View.VISIBLE
        } else {
            binding.tvMdxStatus.text = "未导入 · 支持导入牛津高阶（OALD）、朗文、柯林斯等标准 .mdx 词典文件"
            binding.tvMdxStatus.setTextColor(ctx.getColor(R.color.text_secondary))
            binding.btnImportMdx.text = "导入 .mdx 词典"
            binding.btnRemoveMdx.visibility = View.GONE
        }
    }

    override fun onDestroyView() {
        testJob?.cancel()
        _binding = null
        super.onDestroyView()
    }
}
