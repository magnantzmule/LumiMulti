package com.lumimulti.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Foreground Service ประจำแต่ละโปรเซส (Slot 1..6)
 * ทำหน้าที่ถือ WebView ของ Slot ตัวเองไว้ใน Overlay Window ขนาด 0.5x แบบโปร่งใสขณะสลับไปดูบัญชีอื่น
 * เพื่อให้เกม, WebSocket และสคริปต์ของบัญชีนั้นทำงานต่อเนื่องเบื้องหลังโดยไม่ค้าง ไม่หลุด และไม่แย่งกัน
 */
open class SlotKeepAliveService : Service() {

    companion object {
        const val CHANNEL_ID = "lumimulti_slot_keepalive_channel"
        const val ACTION_HOLD_WEBVIEW = "com.lumimulti.overlay.ACTION_HOLD_SLOT"
        const val ACTION_UPDATE_ECO = "com.lumimulti.overlay.ACTION_UPDATE_SLOT_ECO"
        const val ACTION_RELEASE_AND_STOP = "com.lumimulti.overlay.ACTION_RELEASE_SLOT"
        const val ACTION_CLOSE_PROCESS = "com.lumimulti.overlay.ACTION_CLOSE_SLOT_PROCESS"

        @Volatile
        var isRunningInCurrentProcess: Boolean = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private var webHostView: FrameLayout? = null
    private var webHostParams: WindowManager.LayoutParams? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var isForegroundStarted = false
    private var keepAliveOnDestroy = true
    private var slotNum: Int = 1

    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != SlotBroadcast.ACTION_SLOT_COMMAND) return
            val cmd = intent.getStringExtra(SlotBroadcast.EXTRA_CMD) ?: return
            val targetSlot = intent.getIntExtra(SlotBroadcast.EXTRA_TARGET_SLOT, -1)

            when (cmd) {
                SlotBroadcast.CMD_UPDATE_ECO -> {
                    syncWakeLock()
                    updateHostSize()
                    WebViewHolder.refreshEcoFromStore(applicationContext, allInBackground = true)
                }
                SlotBroadcast.CMD_SLEEP -> {
                    if (targetSlot == slotNum) {
                        keepAliveOnDestroy = false
                        removeHostView()
                        WebViewHolder.destroyAll()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
                SlotBroadcast.CMD_CLOSE -> {
                    if (targetSlot == slotNum) {
                        keepAliveOnDestroy = false
                        removeHostView()
                        WebViewHolder.destroyAll()
                        ProcessSlotHelper.wipeSlotWebViewData(applicationContext, slotNum)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        if (slotNum >= 2) {
                            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                android.os.Process.killProcess(android.os.Process.myPid())
                            }, 150L)
                        }
                    }
                }
                SlotBroadcast.CMD_CLOSE_ALL -> {
                    keepAliveOnDestroy = false
                    removeHostView()
                    WebViewHolder.destroyAll()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunningInCurrentProcess = true
        slotNum = ProcessSlotHelper.currentSlot(applicationContext)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        ContextCompat.registerReceiver(
            this,
            commandReceiver,
            IntentFilter(SlotBroadcast.ACTION_SLOT_COMMAND),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RELEASE_AND_STOP -> {
                keepAliveOnDestroy = true
                removeHostView()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_CLOSE_PROCESS -> {
                keepAliveOnDestroy = false
                removeHostView()
                WebViewHolder.destroyAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_UPDATE_ECO -> {
                syncWakeLock()
                updateHostSize()
                WebViewHolder.refreshEcoFromStore(applicationContext, allInBackground = true)
            }
            else -> {
                keepAliveOnDestroy = true
                startAsForeground()
                syncWakeLock()
                attachCurrentSlotWebViewOffscreen()
                WebViewHolder.refreshEcoFromStore(applicationContext, allInBackground = true)
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        if (isForegroundStarted) return
        val notification = buildNotification()
        val notifId = 1100 + slotNum
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                notifId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(notifId, notification)
        }
        isForegroundStarted = true
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, SlotRoutes.activityClassFor(slotNum)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        val openPending = PendingIntent.getActivity(
            this,
            slotNum,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val eco = WebViewHolder.getEcoSettings(applicationContext)
        val fpsText = if (eco.bgFps > 0) "Eco ${eco.bgFps}fps" else "Full FPS"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LumiMulti · บัญชี $slotNum กำลังทำงานเบื้องหลัง")
            .setContentText("แยกเซสชันอิสระ · $fpsText · แตะเพื่อสลับมาดู")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setLargeIcon(BitmapFactory.decodeResource(resources, R.drawable.ic_bubble_logo))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .setGroup("lumimulti_slots")
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LumiMulti Background Slots",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "คงให้แต่ละบัญชีที่แยกโปรเซสทำงานเบื้องหลังต่อเนื่อง"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun computeOffscreenSize(): Pair<Int, Int> {
        val metrics = resources.displayMetrics
        val eco = WebViewHolder.getEcoSettings(applicationContext)
        return if (eco.halfResBg) {
            Pair(
                (metrics.widthPixels * 0.5f).toInt().coerceAtLeast(320),
                (metrics.heightPixels * 0.5f).toInt().coerceAtLeast(320)
            )
        } else {
            Pair(metrics.widthPixels, metrics.heightPixels)
        }
    }

    private fun updateHostSize() {
        val host = webHostView ?: return
        val params = webHostParams ?: return
        val (w, h) = computeOffscreenSize()
        params.width = w
        params.height = h
        try {
            if (host.isAttachedToWindow) {
                windowManager.updateViewLayout(host, params)
            }
        } catch (_: Exception) {
        }
    }

    private fun attachCurrentSlotWebViewOffscreen() {
        if (!Settings.canDrawOverlays(this)) {
            WebViewHolder.keepAllRunning()
            return
        }
        val view = WebViewHolder.getExistingWebViewForCurrentSlot(applicationContext) ?: return

        if (webHostView == null) {
            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val (w, h) = computeOffscreenSize()
            val params = WindowManager.LayoutParams(
                w,
                h,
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
            try {
                windowManager.addView(host, params)
                webHostView = host
                webHostParams = params
            } catch (_: Exception) {
                return
            }
        }

        val host = webHostView ?: return
        if (view.parent !== host) {
            WebViewHolder.detachFromParent(view)
            host.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        WebViewHolder.bindAllContexts(applicationContext)
        view.visibility = View.VISIBLE
        view.alpha = 1f
        WebViewHolder.keepAllRunning()
    }

    private fun removeHostView() {
        webHostView?.let { host ->
            WebViewHolder.detachAllFrom(host)
            try {
                if (host.isAttachedToWindow) windowManager.removeView(host)
            } catch (_: Exception) {
            }
        }
        webHostView = null
        webHostParams = null
    }

    private fun syncWakeLock() {
        val enabled = WebViewHolder.getEcoSettings(applicationContext).wakeLockEnabled
        if (enabled) {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "LumiMulti::Slot${slotNum}WakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(4 * 60 * 60 * 1000L)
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

    override fun onDestroy() {
        isRunningInCurrentProcess = false
        try {
            unregisterReceiver(commandReceiver)
        } catch (_: Exception) {
        }
        removeHostView()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        if (!keepAliveOnDestroy) {
            WebViewHolder.destroyAll()
        }
        super.onDestroy()
    }
}
