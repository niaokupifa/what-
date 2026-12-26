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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
                saveLookupPreferences()
            }
        }

        binding.switchShowEnDef.setOnCheckedChangeListener { _, _ ->
            if (!suppressAutoSave) {
                saveLookupPreferences()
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
                    // Never prefill a different provider with the previous provider's key.
                    val saved = host.settingsRepo.loadConfig().takeIf { it.provider == newProvider }
                    binding.etBaseUrl.setText(saved?.baseUrl ?: newProvider.defaultBaseUrl)
                    binding.etModel.setText(saved?.model ?: newProvider.defaultModel)
                    binding.etApiKey.setText(saved?.apiKey.orEmpty())
                    binding.tvTestResult.visibility = View.GONE
                }
            }
        }

        binding.btnSaveAiConfig.setOnClickListener {
            val cfg = readAiForm() ?: return@setOnClickListener
            host.settingsRepo.saveConfig(cfg)
            FloatingOrbService.refreshConfig(requireContext())
            Toast.makeText(requireContext(), "配置已保存", Toast.LENGTH_SHORT).show()
        }

        binding.btnTestConnection.setOnClickListener {
            val cfg = readAiForm() ?: return@setOnClickListener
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
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    binding.tvTestResult.setTextColor(requireContext().getColor(R.color.status_error))
                    binding.tvTestResult.text = "连接失败：${e.message ?: "请检查网络或配置"}"
                } finally {
                    _binding?.btnTestConnection?.isEnabled = true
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

    private fun saveLookupPreferences() {
        val current = host.settingsRepo.loadConfig()
        host.settingsRepo.saveConfig(current.copy(
            lookupMode = selectedLookupMode,
            showEnglishDef = binding.switchShowEnDef.isChecked
        ))
        FloatingOrbService.refreshConfig(requireContext())
    }

    private fun readAiForm(): AiConfig? {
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
        val endpoint = updated.baseUrl.toHttpUrlOrNull()
        if (updated.apiKey.isNotBlank()) {
            if (endpoint == null || !endpoint.isHttps || endpoint.username.isNotEmpty() ||
                endpoint.password.isNotEmpty() || endpoint.query != null || endpoint.fragment != null) {
                binding.etBaseUrl.error = "请填写 HTTPS 接口地址，不含账号、参数或片段"
                return null
            }
            val previous = base.baseUrl.toHttpUrlOrNull()
            if (base.apiKey == updated.apiKey &&
                (base.provider != updated.provider || previous?.host != endpoint.host || previous.port != endpoint.port)
            ) {
                binding.etApiKey.error = "服务商或地址已变更，请使用对应的 API Key"
                return null
            }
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
            } catch (e: CancellationException) {
                throw e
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
                "先查 MDX，再查内置词库。配置 Key 后，直接输入或语音查询未命中时自动请求 AI。长句优先离线分析。"
            LookupMode.BUILTIN_ONLY ->
                "使用内置词库和离线长句分析。只有主动点「AI 详解」才发送查询。"
            LookupMode.MDX_ONLY ->
                "只查导入的 MDX 词典。不会自动使用内置词库或 AI。"
            LookupMode.AI_ONLY ->
                "直接输入和语音查询将发送至所选服务商。框选、剪贴板和系统划词需点击「AI 详解」确认。"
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
