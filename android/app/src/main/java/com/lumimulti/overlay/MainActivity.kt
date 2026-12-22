package com.lumimulti.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.abs

open class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "lumimulti_ui_prefs"
        private const val KEY_BUBBLE_X = "menu_bubble_x"
        private const val KEY_BUBBLE_Y = "menu_bubble_y"
        private const val KEY_HIDE_WEBVIEW_WARN = "hide_webview_outdated_warn"
    }

    private lateinit var webContainer: FrameLayout
    private lateinit var backgroundCurtain: View
    private lateinit var floatingMenuButton: FrameLayout
    private lateinit var menuBadge: TextView
    private lateinit var menuScrim: View
    private lateinit var menuPanel: LinearLayout
    private lateinit var menuHeaderSubtitle: TextView
    private lateinit var ramHintText: TextView
    private lateinit var webViewVersionText: TextView
    private lateinit var instancesListContainer: LinearLayout

    private lateinit var btnFpsFull: TextView
    private lateinit var btnFps20: TextView
    private lateinit var btnFps5: TextView
    private lateinit var btnFps1: TextView
    private lateinit var btnToggleHalfRes: TextView
    private lateinit var btnToggleMuteBg: TextView
    private lateinit var btnToggleWakeLock: TextView

    private var isMenuOpen = false
    private var movingToService = false
    private var warnedNoMultiProfile = false
    private var checkedWebViewWarning = false
    private var currentSlotNum = 1

    private val slotCommandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != SlotBroadcast.ACTION_SLOT_COMMAND) return
            val cmd = intent.getStringExtra(SlotBroadcast.EXTRA_CMD) ?: return
            val targetSlot = intent.getIntExtra(SlotBroadcast.EXTRA_TARGET_SLOT, -1)

            when (cmd) {
                SlotBroadcast.CMD_UPDATE_ECO -> {
                    WebViewHolder.refreshEcoFromStore(
                        applicationContext,
                        allInBackground = !hasWindowFocus()
                    )
                    if (isMenuOpen) renderEcoControls()
                }
                SlotBroadcast.CMD_SLEEP -> {
                    if (targetSlot == currentSlotNum) {
                        WebViewHolder.destroyAll()
                        stopMyKeepAliveService()
                        finish()
                    }
                }
                SlotBroadcast.CMD_CLOSE -> {
                    if (targetSlot == currentSlotNum) {
                        WebViewHolder.destroyAll()
                        stopMyKeepAliveService()
                        ProcessSlotHelper.wipeSlotWebViewData(applicationContext, currentSlotNum)
                        finish()
                        if (currentSlotNum >= 2) {
                            window.decorView.postDelayed({
                                android.os.Process.killProcess(android.os.Process.myPid())
                            }, 120L)
                        }
                    }
                }
                SlotBroadcast.CMD_CLOSE_ALL -> {
                    WebViewHolder.destroyAll()
                    stopMyKeepAliveService()
                    finish()
                }
            }
        }
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(this)) {
            moveAllWebViewsToFloatingService()
        } else {
            Toast.makeText(
                this,
                "กรุณาอนุญาตสิทธิ์แสดงทับแอปอื่นเพื่อใช้ Floating Bubble",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* อนุญาตแล้วจะเห็นแถบแจ้งเตือน Foreground Service */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentSlotNum = ProcessSlotHelper.currentSlot(applicationContext)
        ContextCompat.registerReceiver(
            this,
            slotCommandReceiver,
            IntentFilter(SlotBroadcast.ACTION_SLOT_COMMAND),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        enableImmersiveFullscreen()
        setContentView(R.layout.activity_main)

        webContainer = findViewById(R.id.web_container)
        floatingMenuButton = findViewById(R.id.btn_floating_menu)
        menuBadge = findViewById(R.id.txt_instance_badge)
        menuScrim = findViewById(R.id.menu_scrim)
        menuPanel = findViewById(R.id.menu_panel)
        menuHeaderSubtitle = findViewById(R.id.txt_menu_subtitle)
        ramHintText = findViewById(R.id.txt_ram_hint)
        webViewVersionText = findViewById(R.id.txt_webview_version)
        instancesListContainer = findViewById(R.id.instances_list_container)

        btnFpsFull = findViewById(R.id.btn_fps_full)
        btnFps20 = findViewById(R.id.btn_fps_20)
        btnFps5 = findViewById(R.id.btn_fps_5)
        btnFps1 = findViewById(R.id.btn_fps_1)
        btnToggleHalfRes = findViewById(R.id.btn_toggle_half_res)
        btnToggleMuteBg = findViewById(R.id.btn_toggle_mute_bg)
        btnToggleWakeLock = findViewById(R.id.btn_toggle_wakelock)

        backgroundCurtain = View(this).apply {
            setBackgroundColor(Color.parseColor("#060911"))
            isClickable = true
            isFocusable = true
        }

        setupFloatingMenuButton()
        setupMenuActions()
        setupEcoControls()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    isMenuOpen -> closeMenu()
                    WebViewHolder.goBackIfPossible() -> Unit
                    else -> requestOverlayAndMinimize()
                }
            }
        })
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingMenuButton() {
        floatingMenuButton.post {
            restoreBubblePosition()
        }

        var initialX = 0f
        var initialY = 0f
        var touchX = 0f
        var touchY = 0f
        var moved = false

        floatingMenuButton.setOnTouchListener { view, event ->
            val parent = view.parent as? View ?: return@setOnTouchListener false
            val maxX = (parent.width - view.width - dp(8)).coerceAtLeast(0).toFloat()
            val maxY = (parent.height - view.height - dp(8)).coerceAtLeast(0).toFloat()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = view.x
                    initialY = view.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                        if (isMenuOpen) closeMenu()
                    }
                    view.x = (initialX + dx).coerceIn(dp(8).toFloat(), maxX)
                    view.y = (initialY + dy).coerceIn(dp(8).toFloat(), maxY)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        toggleMenu()
                    } else {
                        snapBubbleToEdge(view, parent.width, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        snapBubbleToEdge(view, parent.width, maxY)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun setupMenuActions() {
        menuScrim.setOnClickListener { closeMenu() }

        findViewById<TextView>(R.id.btn_action_add_instance).setOnClickListener {
            val rec = WebViewHolder.getRamRecommendation(applicationContext)
            val awakeBefore = WebViewHolder.getAwakeInstanceCount(applicationContext)
            val created = WebViewHolder.createInstance(applicationContext)
            if (created == null) {
                Toast.makeText(
                    this,
                    "โหมดแยกโปรเซสเปิดได้สูงสุด ${ProcessSlotHelper.MAX_PROCESS_SLOTS} บัญชีพร้อมกัน",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }

            if (WebViewHolder.isProcessIsolationMode()) {
                val targetSlot = SlotRoutes.slotFromInstanceId(created.id)
                Toast.makeText(
                    this,
                    "เพิ่ม ${created.name} แล้ว (แยกข้อมูลโปรเซสอิสระ 100%)",
                    Toast.LENGTH_SHORT
                ).show()
                closeMenu()
                switchToSlotProcessIfNeeded(targetSlot)
                return@setOnClickListener
            }

            attachAllAwakeWebViewsAndBringActiveToFront()
            renderInstancesList()
            updateBadgeAndHeader()

            when {
                !WebViewHolder.isMultiProfileSupported() && !warnedNoMultiProfile -> {
                    warnedNoMultiProfile = true
                    Toast.makeText(
                        this,
                        "Android 8 + WebView รุ่นเก่า: กรุณาอัปเดต Android System WebView เพื่อแยกบัญชี",
                        Toast.LENGTH_LONG
                    ).show()
                }
                awakeBefore + 1 > rec.maxRecommended -> {
                    Toast.makeText(
                        this,
                        "เพิ่ม ${created.name} แล้ว · เกินคำแนะนำ (${rec.maxRecommended} จอสำหรับ RAM ${rec.totalRamGb}GB)",
                        Toast.LENGTH_LONG
                    ).show()
                }
                else -> {
                    Toast.makeText(
                        this,
                        "เพิ่ม ${created.name} แล้ว (${WebViewHolder.getIsolationModeLabel()})",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        findViewById<TextView>(R.id.btn_action_minimize).setOnClickListener {
            closeMenu()
            requestOverlayAndMinimize()
        }

        findViewById<TextView>(R.id.btn_action_refresh).setOnClickListener {
            closeMenu()
            WebViewHolder.reloadActive()
            Toast.makeText(this, "กำลังรีเฟรชบัญชีนี้...", Toast.LENGTH_SHORT).show()
        }

        findViewById<TextView>(R.id.btn_action_hard_reset).setOnClickListener {
            closeMenu()
            val active = WebViewHolder.getActiveMeta(applicationContext)
            WebViewHolder.clearCacheAndHardResetActive(applicationContext)
            Toast.makeText(
                this,
                "ล้างแคชและคุกกี้เฉพาะ ${active.name} แล้ว",
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<TextView>(R.id.btn_action_view_logs).setOnClickListener {
            closeMenu()
            showDiagnosticLogDialog()
        }

        findViewById<TextView>(R.id.btn_action_update_webview).setOnClickListener {
            closeMenu()
            showWebViewUpdateDialog(allowSilence = false)
        }

        webViewVersionText.setOnClickListener {
            closeMenu()
            showWebViewUpdateDialog(allowSilence = false)
        }
    }

    private fun openPlayStorePackage(packageName: String) {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            )
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
                    ).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                )
            } catch (_: Exception) {
                Toast.makeText(this, "ไม่พบแอป Play Store หรือเบราว์เซอร์ในเครื่อง", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openSystemWebViewSettings() {
        try {
            startActivity(Intent("android.settings.WEBVIEW_SETTINGS"))
        } catch (_: Exception) {
            openPlayStorePackage("com.android.chrome")
        }
    }

    private fun showWebViewUpdateDialog(allowSilence: Boolean) {
        val info = WebViewHolder.getWebViewEngineInfo(applicationContext)
        val statusTitle = if (info.isOutdatedForModernGame) {
            "⚠ WebView ของเครื่องเก่าเกินไป (Chrome ${info.chromeMajor})"
        } else {
            "สถานะ Android System WebView"
        }
        val msg = buildString {
            append("เอนจินปัจจุบัน: ${info.versionName}\n")
            append("แพ็กเกจ: ${info.packageName}\n\n")
            if (info.isOutdatedForModernGame) {
                append("อาการที่เกิดจาก WebView ต่ำกว่า Chrome 112:\n")
                append("• UI ในเกมเพี้ยน / ช่องไอเทมยืดหรือซ้อนกัน\n")
                append("• แสงเอฟเฟกต์สกิลแดงกลมๆ แสดงผลผิดขนาดบังจอ\n\n")
                append("วิธีแก้ถาวร:\n")
                append("1) กดปุ่ม 'อัปเดต WebView' ด้านล่าง (ลิงก์ตรงไปยัง Android System WebView ตัวหลักของ Google ไม่ใช่ Dev/Canary)\n")
                append("2) หาก Play Store ไม่มีปุ่มอัปเดต ให้กด 'ตั้งค่า WebView' หรืออัปเดต Google Chrome แล้วเลือกใช้ในเมนูตั้งค่า WebView ระบบ\n")
                append("3) หากบนเครื่อง/Emulator มีเฉพาะ Dev สามารถติดตั้ง Android System WebView Dev ของ Google แล้วเลือกใช้งานได้เช่นกัน")
            } else {
                append("เวอร์ชันปัจจุบันรองรับ CSS, WebGL และเอฟเฟกต์เกมสมัยใหม่ได้ปกติแล้วครับ")
            }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(statusTitle)
            .setMessage(msg)
            .setPositiveButton("อัปเดต WebView") { _, _ ->
                openPlayStorePackage("com.google.android.webview")
            }
            .setNeutralButton("ตั้งค่า WebView") { _, _ ->
                openSystemWebViewSettings()
            }

        if (allowSilence) {
            builder.setNegativeButton("ไม่ต้องเตือนอีก") { _, _ ->
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_HIDE_WEBVIEW_WARN, true)
                    .apply()
            }
        } else {
            builder.setNegativeButton("ปิด", null)
        }
        builder.show()
    }

    private fun showDiagnosticLogDialog() {
        val logText = WebViewHolder.getDiagnosticLogText()
        val scroll = ScrollView(this).apply {
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val tv = TextView(this).apply {
            text = logText
            textSize = 11.5f
            setTextIsSelectable(true)
            setTextColor(Color.parseColor("#E2E8F0"))
            typeface = android.graphics.Typeface.MONOSPACE
        }
        scroll.addView(tv)

        AlertDialog.Builder(this)
            .setTitle("Log โหลดเกม (LumiMulti)")
            .setView(scroll)
            .setPositiveButton("คัดลอก") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LumiMulti Log", logText))
                Toast.makeText(this, "คัดลอก Log แล้ว", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("ล้าง Log") { _, _ ->
                WebViewHolder.clearDiagnosticLogs()
                Toast.makeText(this, "ล้าง Log แล้ว", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("ปิด", null)
            .show()
    }

    private fun setupEcoControls() {
        val applyNewSettings: (EcoSettings) -> Unit = { next ->
            WebViewHolder.updateEcoSettings(applicationContext, next)
            WebViewHolder.applyEcoState(allInBackground = false)
            if (WebViewHolder.isProcessIsolationMode()) {
                SlotBroadcast.send(applicationContext, SlotBroadcast.CMD_UPDATE_ECO)
            }
            renderEcoControls()
        }

        btnFpsFull.setOnClickListener {
            val s = WebViewHolder.getEcoSettings(applicationContext)
            applyNewSettings(s.copy(bgFps = 0))
            Toast.makeText(this, "จอเบื้องหลัง: Full FPS", Toast.LENGTH_SHORT).show()
        }
        btnFps20.setOnClickListener {
            val s = WebViewHolder.getEcoSettings(applicationContext)
            applyNewSettings(s.copy(bgFps = 20))
            Toast.makeText(this, "จอเบื้องหลัง: Balanced 20 FPS", Toast.LENGTH_SHORT).show()
        }
        btnFps5.setOnClickListener {
            val s = WebViewHolder.getEcoSettings(applicationContext)
            applyNewSettings(s.copy(bgFps = 5))
            Toast.makeText(this, "จอเบื้องหลัง: Eco 5 FPS", Toast.LENGTH_SHORT).show()
        }
        btnFps1.setOnClickListener {
            val s = WebViewHolder.getEcoSettings(applicationContext)
            applyNewSettings(s.copy(bgFps = 1))
            Toast.makeText(this, "จอเบื้องหลัง: Ultra Eco 1 FPS", Toast.LENGTH_SHORT).show()
        }

        btnToggleHalfRes.setOnClickListener {
            val s = WebViewHolder.getEcoSettings(applicationContext)
            applyNewSettings(s.copy(halfResBg = !s.halfResBg))
        }
        btnToggleMuteBg.setOnClickListener {
            val s = WebViewHolder.getEcoSettings(applicationContext)
            applyNewSettings(s.copy(muteBgAudio = !s.muteBgAudio))
        }
        btnToggleWakeLock.setOnClickListener {
            val s = WebViewHolder.getEcoSettings(applicationContext)
            applyNewSettings(s.copy(wakeLockEnabled = !s.wakeLockEnabled))
        }
    }

    private fun renderEcoControls() {
        val s = WebViewHolder.getEcoSettings(applicationContext)
        val fpsButtons = listOf(
            btnFpsFull to 0,
            btnFps20 to 20,
            btnFps5 to 5,
            btnFps1 to 1
        )
        for ((btn, value) in fpsButtons) {
            val selected = s.bgFps == value
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                if (selected) {
                    setColor(Color.parseColor("#2563EB"))
                    setStroke(dp(1), Color.parseColor("#93C5FD"))
                } else {
                    setColor(Color.parseColor("#CC1E293B"))
                    setStroke(dp(1), Color.parseColor("#33475569"))
                }
            }
            btn.setTextColor(if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
        }

        styleToggleButton(btnToggleHalfRes, "ลดขนาดจอเบื้องหลัง 0.5x", s.halfResBg)
        styleToggleButton(btnToggleMuteBg, "ปิดเสียงจอเบื้องหลังอัตโนมัติ", s.muteBgAudio)
        styleToggleButton(btnToggleWakeLock, "เปิด WakeLock กันหลับ", s.wakeLockEnabled)
    }

    private fun styleToggleButton(btn: TextView, label: String, active: Boolean) {
        btn.text = if (active) "$label: เปิด" else "$label: ปิด"
        btn.setTextColor(if (active) Color.parseColor("#BAE6FD") else Color.parseColor("#94A3B8"))
        btn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(9).toFloat()
            if (active) {
                setColor(Color.parseColor("#2238BDF8"))
                setStroke(dp(1), Color.parseColor("#6638BDF8"))
            } else {
                setColor(Color.parseColor("#990F172A"))
                setStroke(dp(1), Color.parseColor("#33475569"))
            }
        }
    }

    private fun renderInstancesList() {
        instancesListContainer.removeAllViews()
        val list = WebViewHolder.getInstances(applicationContext)
        val activeId = WebViewHolder.activeInstanceId
        val awakeCount = list.count { !it.isSleeping }
        val canDelete = list.size > 1

        list.forEachIndexed { index, meta ->
            val isActive = meta.id == activeId && !meta.isSleeping
            val canSleep = !meta.isSleeping && awakeCount > 1

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(42)
                ).apply {
                    if (index > 0) topMargin = dp(6)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    when {
                        meta.isSleeping -> {
                            setColor(Color.parseColor("#991E293B"))
                            setStroke(dp(1), Color.parseColor("#3394A3B8"))
                        }
                        isActive -> {
                            setColor(Color.parseColor("#2A3B82F6"))
                            setStroke(dp(1), Color.parseColor("#9960A5FA"))
                        }
                        else -> {
                            setColor(Color.parseColor("#CC111827"))
                            setStroke(dp(1), Color.parseColor("#33475569"))
                        }
                    }
                }
                setPadding(dp(10), 0, dp(4), 0)
            }

            val label = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                gravity = Gravity.CENTER_VERTICAL
                text = when {
                    meta.isSleeping -> "☾ ${meta.name} (พัก RAM)"
                    isActive -> "● ${meta.name} (กำลังดู)"
                    else -> meta.name
                }
                setTextColor(
                    when {
                        meta.isSleeping -> Color.parseColor("#94A3B8")
                        isActive -> Color.parseColor("#E0F2FE")
                        else -> Color.parseColor("#CBD5E1")
                    }
                )
                textSize = 12.5f
                if (isActive) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setOnClickListener {
                    val targetSlot = SlotRoutes.slotFromInstanceId(meta.id)
                    if (WebViewHolder.isProcessIsolationMode()) {
                        if (targetSlot != currentSlotNum || meta.isSleeping) {
                            WebViewHolder.setActiveInstance(applicationContext, meta.id)
                            closeMenu()
                            if (targetSlot != currentSlotNum) {
                                switchToSlotProcessIfNeeded(targetSlot)
                            } else {
                                attachAllAwakeWebViewsAndBringActiveToFront()
                                updateBadgeAndHeader()
                            }
                            Toast.makeText(
                                this@MainActivity,
                                if (meta.isSleeping) "ปลุก ${meta.name} แล้ว" else "สลับไปยัง ${meta.name}",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            closeMenu()
                        }
                        return@setOnClickListener
                    }

                    if (meta.isSleeping) {
                        WebViewHolder.setActiveInstance(applicationContext, meta.id)
                        attachAllAwakeWebViewsAndBringActiveToFront()
                        updateBadgeAndHeader()
                        Toast.makeText(
                            this@MainActivity,
                            "ปลุก ${meta.name} แล้ว (ยังจำเซสชันล็อกอินเดิม)",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (meta.id != WebViewHolder.activeInstanceId) {
                        WebViewHolder.setActiveInstance(applicationContext, meta.id)
                        bringActiveInstanceToFront()
                        updateBadgeAndHeader()
                        Toast.makeText(
                            this@MainActivity,
                            "สลับไปยัง ${meta.name}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    closeMenu()
                }
            }
            row.addView(label)

            if (canSleep) {
                val sleepBtn = TextView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                    gravity = Gravity.CENTER
                    text = "☾"
                    textSize = 13f
                    setTextColor(Color.parseColor("#FDE68A"))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        WebViewHolder.sleepInstance(applicationContext, meta.id)
                        if (WebViewHolder.isProcessIsolationMode()) {
                            val nextSlot = SlotRoutes.slotFromInstanceId(WebViewHolder.activeInstanceId)
                            if (SlotRoutes.slotFromInstanceId(meta.id) == currentSlotNum) {
                                closeMenu()
                                switchToSlotProcessIfNeeded(nextSlot, handoffCurrent = false)
                                finish()
                                return@setOnClickListener
                            }
                        }
                        attachAllAwakeWebViewsAndBringActiveToFront()
                        renderInstancesList()
                        updateBadgeAndHeader()
                        Toast.makeText(
                            this@MainActivity,
                            "พัก ${meta.name} แล้ว (คืน RAM โดยเก็บ Login ไว้)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                row.addView(sleepBtn)
            }

            if (canDelete) {
                val closeBtn = TextView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                    gravity = Gravity.CENTER
                    text = "×"
                    textSize = 16f
                    setTextColor(Color.parseColor("#FDA4AF"))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        val targetSlot = SlotRoutes.slotFromInstanceId(meta.id)
                        WebViewHolder.removeInstance(applicationContext, meta.id)
                        if (WebViewHolder.isProcessIsolationMode() && targetSlot == currentSlotNum) {
                            val nextSlot = SlotRoutes.slotFromInstanceId(WebViewHolder.activeInstanceId)
                            closeMenu()
                            switchToSlotProcessIfNeeded(nextSlot, handoffCurrent = false)
                            finish()
                            return@setOnClickListener
                        }
                        attachAllAwakeWebViewsAndBringActiveToFront()
                        renderInstancesList()
                        updateBadgeAndHeader()
                        Toast.makeText(
                            this@MainActivity,
                            "ปิด ${meta.name} แล้ว",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                row.addView(closeBtn)
            }

            instancesListContainer.addView(row)
        }
    }

    private fun updateBadgeAndHeader() {
        val totalCount = WebViewHolder.getInstanceCount(applicationContext)
        val awakeCount = WebViewHolder.getAwakeInstanceCount(applicationContext)
        val active = WebViewHolder.getActiveMeta(applicationContext)
        val rec = WebViewHolder.getRamRecommendation(applicationContext)

        menuBadge.text = awakeCount.toString()
        menuHeaderSubtitle.text = "${active.name} · เปิด $awakeCount/$totalCount · ${WebViewHolder.getIsolationModeLabel()}"
        ramHintText.text = if (awakeCount > rec.maxRecommended) {
            "⚠ RAM ${rec.totalRamGb}GB · แนะนำไม่เกิน ${rec.maxRecommended} จอ (เกินอาจกระตุก)"
        } else {
            "RAM ${rec.totalRamGb}GB · แนะนำ ${rec.minRecommended}–${rec.maxRecommended} จอ"
        }
        ramHintText.setTextColor(
            if (awakeCount > rec.maxRecommended) Color.parseColor("#FDE68A")
            else Color.parseColor("#94A3B8")
        )

        val info = WebViewHolder.getWebViewEngineInfo(applicationContext)
        if (info.isOutdatedForModernGame) {
            webViewVersionText.text = "⚠ WebView: Chrome ${info.chromeMajor} (เก่า · แตะเพื่ออัปเดต)"
            webViewVersionText.setTextColor(Color.parseColor("#FCD34D"))
        } else {
            val label = if (info.chromeMajor > 0) "Chrome ${info.chromeMajor}" else info.versionName
            webViewVersionText.text = "WebView: $label (ปกติ)"
            webViewVersionText.setTextColor(Color.parseColor("#7DD3FC"))
        }

        if (!checkedWebViewWarning && currentSlotNum == 1 && info.isOutdatedForModernGame) {
            checkedWebViewWarning = true
            val silenced = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_HIDE_WEBVIEW_WARN, false)
            if (!silenced) {
                webContainer.post {
                    if (!isFinishing && !isDestroyed) {
                        showWebViewUpdateDialog(allowSilence = true)
                    }
                }
            }
        }
    }

    private fun toggleMenu() {
        if (isMenuOpen) closeMenu() else openMenu()
    }

    private fun openMenu() {
        isMenuOpen = true
        renderInstancesList()
        renderEcoControls()
        updateBadgeAndHeader()
        menuScrim.visibility = View.VISIBLE
        menuPanel.visibility = View.VISIBLE
        menuPanel.post {
            positionMenuNearBubble()
        }
    }

    private fun closeMenu() {
        isMenuOpen = false
        menuScrim.visibility = View.GONE
        menuPanel.visibility = View.GONE
    }

    private fun positionMenuNearBubble() {
        val parent = floatingMenuButton.parent as? View ?: return
        val margin = dp(12).toFloat()
        val gap = dp(10).toFloat()
        val panelW = menuPanel.width.toFloat().takeIf { it > 0f } ?: dp(272).toFloat()
        val panelH = menuPanel.height.toFloat().takeIf { it > 0f } ?: dp(420).toFloat()

        val bubbleCenterX = floatingMenuButton.x + floatingMenuButton.width / 2f
        val showOnRight = bubbleCenterX < parent.width / 2f

        val targetX = if (showOnRight) {
            floatingMenuButton.x + floatingMenuButton.width + gap
        } else {
            floatingMenuButton.x - panelW - gap
        }
        val maxX = (parent.width - panelW - margin).coerceAtLeast(margin)
        val maxY = (parent.height - panelH - margin).coerceAtLeast(margin)

        menuPanel.x = targetX.coerceIn(margin, maxX)
        menuPanel.y = floatingMenuButton.y.coerceIn(margin, maxY)
    }

    private fun snapBubbleToEdge(view: View, parentWidth: Int, maxY: Float) {
        val margin = dp(12).toFloat()
        val targetX = if (view.x + view.width / 2f < parentWidth / 2f) {
            margin
        } else {
            (parentWidth - view.width - margin).coerceAtLeast(margin)
        }
        val clampedY = view.y.coerceIn(margin, maxY)
        view.y = clampedY

        ValueAnimator.ofFloat(view.x, targetX).apply {
            duration = 190
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                view.x = anim.animatedValue as Float
            }
            start()
        }
        saveBubblePosition(targetX, clampedY)
    }

    private fun restoreBubblePosition() {
        val parent = floatingMenuButton.parent as? View ?: return
        val margin = dp(12).toFloat()
        val maxX = (parent.width - floatingMenuButton.width - margin).coerceAtLeast(margin)
        val maxY = (parent.height - floatingMenuButton.height - margin).coerceAtLeast(margin)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedX = prefs.getFloat(KEY_BUBBLE_X, -1f)
        val savedY = prefs.getFloat(KEY_BUBBLE_Y, -1f)

        if (savedX >= 0f && savedY >= 0f) {
            floatingMenuButton.x = savedX.coerceIn(margin, maxX)
            floatingMenuButton.y = savedY.coerceIn(margin, maxY)
        } else {
            floatingMenuButton.x = maxX
            floatingMenuButton.y = (parent.height * 0.22f).coerceIn(dp(24).toFloat(), maxY)
        }
    }

    private fun saveBubblePosition(x: Float, y: Float) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_BUBBLE_X, x)
            .putFloat(KEY_BUBBLE_Y, y)
            .apply()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        movingToService = false
        closeMenu()
        enableImmersiveFullscreen()

        if (WebViewHolder.isProcessIsolationMode()) {
            // ถ้าผู้ใช้กดเข้าแอปจาก Launcher แต่ล่าสุดดูอยู่บัญชีอื่น ให้เด้งไปบัญชีล่าสุดทันที
            val activeSlot = SlotStateStore.getActiveSlot(applicationContext, WebViewHolder.TARGET_URL)
            if (currentSlotNum == 1 && activeSlot != 1 && intent?.getBooleanExtra("from_slot_switch", false) != true) {
                switchToSlotProcessIfNeeded(activeSlot, handoffCurrent = false)
                return
            }
            WebViewHolder.setActiveInstance(
                applicationContext,
                SlotRoutes.instanceIdForSlot(currentSlotNum)
            )
        }

        val returningFromBubble = FloatingBubbleService.isRunning ||
            intent?.getBooleanExtra("from_floating_bubble", false) == true
        val returningFromKeepAlive = SlotKeepAliveService.isRunningInCurrentProcess
        val returningFromService = returningFromBubble || returningFromKeepAlive

        if (returningFromKeepAlive) {
            stopMyKeepAliveService()
        }
        if (currentSlotNum == 1 && FloatingBubbleService.isRunning) {
            stopService(Intent(this, FloatingBubbleService::class.java))
        } else if (currentSlotNum != 1 && WebViewHolder.isProcessIsolationMode() &&
            intent?.getBooleanExtra("from_floating_bubble", false) == true
        ) {
            // ซ่อนเฉพาะไอคอน Bubble โดยคง Slot 1 ไว้ทำงานเบื้องหลังใน FloatingBubbleService
            val hideIntent = Intent(this, FloatingBubbleService::class.java).apply {
                action = FloatingBubbleService.ACTION_HIDE_BUBBLE_ONLY
            }
            try {
                startService(hideIntent)
            } catch (_: Exception) {
            }
        }
        intent?.removeExtra("from_floating_bubble")
        intent?.removeExtra("from_slot_switch")

        attachAllAwakeWebViewsAndBringActiveToFront()
        if (returningFromService) {
            webContainer.post {
                WebViewHolder.notifyActiveResize()
            }
        }
        updateBadgeAndHeader()
    }

    private fun stopMyKeepAliveService() {
        try {
            stopService(Intent(this, SlotRoutes.keepAliveServiceClassFor(currentSlotNum)))
        } catch (_: Exception) {
        }
    }

    private fun handoffCurrentSlotToKeepAliveService() {
        movingToService = true
        WebViewHolder.detachAllFrom(webContainer)
        WebViewHolder.bindAllContexts(applicationContext)
        WebViewHolder.applyEcoState(allInBackground = true)

        val keepAliveIntent = Intent(this, SlotRoutes.keepAliveServiceClassFor(currentSlotNum)).apply {
            action = SlotKeepAliveService.ACTION_HOLD_WEBVIEW
        }
        ContextCompat.startForegroundService(this, keepAliveIntent)
    }

    @Suppress("DEPRECATION")
    private fun switchToSlotProcessIfNeeded(targetSlot: Int, handoffCurrent: Boolean = true) {
        if (targetSlot == currentSlotNum) return
        if (handoffCurrent) {
            handoffCurrentSlotToKeepAliveService()
        }
        val targetIntent = Intent(this, SlotRoutes.activityClassFor(targetSlot)).apply {
            flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("from_slot_switch", true)
        }
        startActivity(targetIntent)
        overridePendingTransition(0, 0)
    }

    private fun attachAllAwakeWebViewsAndBringActiveToFront() {
        val pairs = WebViewHolder.getAllAwakeWebViews(applicationContext)
        WebViewHolder.bindAllContexts(this)

        val fullParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        if (backgroundCurtain.parent !== webContainer) {
            (backgroundCurtain.parent as? ViewGroup)?.removeView(backgroundCurtain)
            webContainer.addView(backgroundCurtain, fullParams)
        }

        for ((_, webView) in pairs) {
            if (webView.parent !== webContainer) {
                WebViewHolder.detachFromParent(webView)
                webContainer.addView(webView, fullParams)
            }
            webView.visibility = View.VISIBLE
            webView.alpha = 1f
        }

        webContainer.visibility = View.VISIBLE
        bringActiveInstanceToFront()
    }

    private fun bringActiveInstanceToFront() {
        val activeId = WebViewHolder.activeInstanceId
        val pairs = WebViewHolder.getAllAwakeWebViews(applicationContext)

        backgroundCurtain.bringToFront()

        for ((meta, webView) in pairs) {
            webView.visibility = View.VISIBLE
            webView.alpha = 1f
            if (meta.id == activeId) {
                webView.isEnabled = true
                webView.isFocusable = true
                webView.isFocusableInTouchMode = true
                webView.bringToFront()
                webView.requestFocus()
                WebViewHolder.refreshSurface(meta.id)
            } else {
                webView.isEnabled = false
                webView.isFocusable = false
                webView.isFocusableInTouchMode = false
            }
        }
        WebViewHolder.applyEcoState(allInBackground = false)
        WebViewHolder.keepAllRunning()
    }

    private fun requestOverlayAndMinimize() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
            return
        }
        moveAllWebViewsToFloatingService()
    }

    private fun moveAllWebViewsToFloatingService() {
        movingToService = true
        if (WebViewHolder.isProcessIsolationMode() && currentSlotNum != 1) {
            handoffCurrentSlotToKeepAliveService()
        } else {
            WebViewHolder.detachAllFrom(webContainer)
            WebViewHolder.bindAllContexts(applicationContext)
            WebViewHolder.applyEcoState(allInBackground = true)
        }

        val serviceIntent = Intent(this, FloatingBubbleService::class.java).apply {
            action = FloatingBubbleService.ACTION_START_BUBBLE
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        moveTaskToBack(true)
    }

    override fun onPause() {
        super.onPause()
        if (movingToService) {
            WebViewHolder.keepAllRunning()
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(slotCommandReceiver)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            WebViewHolder.trimMemoryCaches(
                includeActive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            )
        }
    }

    private fun enableImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
