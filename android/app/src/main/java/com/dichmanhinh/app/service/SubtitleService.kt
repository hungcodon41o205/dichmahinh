package com.dichmanhinh.app.service

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.dichmanhinh.app.R
import com.dichmanhinh.app.model.LanguageOption
import com.dichmanhinh.app.ocr.OcrAndTranslateEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

class SubtitleService : Service() {

    companion object {
        const val ACTION_START = "com.dichmanhinh.app.ACTION_START"
        const val ACTION_UPDATE_CONFIG = "com.dichmanhinh.app.ACTION_UPDATE_CONFIG"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SOURCE_LANG = "source_lang"
        const val EXTRA_TARGET_LANG = "target_lang"
        const val EXTRA_FONT_SIZE = "font_size"
        const val EXTRA_ALPHA = "overlay_alpha"
        const val EXTRA_SHOW_ORIGINAL = "show_original"
        const val EXTRA_PREFER_ONLINE = "prefer_online"

        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "subtitle_translator_channel"
        private const val NOTIFICATION_ID = 1001
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loopJob: Job? = null

    private lateinit var windowManager: WindowManager
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var engine: OcrAndTranslateEngine? = null

    private var screenWidth = 1080
    private var screenHeight = 2400
    private var screenDensity = 420
    private var captureRect = Rect(60, 1700, 1020, 2150)

    private var isPaused = false
    private var showOriginal = true
    private var preferOnline = true
    private var fontSizeSp = 18f
    private var bgAlpha = 0.82f
    private var currentSourceLang = LanguageOption.ENGLISH
    private var currentTargetLang = LanguageOption.VIETNAMESE

    private var subtitleView: View? = null
    private var origTextView: TextView? = null
    private var transTextView: TextView? = null
    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var controlMenuView: View? = null
    private var controlMenuParams: WindowManager.LayoutParams? = null
    private var pauseBtnView: TextView? = null
    private var regionSelectorView: View? = null
    private var langPickerView: View? = null
    private var isMenuExpanded = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi

        // Default region: bottom ~20% of screen where subtitles usually appear
        captureRect = Rect(
            (screenWidth * 0.05f).toInt(),
            (screenHeight * 0.72f).toInt(),
            (screenWidth * 0.95f).toInt(),
            (screenHeight * 0.90f).toInt()
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_UPDATE_CONFIG && isRunning) {
            applyConfigUpdate(intent)
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            Toast.makeText(this, "Chưa cấp quyền quay/chụp màn hình", Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }

        currentSourceLang = LanguageOption.fromNameOrDefault(
            intent.getStringExtra(EXTRA_SOURCE_LANG),
            LanguageOption.ENGLISH
        )
        currentTargetLang = LanguageOption.fromNameOrDefault(
            intent.getStringExtra(EXTRA_TARGET_LANG),
            LanguageOption.VIETNAMESE
        )
        fontSizeSp = intent.getFloatExtra(EXTRA_FONT_SIZE, 18f)
        bgAlpha = intent.getFloatExtra(EXTRA_ALPHA, 0.82f)
        showOriginal = intent.getBooleanExtra(EXTRA_SHOW_ORIGINAL, true)
        preferOnline = intent.getBooleanExtra(EXTRA_PREFER_ONLINE, true)

        cleanupPipeline()
        try {
            setupOverlays()
            setupMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Lỗi khởi tạo dịch màn hình: ${e.localizedMessage}",
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
            return START_NOT_STICKY
        }

        isRunning = true
        engine = OcrAndTranslateEngine(currentSourceLang, currentTargetLang, preferOnlineSmooth = preferOnline)
        startTranslationLoop(currentSourceLang, currentTargetLang)

        // Mở luôn khung kéo chọn vùng phụ đề khi vừa bấm Bắt đầu
        showRegionSelector(getOverlayWindowType())

        return START_NOT_STICKY
    }

    private fun applyConfigUpdate(intent: Intent) {
        val newSource = LanguageOption.fromNameOrDefault(
            intent.getStringExtra(EXTRA_SOURCE_LANG),
            currentSourceLang
        )
        val newTarget = LanguageOption.fromNameOrDefault(
            intent.getStringExtra(EXTRA_TARGET_LANG),
            currentTargetLang
        )
        val newPreferOnline = intent.getBooleanExtra(EXTRA_PREFER_ONLINE, preferOnline)
        fontSizeSp = intent.getFloatExtra(EXTRA_FONT_SIZE, fontSizeSp)
        bgAlpha = intent.getFloatExtra(EXTRA_ALPHA, bgAlpha)
        showOriginal = intent.getBooleanExtra(EXTRA_SHOW_ORIGINAL, showOriginal)

        applyOverlayStyle()

        if (newSource != currentSourceLang || newTarget != currentTargetLang || newPreferOnline != preferOnline) {
            switchLanguages(newSource, newTarget, newPreferOnline)
        }
    }

    private fun applyOverlayStyle() {
        origTextView?.textSize = (fontSizeSp - 4f).coerceAtLeast(11f)
        origTextView?.visibility = if (showOriginal) View.VISIBLE else View.GONE
        transTextView?.textSize = fontSizeSp
        subtitleView?.background = GradientDrawable().apply {
            setColor(Color.argb((bgAlpha * 255).toInt().coerceIn(60, 245), 17, 24, 39))
            cornerRadius = 28f
            setStroke(2, Color.argb(120, 75, 85, 99))
        }
    }

    private fun switchLanguages(
        newSource: LanguageOption,
        newTarget: LanguageOption,
        newPreferOnline: Boolean = preferOnline
    ) {
        currentSourceLang = newSource
        currentTargetLang = newTarget
        preferOnline = newPreferOnline
        loopJob?.cancel()
        engine?.close()
        engine = OcrAndTranslateEngine(currentSourceLang, currentTargetLang, preferOnlineSmooth = preferOnline)
        startTranslationLoop(currentSourceLang, currentTargetLang)
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Dịch Phụ Đề Màn Hình",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Đang dịch phụ đề màn hình")
            .setContentText("Chạm nút nổi trên màn hình để tạm dừng hoặc chọn vùng")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setOngoing(true)
            .build()
    }

