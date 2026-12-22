package com.lumimulti.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatingBubbleService : Service() {

    companion object {
        const val CHANNEL_ID = "lumimulti_webview_bg_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START_BUBBLE = "com.lumimulti.overlay.ACTION_START_BUBBLE"
        const val ACTION_UPDATE_ECO = "com.lumimulti.overlay.ACTION_UPDATE_ECO"
        const val ACTION_HIDE_BUBBLE_ONLY = "com.lumimulti.overlay.ACTION_HIDE_BUBBLE_ONLY"
        const val ACTION_RESTORE_ONLY = "com.lumimulti.overlay.ACTION_RESTORE_ONLY"
        const val ACTION_CLOSE_ALL = "com.lumimulti.overlay.ACTION_CLOSE_ALL"

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private var wakeLock: PowerManager.WakeLock? = null

    private var webHostView: FrameLayout? = null
    private var webHostParams: WindowManager.LayoutParams? = null

    private var bubbleView: FrameLayout? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var isForegroundStarted = false
    private var isMiniPreview = false
    private var keepWebViewAliveOnStop = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        syncWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE_BUBBLE_ONLY -> {
                keepWebViewAliveOnStop = true
                removeBubbleOnly()
                if (webHostView == null) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_RESTORE_ONLY -> {
                keepWebViewAliveOnStop = true
                removeOverlayViews()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CLOSE_ALL -> {
                keepWebViewAliveOnStop = false
                if (WebViewHolder.isProcessIsolationMode()) {
                    SlotBroadcast.send(applicationContext, SlotBroadcast.CMD_CLOSE_ALL)
                }
                removeOverlayViews()
                WebViewHolder.destroyAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_ECO -> {
                syncWakeLock()
                updateHostResolutionForMode()
                WebViewHolder.refreshEcoFromStore(applicationContext, allInBackground = true)
                return START_NOT_STICKY
            }
            else -> {
                keepWebViewAliveOnStop = true
                if (WebViewHolder.isProcessIsolationMode()) {
                    try {
                        stopService(Intent(this, Slot1KeepAliveService::class.java))
                    } catch (_: Exception) {
                    }
                }
                syncWakeLock()
                startAsForeground()
                attachAllWebViewsOffscreen()
                WebViewHolder.refreshEcoFromStore(applicationContext, allInBackground = true)
                showFloatingBubble()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        if (isForegroundStarted) return
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForegroundStarted = true
    }

    private fun buildNotification(): Notification {
        val targetClass = if (WebViewHolder.isProcessIsolationMode()) {
            SlotRoutes.activityClassFor(
                SlotStateStore.getActiveSlot(applicationContext, WebViewHolder.TARGET_URL)
            )
        } else {
            MainActivity::class.java
        }
        val openAppIntent = Intent(this, targetClass).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra("from_floating_bubble", true)
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingBubbleService::class.java).apply {
            action = ACTION_CLOSE_ALL
        }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val eco = WebViewHolder.getEcoSettings(applicationContext)
        val awakeCount = WebViewHolder.getAwakeInstanceCount(applicationContext)
        val fpsLabel = if (eco.bgFps > 0) "Eco ${eco.bgFps}fps" else "Full FPS"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LumiMulti กำลังทำงานเบื้องหลัง")
            .setContentText("รัน $awakeCount บัญชี · $fpsLabel · แตะเพื่อขยาย")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setLargeIcon(BitmapFactory.decodeResource(resources, R.drawable.ic_bubble_logo))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "ปิดทั้งหมด", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LumiMulti Background Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "คงสถานะทุก WebView Instance ให้เกมและสคริปต์ทำงานต่อเบื้องหลัง"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun computeOffscreenSize(): Pair<Int, Int> {
        val metrics = resources.displayMetrics
        val eco = WebViewHolder.getEcoSettings(applicationContext)
        return if (eco.halfResBg) {
            // ลดขนาดลงครึ่งหนึ่ง (ลดงาน GPU fill-rate ~4x) แต่ไม่ต่ำกว่า 320px เพื่อกัน WebGL จอดำ
            Pair(
                (metrics.widthPixels * 0.5f).toInt().coerceAtLeast(320),
                (metrics.heightPixels * 0.5f).toInt().coerceAtLeast(320)
            )
        } else {
            Pair(metrics.widthPixels, metrics.heightPixels)
        }
    }

    private fun updateHostResolutionForMode() {
        val host = webHostView ?: return
        val params = webHostParams ?: return
        if (isMiniPreview) {
            params.width = dp(240)
            params.height = dp(150)
            params.x = dp(16)
            params.y = dp(120)
            params.alpha = 1f
            params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        } else {
            val (w, h) = computeOffscreenSize()
            params.width = w
            params.height = h
            params.x = 0
            params.y = 0
            params.alpha = 0.005f
            params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        }
        windowManager.updateViewLayout(host, params)
    }

    /**
     * วางเฉพาะ WebView Instance ที่ไม่ Sleep ไว้ใน Overlay Window (ลดความละเอียด 0.5x ได้ถ้าเปิด Eco)
     * เพื่อประหยัด GPU และคงให้ทุกบัญชีทำงานต่อเนื่องเบื้องหลังพร้อมกันโดยไม่จอดำ
     */
    private fun attachAllWebViewsOffscreen() {
        if (webHostView != null) {
            WebViewHolder.keepAllRunning()
            return
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val (hostW, hostH) = computeOffscreenSize()
        val params = WindowManager.LayoutParams(
            hostW,
            hostH,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            alpha = 0.005f
        }

        val host = FrameLayout(this)
        val pairs = WebViewHolder.getAllAwakeWebViews(applicationContext)
        if (pairs.isEmpty()) {
            return
        }
        WebViewHolder.bindAllContexts(applicationContext)

        val fullParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        val activeId = WebViewHolder.activeInstanceId
        for ((_, webView) in pairs) {
            WebViewHolder.detachFromParent(webView)
            host.addView(webView, fullParams)
            webView.visibility = View.VISIBLE
            webView.alpha = 1f
        }
        pairs.firstOrNull { it.first.id == activeId }?.second?.bringToFront()

        windowManager.addView(host, params)
        webHostView = host
        webHostParams = params
        WebViewHolder.keepAllRunning()
    }

    private fun toggleMiniPreview() {
        isMiniPreview = !isMiniPreview
        updateHostResolutionForMode()
        WebViewHolder.keepAllRunning()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingBubble() {
        if (bubbleView != null) return

        val size = dp(58)
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val screenWidth = resources.displayMetrics.widthPixels
        val params = WindowManager.LayoutParams(
            size, size,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth - size - dp(12)
            y = dp(220)
        }

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#0B2A5B"))
            setStroke(dp(2), Color.parseColor("#7DD3FC"))
        }

        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_bubble_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }

        val container = FrameLayout(this).apply {
            background = bg
            elevation = dp(10).toFloat()
            addView(icon)
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var longPressTriggered = false
        val longPressHandler = Handler(Looper.getMainLooper())
        val longPressRunnable = Runnable {
            if (!moved) {
                longPressTriggered = true
                toggleMiniPreview()
            }
        }

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    longPressTriggered = false
                    longPressHandler.postDelayed(longPressRunnable, 600L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        longPressHandler.removeCallbacks(longPressRunnable)
                    }
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager.updateViewLayout(container, params)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPressHandler.removeCallbacks(longPressRunnable)
                    if (event.action == MotionEvent.ACTION_UP && !longPressTriggered) {
                        if (!moved) {
                            restoreMainActivity()
                        } else {
                            snapBubbleToEdge(container, params, size)
                        }
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(container, params)
        bubbleView = container
        bubbleParams = params
    }

    private fun snapBubbleToEdge(
        view: View,
        params: WindowManager.LayoutParams,
        size: Int
    ) {
        val screenWidth = resources.displayMetrics.widthPixels
        val margin = dp(12)
        val targetX = if (params.x + size / 2 < screenWidth / 2) {
            margin
        } else {
            screenWidth - size - margin
        }

        ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 200
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                if (view.isAttachedToWindow) {
                    windowManager.updateViewLayout(view, params)
                }
            }
            start()
        }
    }

    private fun restoreMainActivity() {
        val targetClass = if (WebViewHolder.isProcessIsolationMode()) {
            SlotRoutes.activityClassFor(
                SlotStateStore.getActiveSlot(applicationContext, WebViewHolder.TARGET_URL)
            )
        } else {
            MainActivity::class.java
        }
        val intent = Intent(this, targetClass).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra("from_floating_bubble", true)
        }
        startActivity(intent)
    }

    private fun removeBubbleOnly() {
        bubbleView?.let { bubble ->
            try {
                if (bubble.isAttachedToWindow) windowManager.removeView(bubble)
            } catch (_: Exception) {
            }
        }
        bubbleView = null
    }

    private fun removeOverlayViews() {
        webHostView?.let { host ->
            WebViewHolder.detachAllFrom(host)
            try {
                if (host.isAttachedToWindow) windowManager.removeView(host)
            } catch (_: Exception) {
            }
        }
        removeBubbleOnly()
        webHostView = null
    }

    private fun syncWakeLock() {
        val enabled = WebViewHolder.getEcoSettings(applicationContext).wakeLockEnabled
        if (enabled) {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "LumiMulti::WebViewWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(4 * 60 * 60 * 1000L) // จำกัดสูงสุด 4 ชั่วโมงต่อรอบเพื่อถนอมแบต
            }
        } else {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) {
            WebViewHolder.trimMemoryCaches(
                includeActive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            )
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    override fun onTaskRemoved(rootIntent: Intent?) {
        keepWebViewAliveOnStop = false
        if (WebViewHolder.isProcessIsolationMode()) {
            SlotBroadcast.send(applicationContext, SlotBroadcast.CMD_CLOSE_ALL)
        }
        removeOverlayViews()
        WebViewHolder.destroyAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
        removeOverlayViews()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        if (!keepWebViewAliveOnStop) {
            WebViewHolder.destroyAll()
        }
    }
}
