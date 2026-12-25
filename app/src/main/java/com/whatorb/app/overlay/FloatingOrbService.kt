package com.whatorb.app.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.whatorb.app.MainActivity
import com.whatorb.app.R
import com.whatorb.app.ai.AiDictionaryClient
import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.CleanupManager
import com.whatorb.app.data.LookupMode
import com.whatorb.app.data.SettingsRepository
import com.whatorb.app.dict.DictionaryManager
import com.whatorb.app.ocr.OcrTextRecognizer
import com.whatorb.app.ocr.ScreenCaptureManager
import com.whatorb.app.ocr.ScreenCapturePermissionActivity
import com.whatorb.app.ocr.ScreenSelectionView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

class FloatingOrbService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var dictionaryManager: DictionaryManager
    private lateinit var screenCaptureManager: ScreenCaptureManager
    private val ocrRecognizer = OcrTextRecognizer()
    private val aiClient = AiDictionaryClient()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var config: AiConfig = AiConfig()

    // Orb overlay view & params
    private var orbView: SiriOrbView? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var orbSizePx: Int = 0

    // v10.2.0: 4-sector radial wheel shown when orb implodes on long-press
    private var radialMenuView: RadialSectorMenuView? = null
    private var preRadialOrbPos: Pair<Int, Int>? = null

    // Full-screen drag-to-box selection view
    private var selectionOverlayView: ScreenSelectionView? = null

    // Chat bar overlay view & params
    private var chatBarView: View? = null
    private var chatBarParams: WindowManager.LayoutParams? = null
    private var isChatBarVisible = false
    private var isKeyboardFocused = false

    // Chat bar subviews
    private var btnBackWord: TextView? = null
    private var statusDot: View? = null
    private var tvQuery: TextView? = null
    private var tvSourceBadge: TextView? = null
    private var recentChipsScroll: View? = null
    private var recentChipsContainer: LinearLayout? = null
    private var answerScroll: MaxHeightScrollView? = null
    private var tvAnswer: TextView? = null
    private var answerActionsRow: View? = null
    private var btnAskAi: View? = null
    private var tvCopyLabel: TextView? = null
    private var inputRow: View? = null
    private var etWordInput: EditText? = null

    // v9.0.0: Chain-Lookup navigation stack
    private val lookupBackStack = ArrayDeque<String>()

    // Speech recognition & TTS
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var latestPartialText = ""
    private var currentQueryText = ""
    private var currentSpeakTarget = ""
    private var currentAnswerText = ""
    private var activeQueryJob: Job? = null

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var screenReceiverRegistered = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> orbView?.setAnimationPaused(true)
                Intent.ACTION_SCREEN_ON -> orbView?.setAnimationPaused(false)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        settingsRepo = SettingsRepository(this)
        dictionaryManager = DictionaryManager(this)
        screenCaptureManager = ScreenCaptureManager(this)
        config = settingsRepo.loadConfig()

        startAsForeground(includeMediaProjection = false)
        initTts()

        serviceScope.launch {
            dictionaryManager.warmUp(config)
            CleanupManager.runAutoCleanupIfDue(applicationContext, settingsRepo)
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }

        attachOrbOverlay()
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            registerReceiver(screenStateReceiver, filter)
            screenReceiverRegistered = true
        } catch (_: Exception) {
        }
        _isRunning.value = true
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            dictionaryManager.trimMemory()
            SettingsRepository.trimCache()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_CONFIG -> {
                config = settingsRepo.loadConfig()
                updateOrbSizeIfNeeded()
                serviceScope.launch {
                    dictionaryManager.warmUp(config)
                }
            }
            ACTION_TRIGGER_VOICE -> {
                onOrbTapped()
            }
            ACTION_START_BOX_OCR -> {
                triggerBoxOcrMode()
            }
            ACTION_MEDIA_PROJECTION_RESULT -> {
                val resultCode = intent.getIntExtra(
                    ScreenCapturePermissionActivity.EXTRA_RESULT_CODE,
                    Activity.RESULT_CANCELED
                )
                @Suppress("DEPRECATION")
                val data: Intent? = intent.getParcelableExtra(ScreenCapturePermissionActivity.EXTRA_RESULT_DATA)
                val startSelection = intent.getBooleanExtra(
                    ScreenCapturePermissionActivity.EXTRA_START_SELECTION,
                    true
                )
                if (resultCode == Activity.RESULT_OK && data != null) {
                    startAsForeground(includeMediaProjection = true)
                    val (sw, sh) = getScreenSize()
                    val ok = screenCaptureManager.setProjectionToken(
                        resultCode,
                        data,
                        sw,
                        sh,
                        resources.displayMetrics.densityDpi
                    )
                    if (ok && startSelection) {
                        mainHandler.postDelayed({ showSelectionOverlay() }, 180L)
                    }
                } else {
                    Toast.makeText(this, "未授予截屏识词权限", Toast.LENGTH_SHORT).show()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        activeQueryJob?.cancel()
        stopListeningInternal()
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null

        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null

        if (screenReceiverRegistered) {
            try {
                unregisterReceiver(screenStateReceiver)
            } catch (_: Exception) {
            }
            screenReceiverRegistered = false
        }

        removeSelectionOverlay()
        hideRadialSectorMenu()
        screenCaptureManager.release()
        ocrRecognizer.close()
        dictionaryManager.close()
        detachChatBar()
        detachOrbOverlay()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground(includeMediaProjection: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val boxOcrIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, FloatingOrbService::class.java).apply { action = ACTION_START_BOX_OCR },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingOrbService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_orb_notify)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText("单击语音查词 · 长按右滑拉框识屏")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "框选识屏", boxOcrIntent)
            .addAction(0, getString(R.string.action_stop_orb), stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val fgsType = if (includeMediaProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && includeMediaProjection) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun initTts() {
        tts = TextToSpeech(this) { status ->
            isTtsReady = status == TextToSpeech.SUCCESS
            if (isTtsReady) {
                tts?.language = Locale.US
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOrbOverlay() {
        val themedContext = ContextThemeWrapper(this, R.style.Theme_WhatOrb)
        val orb = SiriOrbView(themedContext).apply {
            orbTheme = config.orbTheme
            lowPowerIdle = true
            alpha = config.orbIdleOpacityPercent / 100f
        }
        orbSizePx = dpToPx(config.orbSizeDp + 18)

        val (screenW, screenH) = getScreenSize()
        val defaultX = dpToPx(16)
        val defaultY = (screenH * 0.36f).toInt()
        val (savedX, savedY) = settingsRepo.loadOrbPosition(defaultX, defaultY)
        val (clampedX, clampedY) = OverlayPositionCalculator.clampOrbPosition(
            x = savedX,
            y = savedY,
            orbSizePx = orbSizePx,
            screenWidth = screenW,
            screenHeight = screenH,
            topSafeMargin = dpToPx(36),
            bottomSafeMargin = dpToPx(48)
        )

        val params = WindowManager.LayoutParams(
            orbSizePx,
            orbSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = clampedX
            y = clampedY
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var isDragging = false
        var isLongPressArmed = false

        val longPressRunnable = Runnable {
            if (!isDragging) {
                isLongPressArmed = true
                orb.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                orb.orbState = OrbState.GESTURE_ARMED
                // Implode the orb inward into a condensed glowing core as 4 sectors blossom around it!
                orb.animate()
                    .scaleX(0.42f)
                    .scaleY(0.42f)
                    .alpha(1f)
                    .setDuration(150L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                showRadialSectorMenu()
            }
        }

        orb.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    orb.isInteracting = true
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    isDragging = false
                    isLongPressArmed = false
                    mainHandler.postDelayed(longPressRunnable, 320L)
                    orb.animate().scaleX(0.90f).scaleY(0.90f).alpha(1f).setDuration(90).start()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()

                    if (isLongPressArmed) {
                        val sectorChanged = radialMenuView?.updatePointer(event.rawX, event.rawY) == true
                        if (sectorChanged) {
                            orb.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        return@setOnTouchListener true
                    }

                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (isDragging) {
                        val (sw, sh) = getScreenSize()
                        val (nx, ny) = OverlayPositionCalculator.clampOrbPosition(
                            x = startX + dx,
                            y = startY + dy,
                            orbSizePx = orbSizePx,
                            screenWidth = sw,
                            screenHeight = sh,
                            topSafeMargin = dpToPx(28),
                            bottomSafeMargin = dpToPx(40)
                        )
                        params.x = nx
                        params.y = ny
                        try {
                            windowManager.updateViewLayout(orb, params)
                            if (isChatBarVisible) {
                                repositionChatBar()
                            }
                        } catch (_: Exception) {
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    orb.isInteracting = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    val chosenSector = radialMenuView?.selectedSector ?: RadialSector.NONE
                    hideRadialSectorMenu()

                    val targetAlpha = if (isChatBarVisible) 1f else config.orbIdleOpacityPercent / 100f
                    orb.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(targetAlpha)
                        .setDuration(180L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.4f))
                        .start()

                    if (isLongPressArmed) {
                        orb.orbState = OrbState.IDLE
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            when (chosenSector) {
                                RadialSector.RIGHT -> triggerBoxOcrMode()
                                RadialSector.LEFT -> lookupClipboardWord()
                                RadialSector.BOTTOM -> openQuickTypingBar()
                                RadialSector.TOP -> showFloatingMicroReview()
                                RadialSector.NONE -> openSettingsApp()
                            }
                        }
                    } else if (isDragging) {
                        settingsRepo.saveOrbPosition(params.x, params.y)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        onOrbTapped()
                    }
                    true
                }

                else -> false
            }
        }

        windowManager.addView(orb, params)
        orbView = orb
        orbParams = params
    }

    private fun showRadialSectorMenu() {
        hideRadialSectorMenu()
        val orb = orbView ?: return
        val oParams = orbParams ?: return
        val (screenW, screenH) = getScreenSize()

        val loc = IntArray(2)
        orb.getLocationOnScreen(loc)
        val rawCenterX = loc[0] + orbSizePx / 2f
        val rawCenterY = loc[1] + orbSizePx / 2f

        // Gently keep all 4 sectors inside screen bounds if the orb was docked right on a screen edge
        val safeMarginX = dpToPx(124).toFloat()
        val safeMarginTop = dpToPx(134).toFloat()
        val safeMarginBottom = dpToPx(142).toFloat()
        val wheelCenterX = rawCenterX.coerceIn(safeMarginX, (screenW - safeMarginX).coerceAtLeast(safeMarginX))
        val wheelCenterY = rawCenterY.coerceIn(safeMarginTop, (screenH - safeMarginBottom).coerceAtLeast(safeMarginTop))

        val deltaX = (wheelCenterX - rawCenterX).toInt()
        val deltaY = (wheelCenterY - rawCenterY).toInt()
        if (abs(deltaX) > 2 || abs(deltaY) > 2) {
            preRadialOrbPos = oParams.x to oParams.y
            oParams.x += deltaX
            oParams.y += deltaY
            try {
                windowManager.updateViewLayout(orb, oParams)
            } catch (_: Exception) {
            }
        }

        val menu = RadialSectorMenuView(this, wheelCenterX, wheelCenterY)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            windowManager.addView(menu, params)
            radialMenuView = menu
        } catch (_: Exception) {
        }
    }

    private fun hideRadialSectorMenu() {
        radialMenuView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        radialMenuView = null

        val savedPos = preRadialOrbPos
        if (savedPos != null) {
            preRadialOrbPos = null
            val orb = orbView
            val oParams = orbParams
            if (orb != null && oParams != null) {
                oParams.x = savedPos.first
                oParams.y = savedPos.second
                try {
                    windowManager.updateViewLayout(orb, oParams)
                } catch (_: Exception) {
                }
            }
        }
    }

    // --- HyperLookup v6.0.0: Clipboard Lookup & Instant Typing Bar ---

    private fun lookupClipboardWord() {
        ensureChatBarAttached()
        hideTextInput()
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (clipText.isBlank()) {
            orbView?.orbState = OrbState.IDLE
            setStatusDotColor(Color.parseColor("#F59E0B"))
            tvQuery?.text = "📋 剪贴板为空"
            answerScroll?.visibility = View.VISIBLE
            tvAnswer?.text = "在任意软件里复制一个英文单词或句子，再长按悬浮球向左滑动即可秒查！"
            return
        }
        submitQuery(clipText.take(260))
    }

    private fun openQuickTypingBar() {
        ensureChatBarAttached()
        stopListeningInternal()
        orbView?.orbState = OrbState.IDLE
        setStatusDotColor(Color.parseColor("#38BDF8"))
        tvQuery?.text = "⌨️ 输入单词（支持自动拼写纠错）"
        showTextInput()
    }

    // --- NeuroRecall v4.0.0: Floating Micro-Review Flashcard ---

    private fun showFloatingMicroReview() {
        ensureChatBarAttached()
        hideTextInput()
        activeQueryJob?.cancel()

        val due = com.whatorb.app.srs.SrsEngine.getDueItems(settingsRepo.loadHistory())
        val card = due.firstOrNull()
        answerScroll?.visibility = View.VISIBLE
        tvSourceBadge?.visibility = View.VISIBLE

        if (card == null) {
            orbView?.orbState = OrbState.ANSWERING
            setStatusDotColor(Color.parseColor("#22C55E"))
            tvQuery?.text = "🧠 艾宾浩斯微复习"
            tvSourceBadge?.text = "今日待复习已全部清零"
            tvAnswer?.text = "太棒了！当前没有到期需要复习的生词。\n平时用悬浮球查的新词会自动排入艾宾浩斯遗忘曲线。"
            answerActionsRow?.visibility = View.GONE
            return
        }

        orbView?.orbState = OrbState.ANSWERING
        setStatusDotColor(Color.parseColor("#A78BFA"))
        tvQuery?.text = "🧠 复习：${card.query}"
        tvSourceBadge?.text = "${com.whatorb.app.srs.SrsEngine.masteryLabel(card)} · 剩余 ${due.size} 词"
        currentQueryText = card.query
        currentSpeakTarget = card.query
        currentAnswerText = card.answer
        tvAnswer?.text = card.answer
        answerScroll?.post { answerScroll?.scrollTo(0, 0) }
        answerActionsRow?.visibility = View.VISIBLE
        btnAskAi?.visibility = View.VISIBLE

        // Mark as reviewed (EASY) on tap of next micro-review or user can review full deck in 生词本 tab
        settingsRepo.recordSrsReview(card.id, com.whatorb.app.srs.ReviewQuality.HARD)
    }

    // --- HawkEye v2.0.0 / v10.1.0: Zero-Prompt Drag-Box Screen OCR Flow ---

    private fun triggerBoxOcrMode() {
        dismissChatBar()
        // Priority 1: Android 11+ AccessibilityService (1-time setup, ZERO popups forever!)
        if (com.whatorb.app.ocr.HawkEyeAccessibilityService.isAvailable()) {
            showSelectionOverlay()
            return
        }
        // Priority 2: Persistent MediaProjection session (already granted once in this session)
        if (screenCaptureManager.isReady) {
            showSelectionOverlay()
            return
        }
        // Neither enabled yet: request persistent session capture and gently tip permanent option
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Toast.makeText(
                this,
                "提示：在首页开启「永久免弹窗识屏」可彻底告别每次授权",
                Toast.LENGTH_LONG
            ).show()
        }
        ScreenCapturePermissionActivity.launch(this, startSelectionAfterGrant = true)
    }

    private fun showSelectionOverlay() {
        removeSelectionOverlay()

        val view = ScreenSelectionView(
            context = this,
            onRegionSelected = { rect ->
                removeSelectionOverlay()
                performBoxOcr(rect)
            },
            onCancelled = {
                removeSelectionOverlay()
            }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            windowManager.addView(view, params)
            selectionOverlayView = view
        } catch (_: Exception) {
            Toast.makeText(this, "无法打开框选遮罩，请检查悬浮窗权限", Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeSelectionOverlay() {
        selectionOverlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        selectionOverlayView = null
    }

    private fun performBoxOcr(rect: Rect) {
        activeQueryJob?.cancel()
        activeQueryJob = serviceScope.launch {
            // Temporarily hide orb so the captured region is 100% unobstructed
            orbView?.visibility = View.INVISIBLE
            delay(110L)

            val bitmap = com.whatorb.app.ocr.HawkEyeAccessibilityService.captureRegionIfAvailable(rect)
                ?: screenCaptureManager.captureRegion(rect)

            orbView?.visibility = View.VISIBLE

            if (bitmap == null) {
                if (com.whatorb.app.ocr.HawkEyeAccessibilityService.isAvailable()) {
                    Toast.makeText(this@FloatingOrbService, "识屏截图失败，请稍后重试", Toast.LENGTH_SHORT).show()
                } else {
                    ScreenCapturePermissionActivity.launch(this@FloatingOrbService, startSelectionAfterGrant = true)
                }
                return@launch
            }

            ensureChatBarAttached()
            tvQuery?.text = "📷 正在离线识别框内文字…"
            orbView?.orbState = OrbState.THINKING
            setStatusDotColor(Color.parseColor("#38BDF8"))
            answerScroll?.visibility = View.VISIBLE
            tvAnswer?.text = "正在提取英文并匹配词库…"

            val recognized = try {
                withContext(Dispatchers.Default) {
                    ocrRecognizer.recognize(bitmap)
                }
            } finally {
                bitmap.recycle()
            }

            if (recognized.isBlank()) {
                orbView?.orbState = OrbState.IDLE
                setStatusDotColor(Color.parseColor("#F59E0B"))
                tvQuery?.text = "📷 未识别到清晰英文"
                tvAnswer?.text = "框选区域内未检测到英文文字，请尽量把目标单词完整框住后重试。"
                return@launch
            }

            submitQuery(recognized, ocrOrigin = true)

            // v10.0.0: Multi-Word Tap-Every-Word OCR Chips (一框扫一片，点哪个词出哪个词意思!)
            val boxedTokens = Regex("[A-Za-z]{3,24}")
                .findAll(recognized)
                .map { it.value }
                .distinctBy { it.lowercase() }
                .take(8)
                .toList()
            if (boxedTokens.size >= 2) {
                showBoxedWordChips(boxedTokens, recognized)
            }
        }
    }

    private fun showBoxedWordChips(tokens: List<String>, fullSentence: String) {
        val container = recentChipsContainer ?: return
        val scroll = recentChipsScroll ?: return
        container.removeAllViews()
        scroll.visibility = View.VISIBLE

        fun addPill(label: String, strokeColor: String, onClick: () -> Unit) {
            val chip = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 11f
                setPadding(dpToPx(9), dpToPx(4), dpToPx(9), dpToPx(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#551E293B"))
                    setStroke(dpToPx(1), Color.parseColor(strokeColor))
                    cornerRadius = dpToPx(12).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dpToPx(6) }
                setOnClickListener { onClick() }
            }
            container.addView(chip)
        }

        for (word in tokens) {
            addPill("📌 $word", "#AA38BDF8") {
                submitQuery(word, ocrOrigin = true, pushToBackStack = true)
            }
        }
        addPill("🔬 整句", "#AA8B5CF6") {
            submitQuery(fullSentence, ocrOrigin = true, pushToBackStack = true)
        }
    }

    private fun updateOrbSizeIfNeeded() {
        val orb = orbView ?: return
        val params = orbParams ?: return
        orb.orbTheme = config.orbTheme
        orb.alpha = if (isChatBarVisible) 1f else config.orbIdleOpacityPercent / 100f
        val newSize = dpToPx(config.orbSizeDp + 18)
        if (newSize != orbSizePx) {
            orbSizePx = newSize
            params.width = newSize
            params.height = newSize
            try {
                windowManager.updateViewLayout(orb, params)
                if (isChatBarVisible) repositionChatBar()
            } catch (_: Exception) {
            }
        }
    }

    private fun detachOrbOverlay() {
        orbView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        orbView = null
        orbParams = null
    }

    private fun onOrbTapped() {
        config = settingsRepo.loadConfig()
        if (isListening) {
            val captured = latestPartialText.trim()
            stopListeningInternal()
            if (captured.isNotEmpty()) {
                submitQuery(captured)
            } else {
                orbView?.orbState = OrbState.IDLE
                setStatusDotColor(Color.parseColor("#94A3B8"))
                tvQuery?.text = getString(R.string.status_ready)
            }
            return
        }

        ensureChatBarAttached()
        hideTextInput()
        startVoiceListening()
    }

    private fun ensureChatBarAttached() {
        if (isChatBarVisible && chatBarView != null) {
            repositionChatBar()
            return
        }

        val themedContext = ContextThemeWrapper(this, R.style.Theme_WhatOrb)
        val view = LayoutInflater.from(themedContext).inflate(R.layout.overlay_chat_bar, null)

        btnBackWord = view.findViewById(R.id.btnBackWord)
        statusDot = view.findViewById(R.id.statusDot)
        tvQuery = view.findViewById(R.id.tvQuery)
        tvSourceBadge = view.findViewById(R.id.tvSourceBadge)
        recentChipsScroll = view.findViewById(R.id.recentChipsScroll)
        recentChipsContainer = view.findViewById(R.id.recentChipsContainer)
        answerScroll = view.findViewById(R.id.answerScroll)
        tvAnswer = view.findViewById(R.id.tvAnswer)
        tvAnswer?.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        tvAnswer?.highlightColor = Color.TRANSPARENT
        answerActionsRow = view.findViewById(R.id.answerActionsRow)
        btnAskAi = view.findViewById(R.id.btnAskAi)
        tvCopyLabel = view.findViewById(R.id.tvCopyLabel)
        inputRow = view.findViewById(R.id.inputRow)
        etWordInput = view.findViewById(R.id.etWordInput)

        btnBackWord?.setOnClickListener {
            if (lookupBackStack.isNotEmpty()) {
                val prev = lookupBackStack.removeLast()
                submitQuery(prev, pushToBackStack = false)
            }
        }
        refreshRecentWordChips()

        val btnVoice = view.findViewById<ImageButton>(R.id.btnVoice)
        val btnKeyboard = view.findViewById<ImageButton>(R.id.btnKeyboard)
        val btnClose = view.findViewById<ImageButton>(R.id.btnClose)
        val btnSend = view.findViewById<ImageButton>(R.id.btnSend)
        val btnShadowing = view.findViewById<LinearLayout>(R.id.btnShadowing)
        val btnSpeak = view.findViewById<LinearLayout>(R.id.btnSpeak)
        val btnCopy = view.findViewById<LinearLayout>(R.id.btnCopy)

        btnVoice.setOnClickListener {
            hideTextInput()
            startVoiceListening()
        }

        btnShadowing.setOnClickListener {
            val target = currentSpeakTarget.ifBlank { currentQueryText }.trim()
            if (target.isNotEmpty()) {
                hideTextInput()
                startVoiceListening(shadowingTarget = target)
            }
        }

        btnKeyboard.setOnClickListener {
            if (inputRow?.visibility == View.VISIBLE) {
                hideTextInput()
            } else {
                stopListeningInternal()
                orbView?.orbState = OrbState.IDLE
                showTextInput()
            }
        }

        btnClose.setOnClickListener {
            dismissChatBar()
        }

        btnSend.setOnClickListener {
            submitTypedInput()
        }

        etWordInput?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                submitTypedInput()
                true
            } else {
                false
            }
        }

        btnAskAi?.setOnClickListener {
            val q = currentQueryText.trim()
            if (q.isNotEmpty()) {
                streamFromAi(q)
            }
        }

        btnSpeak.setOnClickListener {
            val toSpeak = currentSpeakTarget.ifBlank { currentAnswerText }
            speakText(toSpeak)
        }

        btnCopy.setOnClickListener {
            if (currentAnswerText.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("WhatOrb 释义", currentAnswerText))
                tvCopyLabel?.text = "已复制"
                mainHandler.postDelayed({ tvCopyLabel?.text = "复制" }, 1400L)
            }
        }

        val placement = computeChatBarPlacement()
        val params = WindowManager.LayoutParams(
            placement.width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = placement.x
            y = placement.y
        }

        chatBarView = view
        chatBarParams = params
        isChatBarVisible = true
        isKeyboardFocused = false

        windowManager.addView(view, params)

        view.alpha = 0f
        view.scaleX = 0.86f
        view.scaleY = 0.92f
        view.pivotX = if (placement.placedOnRight) 0f else placement.width.toFloat()
        view.pivotY = dpToPx(24).toFloat()
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun computeChatBarPlacement(): ChatBarPlacement {
        val (screenW, screenH) = getScreenSize()
        val oParams = orbParams
        val ox = oParams?.x ?: dpToPx(16)
        val oy = oParams?.y ?: (screenH / 3)

        return OverlayPositionCalculator.calculateChatBarPlacement(
            orbX = ox,
            orbY = oy,
            orbSizePx = orbSizePx,
            screenWidth = screenW,
            screenHeight = screenH,
            gapPx = dpToPx(6),
            edgeMarginPx = dpToPx(10),
            preferredBarWidthPx = dpToPx(276),
            minBarWidthPx = dpToPx(196),
            estimatedBarHeightPx = dpToPx(220),
            topSafeMargin = dpToPx(36),
            bottomSafeMargin = dpToPx(64)
        )
    }

    private fun repositionChatBar() {
        val view = chatBarView ?: return
        val params = chatBarParams ?: return
        val placement = computeChatBarPlacement()
        params.x = placement.x
        params.y = placement.y
        params.width = placement.width
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun dismissChatBar() {
        activeQueryJob?.cancel()
        stopListeningInternal()
        hideTextInput()
        orbView?.orbState = OrbState.IDLE
        orbView?.animate()?.alpha(config.orbIdleOpacityPercent / 100f)?.setDuration(240L)?.start()
        detachChatBar()
    }

    private fun detachChatBar() {
        chatBarView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        chatBarView = null
        chatBarParams = null
        statusDot = null
        tvQuery = null
        tvSourceBadge = null
        answerScroll = null
        tvAnswer = null
        answerActionsRow = null
        btnAskAi = null
        tvCopyLabel = null
        inputRow = null
        etWordInput = null
        isChatBarVisible = false
        isKeyboardFocused = false
    }

    private fun showTextInput() {
        val view = chatBarView ?: return
        val params = chatBarParams ?: return

        inputRow?.visibility = View.VISIBLE
        if (!isKeyboardFocused) {
            params.flags = (params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            isKeyboardFocused = true
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }

        etWordInput?.let { edit ->
            edit.requestFocus()
            edit.postDelayed({
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
            }, 90L)
        }
    }

    private fun hideTextInput() {
        val view = chatBarView
        val params = chatBarParams
        etWordInput?.let { edit ->
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(edit.windowToken, 0)
            edit.clearFocus()
        }
        inputRow?.visibility = View.GONE

        if (view != null && params != null && isKeyboardFocused) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            isKeyboardFocused = false
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    private fun submitTypedInput() {
        val text = etWordInput?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        etWordInput?.setText("")
        hideTextInput()
        submitQuery(text)
    }

    private fun startVoiceListening(shadowingTarget: String? = null) {
        activeQueryJob?.cancel()
        latestPartialText = ""
        if (shadowingTarget == null) {
            currentAnswerText = ""
            currentSpeakTarget = ""
            tvSourceBadge?.visibility = View.GONE
            answerActionsRow?.visibility = View.GONE
        }

        val hasAudioPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasAudioPerm) {
            orbView?.orbState = OrbState.IDLE
            setStatusDotColor(Color.parseColor("#F59E0B"))
            tvQuery?.text = "未开启麦克风权限，可直接打字查词"
            showTextInput()
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            orbView?.orbState = OrbState.IDLE
            setStatusDotColor(Color.parseColor("#F59E0B"))
            tvQuery?.text = "当前手机未检测到系统语音识别，请直接输入单词"
            showTextInput()
            return
        }

        stopListeningInternal()

        fun handleSpokenResult(spoken: String) {
            if (shadowingTarget != null) {
                val res = com.whatorb.app.voice.PronunciationScorer.score(shadowingTarget, spoken)
                orbView?.orbState = OrbState.ANSWERING
                setStatusDotColor(
                    if (res.score >= 78) Color.parseColor("#22C55E") else Color.parseColor("#F59E0B")
                )
                tvQuery?.text = "🎙 跟读评测：$shadowingTarget"
                tvSourceBadge?.visibility = View.VISIBLE
                tvSourceBadge?.text = "得分 ${res.score}/100 · ${res.grade}"
                answerScroll?.visibility = View.VISIBLE
                tvAnswer?.text = res.feedback
                answerActionsRow?.visibility = View.VISIBLE
            } else {
                submitQuery(spoken)
            }
        }

        try {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    orbView?.orbState = OrbState.LISTENING
                    setStatusDotColor(Color.parseColor(if (shadowingTarget != null) "#EC4899" else "#38BDF8"))
                    tvQuery?.text = if (shadowingTarget != null) {
                        "🎙 请跟读：$shadowingTarget"
                    } else {
                        getString(R.string.status_listening)
                    }
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    orbView?.setAudioLevel(normalized)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    orbView?.setAudioLevel(0f)
                }

                override fun onError(error: Int) {
                    isListening = false
                    orbView?.setAudioLevel(0f)
                    val fallbackText = latestPartialText.trim()
                    if (fallbackText.isNotEmpty()) {
                        handleSpokenResult(fallbackText)
                        return
                    }
                    orbView?.orbState = OrbState.IDLE
                    setStatusDotColor(Color.parseColor("#F59E0B"))
                    tvQuery?.text = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没听清，点麦克风再说或点键盘输入"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "请先在 App 中开启麦克风权限"
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音识别网络异常，可直接打字提问"
                        else -> "语音暂不可用 (code $error)，可直接打字提问"
                    }
                    if (shadowingTarget == null) showTextInput()
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    orbView?.setAudioLevel(0f)
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val finalText = matches?.firstOrNull()?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: latestPartialText.trim()
                    if (finalText.isNotEmpty()) {
                        handleSpokenResult(finalText)
                    } else {
                        orbView?.orbState = OrbState.IDLE
                        setStatusDotColor(Color.parseColor("#F59E0B"))
                        tvQuery?.text = "没听清，请重试或输入单词"
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        latestPartialText = partial
                        tvQuery?.text = "“$partial”"
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE,
                    if (shadowingTarget != null) "en-US" else config.speechLanguage
                )
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }

            isListening = true
            orbView?.orbState = OrbState.LISTENING
            setStatusDotColor(Color.parseColor(if (shadowingTarget != null) "#EC4899" else "#38BDF8"))
            tvQuery?.text = if (shadowingTarget != null) {
                "🎙 请跟读：$shadowingTarget"
            } else {
                getString(R.string.status_listening)
            }
            if (shadowingTarget == null) answerScroll?.visibility = View.GONE
            recognizer.startListening(intent)
        } catch (_: Exception) {
            isListening = false
            orbView?.orbState = OrbState.IDLE
            setStatusDotColor(Color.parseColor("#F59E0B"))
            tvQuery?.text = "启动语音失败，可直接打字查词"
            if (shadowingTarget == null) showTextInput()
        }
    }

    private fun stopListeningInternal() {
        isListening = false
        orbView?.setAudioLevel(0f)
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    private fun refreshRecentWordChips() {
        val container = recentChipsContainer ?: return
        val scroll = recentChipsScroll ?: return
        val recent = settingsRepo.loadHistory()
            .map { it.query.trim() }
            .filter { it.length in 2..24 && !it.contains('\n') }
            .distinctBy { it.lowercase() }
            .take(5)
        container.removeAllViews()
        if (recent.isEmpty()) {
            scroll.visibility = View.GONE
            return
        }
        scroll.visibility = View.VISIBLE
        for (word in recent) {
            val chip = TextView(this).apply {
                text = word
                setTextColor(Color.parseColor("#CBD5E1"))
                textSize = 10.5f
                setPadding(dpToPx(8), dpToPx(3), dpToPx(8), dpToPx(3))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#331E293B"))
                    setStroke(dpToPx(1), Color.parseColor("#4438BDF8"))
                    cornerRadius = dpToPx(10).toFloat()
                }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dpToPx(5)
                }
                layoutParams = lp
                setOnClickListener {
                    submitQuery(word, pushToBackStack = true)
                }
            }
            container.addView(chip)
        }
    }

    private fun renderClickableOverlayAnswer(text: String, currentWord: String) {
        tvAnswer?.text = ClickableWordFormatter.linkify(
            text = text,
            currentWord = currentWord,
            onWordClick = { tappedWord ->
                submitQuery(tappedWord, pushToBackStack = true)
            }
        )
    }

    private fun submitQuery(query: String, ocrOrigin: Boolean = false, pushToBackStack: Boolean = false) {
        config = settingsRepo.loadConfig()
        ensureChatBarAttached()
        activeQueryJob?.cancel()

        if (pushToBackStack && currentQueryText.isNotBlank() && !currentQueryText.equals(query, true)) {
            lookupBackStack.addLast(currentQueryText)
            if (lookupBackStack.size > 15) lookupBackStack.removeFirst()
        }
        btnBackWord?.visibility = if (lookupBackStack.isNotEmpty()) View.VISIBLE else View.GONE

        currentQueryText = query
        currentAnswerText = ""
        currentSpeakTarget = ""
        tvQuery?.text = if (ocrOrigin) "📷 “$query”" else "“$query”"
        tvSourceBadge?.visibility = View.GONE
        answerScroll?.visibility = View.VISIBLE
        answerActionsRow?.visibility = View.GONE
        btnAskAi?.visibility = View.GONE

        if (config.lookupMode == LookupMode.AI_ONLY) {
            streamFromAi(query, isSentence = com.whatorb.app.lens.SentenceXRayAnalyzer.isSentence(query))
            return
        }

        // v3.0.0: Automatic Sentence X-Ray mode for boxed or spoken/typed multi-word English sentences!
        if (com.whatorb.app.lens.SentenceXRayAnalyzer.isSentence(query)) {
            orbView?.orbState = OrbState.THINKING
            setStatusDotColor(Color.parseColor("#38BDF8"))
            tvAnswer?.text = "🔬 正在离线扫描考研/GRE 难词与句法结构…"

            activeQueryJob = serviceScope.launch {
                val report = dictionaryManager.analyzeSentenceOffline(query)
                val formatted = com.whatorb.app.lens.SentenceXRayAnalyzer.formatReport(report)
                orbView?.orbState = OrbState.ANSWERING
                setStatusDotColor(Color.parseColor("#22C55E"))
                tvSourceBadge?.visibility = View.VISIBLE
                val prefix = if (ocrOrigin) "📷 框选长难句 X-Ray · " else "🔬 离线长难句 X-Ray · "
                tvSourceBadge?.text = "$prefix${report.elapsedMs}ms · 点蓝词跳查"

                currentAnswerText = formatted
                currentSpeakTarget = query
                renderClickableOverlayAnswer(formatted, "")
                answerScroll?.post { answerScroll?.scrollTo(0, 0) }
                answerActionsRow?.visibility = View.VISIBLE
                btnAskAi?.visibility = View.VISIBLE
                settingsRepo.addHistoryItem(query.take(64), formatted)
                refreshRecentWordChips()
            }
            return
        }

        orbView?.orbState = OrbState.THINKING
        setStatusDotColor(Color.parseColor("#38BDF8"))
        tvAnswer?.text = "正在本地秒查…"

        activeQueryJob = serviceScope.launch {
            val localHit = dictionaryManager.lookupLocal(config, query)
            if (localHit != null) {
                orbView?.orbState = OrbState.ANSWERING
                setStatusDotColor(Color.parseColor("#22C55E"))
                tvSourceBadge?.visibility = View.VISIBLE
                val prefix = if (ocrOrigin) "📷 鹰眼识屏 · " else "⚡ "
                tvSourceBadge?.text = "$prefix${localHit.sourceLabel} · ${localHit.elapsedMs}ms · 点蓝词连查"

                currentAnswerText = localHit.formattedText
                currentSpeakTarget = localHit.headword
                renderClickableOverlayAnswer(currentAnswerText, localHit.headword)
                answerScroll?.post { answerScroll?.scrollTo(0, 0) }

                answerActionsRow?.visibility = View.VISIBLE
                btnAskAi?.visibility = View.VISIBLE
                settingsRepo.addHistoryItem(query, currentAnswerText)
                refreshRecentWordChips()

                if (config.autoSpeak) {
                    speakText(localHit.headword)
                }
                return@launch
            }

            when (config.lookupMode) {
                LookupMode.LOCAL_FIRST -> {
                    if (config.apiKey.isNotBlank()) {
                        streamFromAi(query)
                    } else {
                        orbView?.orbState = OrbState.IDLE
                        setStatusDotColor(Color.parseColor("#F59E0B"))
                        tvSourceBadge?.visibility = View.VISIBLE
                        tvSourceBadge?.text = if (ocrOrigin) "📷 鹰眼识屏 · 离线未命中" else "离线词库未命中"
                        tvAnswer?.text = "识别文本：$query\n\n本地词库未收录整句或冷门表达。在「词典」页填入 AI API Key 后即可自动解答。"
                    }
                }
                LookupMode.MDX_ONLY -> {
                    orbView?.orbState = OrbState.IDLE
                    setStatusDotColor(Color.parseColor("#F59E0B"))
                    tvSourceBadge?.visibility = View.VISIBLE
                    tvSourceBadge?.text = "仅 MDX 词典模式"
                    tvAnswer?.text = if (config.mdxFilePath.isBlank()) {
                        "尚未导入 .mdx 词典文件。请在「词典」页导入牛津等 .mdx 文件，或切换为「本地秒查+AI」。"
                    } else {
                        "当前导入的 MDX 词典未收录「$query」。可点下方「AI详解」或切换模式。"
                    }
                    answerActionsRow?.visibility = View.VISIBLE
                    btnAskAi?.visibility = View.VISIBLE
                }
                LookupMode.BUILTIN_ONLY -> {
                    orbView?.orbState = OrbState.IDLE
                    setStatusDotColor(Color.parseColor("#F59E0B"))
                    tvSourceBadge?.visibility = View.VISIBLE
                    tvSourceBadge?.text = "仅内置词库模式"
                    tvAnswer?.text = "内置考研/GRE 词库未收录「$query」。可点下方「AI详解」或切换为「本地秒查+AI」。"
                    answerActionsRow?.visibility = View.VISIBLE
                    btnAskAi?.visibility = View.VISIBLE
                }
                LookupMode.AI_ONLY -> streamFromAi(query)
            }
        }
    }

    private fun streamFromAi(query: String, isSentence: Boolean = com.whatorb.app.lens.SentenceXRayAnalyzer.isSentence(query)) {
        config = settingsRepo.loadConfig()
        activeQueryJob?.cancel()

        currentAnswerText = ""
        currentSpeakTarget = ""
        setStatusDotColor(Color.parseColor("#8B5CF6"))
        orbView?.orbState = OrbState.THINKING
        tvSourceBadge?.visibility = View.VISIBLE
        val modeTag = if (isSentence) "AI 长难句拆解" else "AI"
        tvSourceBadge?.text = "✨ $modeTag · ${config.provider.displayName} (${config.model})"
        answerScroll?.visibility = View.VISIBLE
        tvAnswer?.text = getString(R.string.status_thinking)
        answerActionsRow?.visibility = View.GONE
        btnAskAi?.visibility = View.GONE

        if (config.apiKey.isBlank()) {
            orbView?.orbState = OrbState.IDLE
            setStatusDotColor(Color.parseColor("#F59E0B"))
            tvAnswer?.text = "还没有配置 AI API Key。\n在「词典」页填入 DeepSeek / Gemini / OpenAI Key 即可开启 AI 详解。"
            return
        }

        activeQueryJob = serviceScope.launch {
            val buffer = StringBuilder()
            try {
                val flow = if (isSentence) {
                    aiClient.askSentenceBreakdownStream(config, query)
                } else {
                    aiClient.askStream(config, query)
                }
                flow.collect { chunk ->
                    if (buffer.isEmpty()) {
                        orbView?.orbState = OrbState.ANSWERING
                        setStatusDotColor(Color.parseColor("#22C55E"))
                    }
                    buffer.append(chunk)
                    currentAnswerText = buffer.toString().trim()
                    tvAnswer?.text = currentAnswerText
                    answerScroll?.post {
                        answerScroll?.fullScroll(View.FOCUS_DOWN)
                    }
                }

                if (currentAnswerText.isNotEmpty()) {
                    answerActionsRow?.visibility = View.VISIBLE
                    btnAskAi?.visibility = View.GONE
                    settingsRepo.addHistoryItem(query, currentAnswerText)
                    if (config.autoSpeak) {
                        speakText(currentAnswerText)
                    }
                }
            } catch (e: Exception) {
                orbView?.orbState = OrbState.IDLE
                setStatusDotColor(Color.parseColor("#EF4444"))
                tvAnswer?.text = e.message ?: "请求失败，请检查网络或 API Key"
            }
        }
    }

    private fun speakText(text: String) {
        if (!isTtsReady || text.isBlank()) return
        val clean = text.replace(Regex("[【】*/#📷]"), " ").trim()
        val hasChinese = clean.any { it in '\u4E00'..'\u9FFF' }
        tts?.language = if (hasChinese) Locale.CHINA else Locale.US
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "what_orb_tts")
    }

    private fun setStatusDotColor(color: Int) {
        val drawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        statusDot?.background = drawable
    }

    private fun openSettingsApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    private fun getScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun dpToPx(dp: Int): Int =
        (dp * resources.displayMetrics.density).toInt()

    companion object {
        private const val CHANNEL_ID = "what_orb_overlay_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_STOP = "com.whatorb.app.ACTION_STOP"
        const val ACTION_REFRESH_CONFIG = "com.whatorb.app.ACTION_REFRESH_CONFIG"
        const val ACTION_TRIGGER_VOICE = "com.whatorb.app.ACTION_TRIGGER_VOICE"
        const val ACTION_START_BOX_OCR = "com.whatorb.app.ACTION_START_BOX_OCR"
        const val ACTION_MEDIA_PROJECTION_RESULT = "com.whatorb.app.ACTION_MEDIA_PROJECTION_RESULT"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FloatingOrbService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingOrbService::class.java))
        }

        fun refreshConfig(context: Context) {
            if (_isRunning.value) {
                val intent = Intent(context, FloatingOrbService::class.java).apply {
                    action = ACTION_REFRESH_CONFIG
                }
                context.startService(intent)
            }
        }
    }
}