    @SuppressLint("WrongConstant")
    private fun setupMediaProjection(resultCode: Int, resultData: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, resultData)
        // Android 14+ (API 34) requires registering a callback BEFORE createVirtualDisplay
        projection?.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    scope.launch { stopSelf() }
                }
            },
            Handler(Looper.getMainLooper())
        )
        mediaProjection = projection
        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "SubtitleCapture",
            screenWidth,
            screenHeight,
            screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )
    }

    private fun startTranslationLoop(sourceLang: LanguageOption, targetLang: LanguageOption) {
        loopJob = scope.launch {
            updateOverlayText(
                "",
                "Đang chuẩn bị gói ngôn ngữ ${sourceLang.displayName} → ${targetLang.displayName}..."
            )
            try {
                withContext(Dispatchers.IO) { engine?.ensureModelReady() }
                updateOverlayText("", "Sẵn sàng! Kéo nút ⌖ để chọn đúng vùng phụ đề nếu cần.")
            } catch (e: Exception) {
                updateOverlayText("", "Lỗi tải gói ngôn ngữ (cần mạng lần đầu): ${e.localizedMessage}")
            }

            while (isActive) {
                if (isPaused) {
                    delay(150)
                    continue
                }

                val startMs = System.currentTimeMillis()
                try {
                    val cropped = withContext(Dispatchers.Default) { captureCroppedBitmap() }
                    if (cropped != null) {
                        val currentEngine = engine
                        if (currentEngine != null && currentEngine.hasFrameChanged(cropped)) {
                            val result = withContext(Dispatchers.IO) {
                                currentEngine.recognizeAndTranslate(cropped)
                            }
                            if (result != null) {
                                updateOverlayText(result.first, result.second)
                            }
                        }
                        cropped.recycle()
                    }
                } catch (_: Exception) {
                    // Ignore transient frame read errors
                }

                val elapsed = System.currentTimeMillis() - startMs
                delay((250L - elapsed).coerceAtLeast(50L))
            }
        }
    }

    private fun captureCroppedBitmap(): Bitmap? {
        val image = imageReader?.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * screenWidth

            val fullBitmap = Bitmap.createBitmap(
                screenWidth + rowPadding / pixelStride,
                screenHeight,
                Bitmap.Config.ARGB_8888
            )
            fullBitmap.copyPixelsFromBuffer(buffer)

            val left = captureRect.left.coerceIn(0, screenWidth - 20)
            val top = captureRect.top.coerceIn(0, screenHeight - 20)
            val width = captureRect.width().coerceIn(20, screenWidth - left)
            val height = captureRect.height().coerceIn(20, screenHeight - top)

            val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
            fullBitmap.recycle()
            cropped
        } finally {
            image.close()
        }
    }

    private fun getOverlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupOverlays() {
        val overlayType = getOverlayWindowType()

        // 1. Subtitle Display Box
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 20)
            background = GradientDrawable().apply {
                setColor(Color.argb((bgAlpha * 255).toInt().coerceIn(60, 245), 17, 24, 39))
                cornerRadius = 28f
                setStroke(2, Color.argb(120, 75, 85, 99))
            }
        }

        val origTv = TextView(this).apply {
            textSize = (fontSizeSp - 4f).coerceAtLeast(11f)
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            visibility = if (showOriginal) View.VISIBLE else View.GONE
        }
        val transTv = TextView(this).apply {
            textSize = fontSizeSp
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            text = "Đang khởi động..."
        }
        container.addView(origTv)
        container.addView(transTv)

        val subParams = WindowManager.LayoutParams(
            (screenWidth * 0.92f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (screenHeight * 0.14f).toInt()
        }

        attachDragListener(container, subParams)
        windowManager.addView(container, subParams)
        subtitleView = container
        origTextView = origTv
        transTextView = transTv

        // 2. Messenger-style Edge-Snapping Kitty Floating Bubble
        val density = resources.displayMetrics.density
        val bubbleSizePx = (56 * density).toInt()
        val padPx = (4 * density).toInt()
        val bubble = ImageView(this).apply {
            setImageResource(R.drawable.kitty_icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setPadding(padPx, padPx, padPx, padPx)
            clipToOutline = true
            alpha = 0.85f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke((2.5f * density).toInt(), Color.parseColor("#FF7AA2"))
            }
        }

        val bParams = WindowManager.LayoutParams(
            bubbleSizePx,
            bubbleSizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth - bubbleSizePx + (10 * density).toInt() // tucked slightly into right edge
            y = (screenHeight * 0.28f).toInt()
        }

        // 3. Expandable Control Menu (hidden by default; shown when tapping the bubble)
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 10, 16, 10)
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 15, 23, 42))
                cornerRadius = 48f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
        }

        fun makeMenuButton(label: String, colorHex: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 13f
                setTextColor(Color.parseColor(colorHex))
                setPadding(18, 8, 18, 8)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setOnClickListener { onClick() }
            }
        }

        val pauseBtn = makeMenuButton("⏸ Tạm dừng", "#FACC15") {
            isPaused = !isPaused
            pauseBtnView?.text = if (isPaused) "▶ Tiếp tục" else "⏸ Tạm dừng"
            toggleControlMenu(false)
        }
        val langBtn = makeMenuButton("🌐 Đổi tiếng", "#F472B6") {
            toggleControlMenu(false)
            showQuickLangPicker(overlayType)
        }
        val regionBtn = makeMenuButton("⌖ Chọn vùng", "#38BDF8") {
            toggleControlMenu(false)
            showRegionSelector(overlayType)
        }
        val stopBtn = makeMenuButton("✕ Tắt", "#F87171") {
            stopSelf()
        }

        menu.addView(pauseBtn)
        menu.addView(langBtn)
        menu.addView(regionBtn)
        menu.addView(stopBtn)

        val mParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (20 * density).toInt()
            y = bParams.y
        }

        attachBubbleTouchListener(bubble, bParams, bubbleSizePx, (10 * density).toInt())
        windowManager.addView(menu, mParams)
        windowManager.addView(bubble, bParams)

        bubbleView = bubble
        bubbleParams = bParams
        controlMenuView = menu
        controlMenuParams = mParams
        pauseBtnView = pauseBtn
    }

    private fun toggleControlMenu(expand: Boolean) {
        isMenuExpanded = expand
        val menu = controlMenuView ?: return
        val mParams = controlMenuParams ?: return
        val bParams = bubbleParams ?: return
        if (expand) {
            val isOnLeft = bParams.x < screenWidth / 2
            mParams.gravity = Gravity.TOP or if (isOnLeft) Gravity.START else Gravity.END
            mParams.x = (bParams.width + 16)
            mParams.y = bParams.y
            windowManager.updateViewLayout(menu, mParams)
            menu.visibility = View.VISIBLE
            bubbleView?.alpha = 1.0f
        } else {
            menu.visibility = View.GONE
            bubbleView?.alpha = 0.72f
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBubbleTouchListener(
        view: View,
        params: WindowManager.LayoutParams,
        bubbleSizePx: Int,
        tuckOffsetPx: Int
    ) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    view.alpha = 1.0f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > 10 || kotlin.math.abs(dy) > 10) {
                        moved = true
                        if (isMenuExpanded) toggleControlMenu(false)
                    }
                    params.x = (initX + dx).coerceIn(-tuckOffsetPx, screenWidth - bubbleSizePx + tuckOffsetPx)
                    params.y = (initY + dy).coerceIn(40, screenHeight - bubbleSizePx - 80)
                    windowManager.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        toggleControlMenu(!isMenuExpanded)
                    } else {
                        // Snap to nearest left or right edge and tuck slightly into the edge
                        val snapLeft = (params.x + bubbleSizePx / 2) < (screenWidth / 2)
                        params.x = if (snapLeft) -tuckOffsetPx else (screenWidth - bubbleSizePx + tuckOffsetPx)
                        windowManager.updateViewLayout(view, params)
                        view.alpha = 0.72f
                    }
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(view: View, params: WindowManager.LayoutParams) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if ((params.gravity and Gravity.END) == Gravity.END) {
                        params.x = initX - dx
                    } else {
                        params.x = initX + dx
                    }
                    params.y = initY + dy
                    windowManager.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }
    }

    private fun showQuickLangPicker(overlayType: Int) {
        if (langPickerView != null) return
        val density = resources.displayMetrics.density
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * density).toInt(), (14 * density).toInt(), (18 * density).toInt(), (14 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.argb(245, 255, 240, 245))
                cornerRadius = 24f * density
                setStroke((2 * density).toInt(), Color.parseColor("#FF8FAB"))
            }
        }
        val title = TextView(this).apply {
            text = "🎀 Chọn ngôn ngữ trên màn hình"
            textSize = 15f
            setTextColor(Color.parseColor("#6D4C52"))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, (10 * density).toInt())
        }
        card.addView(title)

        for (opt in LanguageOption.entries) {
            if (opt == currentTargetLang) continue
            val isSelected = opt == currentSourceLang
            val item = TextView(this).apply {
                text = if (isSelected) "✓ ${opt.displayName}" else opt.displayName
                textSize = 15f
                setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#6D4C52"))
                setTypeface(typeface, if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
                background = GradientDrawable().apply {
                    setColor(if (isSelected) Color.parseColor("#FF6B9A") else Color.WHITE)
                    cornerRadius = 14f * density
                    setStroke((1 * density).toInt(), Color.parseColor("#F9C6D7"))
                }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * density).toInt() }
                layoutParams = lp
                setOnClickListener {
                    windowManager.removeView(card)
                    langPickerView = null
                    switchLanguages(opt, currentTargetLang, preferOnline)
                }
            }
            card.addView(item)
        }

        val closeBtn = TextView(this).apply {
            text = "Đóng"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#9C7A82"))
            setPadding(0, (6 * density).toInt(), 0, 0)
            setOnClickListener {
                windowManager.removeView(card)
                langPickerView = null
            }
        }
        card.addView(closeBtn)

        val params = WindowManager.LayoutParams(
            (screenWidth * 0.72f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        langPickerView = card
        windowManager.addView(card, params)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showRegionSelector(overlayType: Int) {
        if (regionSelectorView != null) return
        val wasPaused = isPaused
        isPaused = true

        val density = resources.displayMetrics.density
        val handleRadius = 22f * density
        val touchSlop = 48f * density
        val minWidth = (120 * density).toInt()
        val minHeight = (60 * density).toInt()
        val draftRect = Rect(captureRect)

        val rootLayout = android.widget.FrameLayout(this)

        val selectorCanvas = object : View(this) {
            private var activeMode = 0 // 0=none, 1=move, 2=TL, 3=TR, 4=BL, 5=BR
            private var lastX = 0f
            private var lastY = 0f

            private val borderPaint = Paint().apply {
                color = Color.parseColor("#22D3EE")
                style = Paint.Style.STROKE
                strokeWidth = 3f * density
            }
            private val fillPaint = Paint().apply {
                color = Color.argb(45, 34, 211, 238)
                style = Paint.Style.FILL
            }
            private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#22D3EE")
                style = Paint.Style.FILL
            }
            private val handleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 2.5f * density
            }
            private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.YELLOW
                textSize = 15f * density
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }

            override fun onDraw(canvas: Canvas) {
                canvas.drawColor(Color.argb(115, 0, 0, 0))
                canvas.drawText(
                    "Kéo ô hoặc 4 góc để chỉnh vùng phụ đề • Bấm ✓ để lưu",
                    width / 2f,
                    56f * density,
                    textPaint
                )

                val l = draftRect.left.toFloat()
                val t = draftRect.top.toFloat()
                val r = draftRect.right.toFloat()
                val b = draftRect.bottom.toFloat()

                canvas.drawRect(l, t, r, b, fillPaint)
                canvas.drawRect(l, t, r, b, borderPaint)

                // Draw 4 corner resize handles
                val corners = listOf(l to t, r to t, l to b, r to b)
                for ((cx, cy) in corners) {
                    canvas.drawCircle(cx, cy, handleRadius * 0.55f, handlePaint)
                    canvas.drawCircle(cx, cy, handleRadius * 0.55f, handleBorderPaint)
                }
            }

            private fun near(x: Float, y: Float, cx: Int, cy: Int): Boolean {
                return kotlin.math.hypot((x - cx).toDouble(), (y - cy).toDouble()) <= touchSlop
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                val x = event.x
                val y = event.y
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        activeMode = when {
                            near(x, y, draftRect.left, draftRect.top) -> 2
                            near(x, y, draftRect.right, draftRect.top) -> 3
                            near(x, y, draftRect.left, draftRect.bottom) -> 4
                            near(x, y, draftRect.right, draftRect.bottom) -> 5
                            draftRect.contains(x.toInt(), y.toInt()) -> 1
                            else -> 0
                        }
                        lastX = x
                        lastY = y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (x - lastX).toInt()
                        val dy = (y - lastY).toInt()
                        when (activeMode) {
                            1 -> { // Move entire box
                                val w = draftRect.width()
                                val h = draftRect.height()
                                val newL = (draftRect.left + dx).coerceIn(0, screenWidth - w)
                                val newT = (draftRect.top + dy).coerceIn(0, screenHeight - h)
                                draftRect.set(newL, newT, newL + w, newT + h)
                            }
                            2 -> { // Top-Left
                                draftRect.left = (draftRect.left + dx).coerceIn(0, draftRect.right - minWidth)
                                draftRect.top = (draftRect.top + dy).coerceIn(0, draftRect.bottom - minHeight)
                            }
                            3 -> { // Top-Right
                                draftRect.right = (draftRect.right + dx).coerceIn(draftRect.left + minWidth, screenWidth)
                                draftRect.top = (draftRect.top + dy).coerceIn(0, draftRect.bottom - minHeight)
                            }
                            4 -> { // Bottom-Left
                                draftRect.left = (draftRect.left + dx).coerceIn(0, draftRect.right - minWidth)
                                draftRect.bottom = (draftRect.bottom + dy).coerceIn(draftRect.top + minHeight, screenHeight)
                            }
                            5 -> { // Bottom-Right
                                draftRect.right = (draftRect.right + dx).coerceIn(draftRect.left + minWidth, screenWidth)
                                draftRect.bottom = (draftRect.bottom + dy).coerceIn(draftRect.top + minHeight, screenHeight)
                            }
                        }
                        lastX = x
                        lastY = y
                        invalidate()
                    }
                    MotionEvent.ACTION_UP -> {
                        activeMode = 0
                    }
                }
                return true
            }
        }

        // Action Bar with ✓ (Confirm) and ✕ (Cancel)
        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 15, 23, 42))
                cornerRadius = 40f * density
                setStroke((1.5f * density).toInt(), Color.parseColor("#334155"))
            }
        }

        fun makeActionBtn(label: String, bgHex: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding((22 * density).toInt(), (10 * density).toInt(), (22 * density).toInt(), (10 * density).toInt())
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = 28f * density
                }
                setOnClickListener { onClick() }
            }
        }

        val cancelBtn = makeActionBtn("✕ Hủy", "#EF4444") {
            windowManager.removeView(rootLayout)
            regionSelectorView = null
            isPaused = wasPaused
        }
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams((16 * density).toInt(), 1)
        }
        val confirmBtn = makeActionBtn("✓ Xác nhận", "#22C55E") {
            captureRect = Rect(draftRect)
            windowManager.removeView(rootLayout)
            regionSelectorView = null
            isPaused = wasPaused
        }

        actionBar.addView(cancelBtn)
        actionBar.addView(spacer)
        actionBar.addView(confirmBtn)

        rootLayout.addView(
            selectorCanvas,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        rootLayout.addView(
            actionBar,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (44 * density).toInt()
            }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        regionSelectorView = rootLayout
        windowManager.addView(rootLayout, params)
    }

    private fun updateOverlayText(original: String, translated: String) {
        origTextView?.text = original
        origTextView?.visibility =
            if (showOriginal && original.isNotBlank()) View.VISIBLE else View.GONE
        transTextView?.text = translated
    }

    private fun cleanupPipeline() {
        isRunning = false
        loopJob?.cancel()
        loopJob = null
        engine?.close()
        engine = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null

        subtitleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        controlMenuView?.let { runCatching { windowManager.removeView(it) } }
        regionSelectorView?.let { runCatching { windowManager.removeView(it) } }
        langPickerView?.let { runCatching { windowManager.removeView(it) } }
        subtitleView = null
        bubbleView = null
        controlMenuView = null
        regionSelectorView = null
        langPickerView = null
    }

    override fun onDestroy() {
        cleanupPipeline()
        scope.cancel()
        super.onDestroy()
    }
}
