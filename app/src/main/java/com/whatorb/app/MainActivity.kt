package com.whatorb.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.whatorb.app.data.CleanupManager
import com.whatorb.app.data.SettingsRepository
import com.whatorb.app.databinding.ActivityMainBinding
import com.whatorb.app.dict.DictionaryManager
import com.whatorb.app.overlay.FloatingOrbService
import com.whatorb.app.ui.DictionaryFragment
import com.whatorb.app.ui.HistoryFragment
import com.whatorb.app.ui.HomeFragment
import com.whatorb.app.ui.SettingsFragment
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    lateinit var settingsRepo: SettingsRepository
        private set
    lateinit var dictionaryManager: DictionaryManager
        private set

    private var activeTabTag: String = TAG_HOME

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        (supportFragmentManager.findFragmentByTag(TAG_HOME) as? HomeFragment)?.refreshDashboard()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            WindowInsetsCompat.CONSUMED
        }

        settingsRepo = SettingsRepository(this)
        dictionaryManager = DictionaryManager(this)

        if (savedInstanceState != null) {
            activeTabTag = savedInstanceState.getString(STATE_ACTIVE_TAB, TAG_HOME)
        } else {
            switchToTab(TAG_HOME)
        }

        binding.dockSurface.clipToOutline = true
        binding.bottomNav.isItemActiveIndicatorEnabled = false
        binding.bottomNav.setOnItemSelectedListener { item ->
            val targetTag = when (item.itemId) {
                R.id.nav_dict -> TAG_DICT
                R.id.nav_history -> TAG_HISTORY
                R.id.nav_settings -> TAG_SETTINGS
                else -> TAG_HOME
            }
            binding.bottomNav.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            switchToTab(targetTag)
            moveDockIndicator(tabIndexFor(targetTag), animate = true)
            true
        }

        binding.dockSurface.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            moveDockIndicator(tabIndexFor(activeTabTag), animate = false)
        }
        binding.dockSurface.post {
            moveDockIndicator(tabIndexFor(activeTabTag), animate = false)
        }

        // Run DB warm-up and scheduled expired-history/cache cleanup off the main thread for fast cold start
        lifecycleScope.launch {
            dictionaryManager.warmUp(settingsRepo.loadConfig())
            CleanupManager.runAutoCleanupIfDue(applicationContext, settingsRepo)
        }
    }

    private fun tabIndexFor(tag: String): Int = when (tag) {
        TAG_DICT -> 1
        TAG_HISTORY -> 2
        TAG_SETTINGS -> 3
        else -> 0
    }

    private fun moveDockIndicator(index: Int, animate: Boolean) {
        val dockWidth = binding.dockSurface.width
        val indicator = binding.dockActiveIndicator
        if (dockWidth <= 0 || indicator.width <= 0) return
        val tabWidth = dockWidth / 4f
        val targetX = tabWidth * index + (tabWidth - indicator.width) * 0.5f
        indicator.visibility = android.view.View.VISIBLE
        if (animate) {
            indicator.animate()
                .translationX(targetX)
                .setDuration(200L)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()
        } else {
            indicator.animate().cancel()
            indicator.translationX = targetX
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_TAB, activeTabTag)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            dictionaryManager.trimMemory()
        }
    }

    override fun onDestroy() {
        dictionaryManager.close()
        super.onDestroy()
    }

    private fun switchToTab(tag: String) {
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()

        val current = fm.findFragmentByTag(activeTabTag)
        if (current != null && activeTabTag != tag) {
            tx.hide(current)
        }

        var target = fm.findFragmentByTag(tag)
        if (target == null) {
            target = createFragmentForTag(tag)
            tx.add(R.id.fragmentContainer, target, tag)
        } else {
            tx.show(target)
        }

        tx.commit()
        activeTabTag = tag
    }

    private fun createFragmentForTag(tag: String): Fragment = when (tag) {
        TAG_DICT -> DictionaryFragment()
        TAG_HISTORY -> HistoryFragment()
        TAG_SETTINGS -> SettingsFragment()
        else -> HomeFragment()
    }

    fun toggleFloatingOrb() {
        if (FloatingOrbService.isRunning.value) {
            FloatingOrbService.stop(this)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予「悬浮窗权限」后再开启", Toast.LENGTH_SHORT).show()
            openOverlayPermissionSettings()
            return
        }
        FloatingOrbService.start(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    fun requestMicPermission() {
        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    companion object {
        private const val TAG_HOME = "tab_home"
        private const val TAG_DICT = "tab_dict"
        private const val TAG_HISTORY = "tab_history"
        private const val TAG_SETTINGS = "tab_settings"
        private const val STATE_ACTIVE_TAB = "active_tab"
    }
}
