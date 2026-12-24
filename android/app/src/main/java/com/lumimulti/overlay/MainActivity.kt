package com.lumimulti.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "lumimulti_ui_prefs"
        private const val KEY_BUBBLE_X = "menu_bubble_x"
        private const val KEY_BUBBLE_Y = "menu_bubble_y"
    }

    private lateinit var webContainer: FrameLayout
    private lateinit var backgroundCurtain: View
    private lateinit var floatingMenuButton: FrameLayout
    private lateinit var menuBadge: TextView
    private lateinit var menuScrim: View
    private lateinit var menuPanel: LinearLayout
    private lateinit var appVersionText: TextView
    private lateinit var ramHintText: TextView
    private lateinit var updateBannerBtn: TextView
    private lateinit var updateDotView: View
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
    private var pendingInstallApk: File? = null

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(this)) {
            moveAllSessionsToFloatingService()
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
        setContentView(R.layout.activity_main)
        setupSystemBarSafeInsets()
        enableImmersiveFullscreen()

        webContainer = findViewById(R.id.web_container)
        floatingMenuButton = findViewById(R.id.btn_floating_menu)
        menuBadge = findViewById(R.id.txt_instance_badge)
        menuScrim = findViewById(R.id.menu_scrim)
        menuPanel = findViewById(R.id.menu_panel)
        appVersionText = findViewById(R.id.txt_app_version)
        ramHintText = findViewById(R.id.txt_ram_hint)
        updateBannerBtn = findViewById(R.id.btn_update_banner)
        updateDotView = findViewById(R.id.view_update_dot)
        instancesListContainer = findViewById(R.id.instances_list_container)
        appVersionText.text = "v${AppUpdater.getCurrentVersionName()}"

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
            attachAllAwakeGeckoViewsAndBringActiveToFront()
            renderInstancesList()
            updateBadgeAndHeader()

            if (awakeBefore + 1 > rec.maxRecommended) {
                Toast.makeText(
                    this,
                    "เพิ่ม ${created.name} แล้ว · เกินคำแนะนำ (${rec.maxRecommended} จอสำหรับ RAM ${rec.totalRamGb}GB)",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(
                    this,
                    "เพิ่ม ${created.name} แล้ว (แยกเซสชัน Google Login 100%)",
                    Toast.LENGTH_SHORT
                ).show()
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

        updateBannerBtn.setOnClickListener {
            handleUpdateBannerClick()
        }
    }

    private fun checkForAppUpdateOnMenuOpen() {
        AppUpdater.checkLatestRelease(force = false) { release, _ ->
            if (isFinishing || isDestroyed) return@checkLatestRelease
            renderUpdateBanner(release)
        }
    }

    private fun renderUpdateBanner(release: AppReleaseInfo? = AppUpdater.latestAvailableRelease) {
        if (release == null) {
            updateBannerBtn.visibility = View.GONE
            updateDotView.visibility = View.GONE
            return
        }
        updateDotView.visibility = View.VISIBLE
        updateBannerBtn.visibility = View.VISIBLE
        if (!AppUpdater.isDownloading) {
            updateBannerBtn.isEnabled = true
            updateBannerBtn.text = "มีเวอร์ชันใหม่ v${release.versionName} · แตะเพื่ออัปเดต"
        }
    }

    private fun handleUpdateBannerClick() {
        if (AppUpdater.isDownloading) return
        val release = AppUpdater.latestAvailableRelease ?: return

        val ready = pendingInstallApk
        if (ready != null && ready.exists() && ready.name.contains(release.versionName)) {
            startApkInstallFlow(ready)
            return
        }

        updateBannerBtn.isEnabled = false
        updateBannerBtn.text = "กำลังดาวน์โหลด v${release.versionName}... 0%"
        AppUpdater.downloadAndPrepareApk(
            context = applicationContext,
            release = release,
            onProgress = { pct ->
                if (!isFinishing && !isDestroyed) {
                    updateBannerBtn.text = "กำลังดาวน์โหลด v${release.versionName}... $pct%"
                }
            },
            onSuccess = { apkFile ->
                if (isFinishing || isDestroyed) return@downloadAndPrepareApk
                pendingInstallApk = apkFile
                updateBannerBtn.isEnabled = true
                updateBannerBtn.text = "ดาวน์โหลดเสร็จแล้ว · แตะเพื่อติดตั้ง v${release.versionName}"
                startApkInstallFlow(apkFile)
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@downloadAndPrepareApk
                updateBannerBtn.isEnabled = true
                updateBannerBtn.text = "มีเวอร์ชันใหม่ v${release.versionName} · ลองใหม่อีกครั้ง"
                Toast.makeText(this, "อัปเดตไม่สำเร็จ: $err", Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun startApkInstallFlow(apkFile: File) {
        if (!AppUpdater.canInstallPackages(this)) {
            Toast.makeText(
                this,
                "กรุณาอนุญาตให้ LumiMulti ติดตั้งแอปจากแหล่งนี้เพื่ออัปเดต",
                Toast.LENGTH_LONG
            ).show()
            try {
                startActivity(AppUpdater.createUnknownSourcesIntent(this))
            } catch (_: Exception) {
            }
            return
        }
        val launched = AppUpdater.launchInstaller(this, apkFile)
        if (launched) {
            pendingInstallApk = null
        } else {
            Toast.makeText(this, "เปิดหน้าติดตั้งไม่สำเร็จ กรุณาลองอีกครั้ง", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showRenameAccountDialog(meta: WebInstanceMeta) {
        val input = EditText(this).apply {
            setText(meta.name)
            hint = "ชื่อบัญชี"
            setSelection(text.length)
            setSingleLine(true)
        }
        val container = FrameLayout(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle("แก้ไขชื่อบัญชี")
            .setView(container)
            .setPositiveButton("บันทึก") { _, _ ->
                val nextName = input.text.toString().trim()
                if (nextName.isNotEmpty()) {
                    WebViewHolder.renameInstance(applicationContext, meta.id, nextName)
                    renderInstancesList()
                    updateBadgeAndHeader()
                    Toast.makeText(this, "เปลี่ยนชื่อเป็น \"$nextName\" แล้ว", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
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
            .setTitle("Log การทำงาน (LumiMulti GeckoView)")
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
                    meta.isSleeping -> "${meta.name} (พัก RAM)"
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
                    if (meta.isSleeping) {
                        WebViewHolder.setActiveInstance(applicationContext, meta.id)
                        attachAllAwakeGeckoViewsAndBringActiveToFront()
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

            val editBtn = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                setImageResource(R.drawable.ic_pencil)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(7), dp(7), dp(7), dp(7))
                contentDescription = "แก้ไขชื่อ ${meta.name}"
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    showRenameAccountDialog(meta)
                }
            }
            row.addView(editBtn)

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
                        WebViewHolder.removeInstance(applicationContext, meta.id)
                        attachAllAwakeGeckoViewsAndBringActiveToFront()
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
        val awakeCount = WebViewHolder.getAwakeInstanceCount(applicationContext)
        val rec = WebViewHolder.getRamRecommendation(applicationContext)

        menuBadge.text = awakeCount.toString()
        appVersionText.text = "v${AppUpdater.getCurrentVersionName()}"
        ramHintText.text = if (awakeCount > rec.maxRecommended) {
            "⚠ RAM ${rec.totalRamGb}GB · แนะนำไม่เกิน ${rec.maxRecommended} จอ (เกินอาจกระตุก)"
        } else {
            "RAM ${rec.totalRamGb}GB · แนะนำ ${rec.minRecommended}–${rec.maxRecommended} จอ"
        }
        ramHintText.setTextColor(
            if (awakeCount > rec.maxRecommended) Color.parseColor("#FDE68A")
            else Color.parseColor("#94A3B8")
        )
        renderUpdateBanner()
    }

    private fun toggleMenu() {
        if (isMenuOpen) closeMenu() else openMenu()
    }

    private fun openMenu() {
        isMenuOpen = true
        renderInstancesList()
        renderEcoControls()
        updateBadgeAndHeader()
        checkForAppUpdateOnMenuOpen()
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

    override fun onResume() {
        super.onResume()
        movingToService = false
        closeMenu()
        enableImmersiveFullscreen()

        if (FloatingBubbleService.isRunning) {
            stopService(Intent(this, FloatingBubbleService::class.java))
        }

        attachAllAwakeGeckoViewsAndBringActiveToFront()
        updateBadgeAndHeader()

        val ready = pendingInstallApk
        if (ready != null && ready.exists() && AppUpdater.canInstallPackages(this)) {
            startApkInstallFlow(ready)
        }
    }

    private fun attachAllAwakeGeckoViewsAndBringActiveToFront() {
        val pairs = WebViewHolder.getAllAwakeWebViews(applicationContext)
        WebViewHolder.bindAllContexts(this)

        val fullParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        var reattachedAny = false
        if (backgroundCurtain.parent !== webContainer) {
            (backgroundCurtain.parent as? ViewGroup)?.removeView(backgroundCurtain)
            webContainer.addView(backgroundCurtain, fullParams)
        }
        backgroundCurtain.translationZ = 4f

        for ((_, geckoView) in pairs) {
            if (geckoView.parent !== webContainer) {
                WebViewHolder.detachFromParent(geckoView)
                webContainer.addView(geckoView, fullParams)
                reattachedAny = true
            }
            geckoView.visibility = View.VISIBLE
            geckoView.alpha = 1f
        }

        webContainer.visibility = View.VISIBLE
        bringActiveInstanceToFront(forceRebind = reattachedAny)
    }

    private fun bringActiveInstanceToFront(forceRebind: Boolean = true) {
        val activeId = WebViewHolder.activeInstanceId
        val pairs = WebViewHolder.getAllAwakeWebViews(applicationContext)

        // ใช้ translationZ แทน bringToFront() เพื่อไม่ให้ TextureView ถูก detach/reorder จนภาพค้าง
        backgroundCurtain.translationZ = 4f

        for ((meta, geckoView) in pairs) {
            geckoView.visibility = View.VISIBLE
            geckoView.alpha = 1f
            if (meta.id == activeId) {
                geckoView.translationZ = 10f
                geckoView.isEnabled = true
                geckoView.isFocusable = true
                geckoView.isFocusableInTouchMode = true
                geckoView.requestFocus()
                WebViewHolder.refreshSurface(meta.id, forceRebind = forceRebind)
            } else {
                geckoView.translationZ = 0f
                geckoView.isEnabled = false
                geckoView.isFocusable = false
                geckoView.isFocusableInTouchMode = false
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
        moveAllSessionsToFloatingService()
    }

    private fun moveAllSessionsToFloatingService() {
        movingToService = true
        WebViewHolder.detachAllFrom(webContainer)
        WebViewHolder.bindAllContexts(applicationContext)
        WebViewHolder.applyEcoState(allInBackground = true)

        val serviceIntent = Intent(this, FloatingBubbleService::class.java).apply {
            action = FloatingBubbleService.ACTION_START_BUBBLE
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        moveTaskToBack(true)
    }

    override fun onPause() {
        super.onPause()
        WebViewHolder.flushAllSessionStates(applicationContext)
        if (movingToService) {
            WebViewHolder.keepAllRunning()
        }
    }

    override fun onStop() {
        super.onStop()
        WebViewHolder.flushAllSessionStates(applicationContext)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveFullscreen()
        }
    }

    private fun setupSystemBarSafeInsets() {
        val contentRoot = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(contentRoot) { view, insets ->
            // ถ้าเครื่อง/Emulator ยอมซ่อน Status Bar จะได้ top = 0 (เต็มจอ 100%)
            // ถ้า Emulator บังคับแสดง Status Bar ไว้ จะดันจอเกมลงมาพอดีไม่ให้บัง UI
            val statusTop = if (insets.isVisible(WindowInsetsCompat.Type.statusBars())) {
                insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            } else {
                0
            }
            val cutoutTop = insets.getInsets(WindowInsetsCompat.Type.displayCutout()).top
            val safeTop = maxOf(statusTop, cutoutTop)
            view.setPadding(0, safeTop, 0, 0)
            insets
        }
    }

    @Suppress("DEPRECATION")
    private fun enableImmersiveFullscreen() {
        // ใช้ fitsSystemWindows = false คู่กับ FLAG_FULLSCREEN + safeTop fallback กัน Emulator บางตัวบังคับแสดง Status Bar
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        ViewCompat.requestApplyInsets(window.decorView)
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
