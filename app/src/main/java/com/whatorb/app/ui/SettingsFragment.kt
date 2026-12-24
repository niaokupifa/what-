package com.whatorb.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.whatorb.app.MainActivity
import com.whatorb.app.R
import com.whatorb.app.data.CleanupManager
import com.whatorb.app.data.OrbTheme
import com.whatorb.app.databinding.FragmentSettingsBinding
import com.whatorb.app.overlay.FloatingOrbService
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private var suppressChange = false

    private val host: MainActivity
        get() = requireActivity() as MainActivity

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.chipGroupLang.setOnCheckedStateChangeListener { _, _ ->
            if (!suppressChange) savePreferences()
        }

        binding.switchAutoSpeak.setOnCheckedChangeListener { _, _ ->
            if (!suppressChange) savePreferences()
        }

        binding.sliderOrbSize.addOnChangeListener { _, value, fromUser ->
            binding.tvOrbSizeLabel.text = "悬浮球大小 (${value.toInt()}dp)"
            if (fromUser && !suppressChange) savePreferences()
        }

        binding.sliderOrbOpacity.addOnChangeListener { _, value, fromUser ->
            binding.tvOrbOpacityLabel.text = "待机透明度 (${value.toInt()}%)"
            if (fromUser && !suppressChange) savePreferences()
        }

        binding.chipGroupOrbTheme.setOnCheckedStateChangeListener { _, _ ->
            if (!suppressChange) savePreferences()
        }

        binding.chipGroupRetention.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressChange) return@setOnCheckedStateChangeListener
            val days = when (checkedIds.firstOrNull()) {
                R.id.chipRet3d -> 3
                R.id.chipRet15d -> 15
                R.id.chipRet30d -> 30
                R.id.chipRetNever -> 0
                else -> 7
            }
            host.settingsRepo.saveRetentionDays(days)
            val msg = if (days > 0) "已设为自动清理超过 $days 天的未收藏记录" else "已关闭自动过期清理"
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnRunCleanupNow.setOnClickListener {
            binding.btnRunCleanupNow.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val report = CleanupManager.runCleanup(requireContext(), host.settingsRepo)
                refreshStorageStats()
                binding.btnRunCleanupNow.isEnabled = true
                Toast.makeText(
                    requireContext(),
                    "清理完成：移除 ${report.removedHistoryCount} 条过期记录，释放 ${CleanupManager.formatBytes(report.freedBytes)} 缓存",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        loadPreferences()
    }

    override fun onResume() {
        super.onResume()
        refreshStorageStats()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            refreshStorageStats()
        }
    }

    private fun loadPreferences() {
        val cfg = host.settingsRepo.loadConfig()
        suppressChange = true

        binding.chipGroupLang.check(
            if (cfg.speechLanguage.startsWith("en", true)) R.id.chipLangEn else R.id.chipLangZh
        )
        binding.switchAutoSpeak.isChecked = cfg.autoSpeak
        val sizeVal = cfg.orbSizeDp.coerceIn(48, 72).toFloat()
        binding.sliderOrbSize.value = sizeVal
        binding.tvOrbSizeLabel.text = "悬浮球大小 (${sizeVal.toInt()}dp)"

        val opVal = ((cfg.orbIdleOpacityPercent.coerceIn(40, 100) / 4) * 4).toFloat()
        binding.sliderOrbOpacity.value = opVal
        binding.tvOrbOpacityLabel.text = "待机透明度 (${opVal.toInt()}%)"

        binding.chipGroupOrbTheme.check(
            when (cfg.orbTheme) {
                OrbTheme.CYBER -> R.id.chipThemeCyber
                OrbTheme.SUNSET -> R.id.chipThemeSunset
                OrbTheme.INK -> R.id.chipThemeInk
                OrbTheme.AURORA -> R.id.chipThemeAurora
            }
        )

        binding.chipGroupRetention.check(
            when (cfg.historyRetentionDays) {
                3 -> R.id.chipRet3d
                15 -> R.id.chipRet15d
                30 -> R.id.chipRet30d
                0 -> R.id.chipRetNever
                else -> R.id.chipRet7d
            }
        )
        suppressChange = false
    }

    private fun savePreferences() {
        val base = host.settingsRepo.loadConfig()
        val lang = if (binding.chipGroupLang.checkedChipId == R.id.chipLangEn) "en-US" else "zh-CN"
        val theme = when (binding.chipGroupOrbTheme.checkedChipId) {
            R.id.chipThemeCyber -> OrbTheme.CYBER
            R.id.chipThemeSunset -> OrbTheme.SUNSET
            R.id.chipThemeInk -> OrbTheme.INK
            else -> OrbTheme.AURORA
        }
        val updated = base.copy(
            speechLanguage = lang,
            autoSpeak = binding.switchAutoSpeak.isChecked,
            orbSizeDp = binding.sliderOrbSize.value.toInt(),
            orbTheme = theme,
            orbIdleOpacityPercent = binding.sliderOrbOpacity.value.toInt()
        )
        host.settingsRepo.saveConfig(updated)
        FloatingOrbService.refreshConfig(requireContext())
    }

    private fun refreshStorageStats() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val stats = CleanupManager.getStorageStats(ctx, host.settingsRepo)
            val cfg = host.settingsRepo.loadConfig()
            val b = _binding ?: return@launch

            val mdxText = if (stats.mdxBytes > 0) CleanupManager.formatBytes(stats.mdxBytes) else "未导入"
            b.tvStorageDetails.text = buildString {
                append("内置考研/GRE词库：").append(CleanupManager.formatBytes(stats.builtInDbBytes)).append("\n")
                append("自定义 MDX 词典：").append(mdxText).append("\n")
                append("临时缓存与垃圾：").append(CleanupManager.formatBytes(stats.cacheAndTempBytes)).append("\n")
                append("查词记录 / 收藏：").append(stats.totalHistoryCount)
                    .append(" 条（含 ").append(stats.starredCount).append(" 条永久收藏）")
            }

            b.tvLastCleanup.text = if (cfg.lastCleanupTimestamp > 0L) {
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                "上次清理：${fmt.format(Date(cfg.lastCleanupTimestamp))}"
            } else {
                "上次清理：尚未运行"
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
