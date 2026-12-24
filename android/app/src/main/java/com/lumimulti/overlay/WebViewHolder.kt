package com.lumimulti.overlay

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.MutableContextWrapper
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

data class WebInstanceMeta(
    val id: String,
    val name: String,
    val contextId: String,
    val url: String,
    val isSleeping: Boolean = false
)

data class EcoSettings(
    val bgFps: Int = 5, // 0 = Full, 20 = Balanced, 5 = Eco, 1 = Ultra Eco
    val halfResBg: Boolean = true,
    val muteBgAudio: Boolean = true,
    val wakeLockEnabled: Boolean = true
)

data class RamRecommendation(
    val totalRamGb: Int,
    val minRecommended: Int,
    val maxRecommended: Int
)

private class SessionBundle(
    val meta: WebInstanceMeta,
    val wrapper: MutableContextWrapper,
    val view: GeckoView,
    val session: GeckoSession,
    var mediaSession: MediaSession? = null,
    var ecoPort: WebExtension.Port? = null,
    var currentUrl: String = meta.url,
    var canGoBack: Boolean = false,
    var latestSessionState: GeckoSession.SessionState? = null,
    var stateDirty: Boolean = false,
    var pendingStateSave: Runnable? = null,
    var pendingColdStartReload: Boolean = false,
    var pendingColdStartReloadTask: Runnable? = null
)

/**
 * ตัวจัดการหลายบัญชีด้วยเอนจิน Mozilla GeckoView 140 (Firefox Engine ในตัวแอป)
 * - ไม่พึ่ง Android System WebView ของเครื่อง/Emulator แก้ปัญหา UI เพี้ยนและสกิลสีแดงถาวร
 * - แยก Login Session / Google Login / Cookies / Storage / IndexedDB ขาดจากกัน 100%
 *   ด้วย contextId ใน GeckoRuntime ตัวเดียว (ประหยัด RAM และสลับบัญชีทันที)
 * - ใช้ BACKEND_TEXTURE_VIEW เพื่อให้ปุ่มลอย, เมนู, และ Z-order ทำงานลื่นโดยไม่บังหรือจอดำ
 */
object WebViewHolder {

    const val TARGET_URL = "https://lumivaraonline.com/"
    const val ENGINE_LABEL = "GeckoView 140 (Firefox)"
    private const val ECO_EXTENSION_ID = "lumimulti-eco@lumimulti.app"
    private const val ECO_EXTENSION_URI = "resource://android/assets/lumimulti_eco/"
    private const val ECO_NATIVE_APP = "lumimulti_eco"

    private const val PREFS_NAME = "lumimulti_gecko_prefs"
    private const val KEY_INSTANCES_JSON = "instances_json"
    private const val KEY_ACTIVE_ID = "active_instance_id"
    private const val KEY_COUNTER = "instance_counter"
    private const val KEY_ECO_BG_FPS = "eco_bg_fps"
    private const val KEY_ECO_HALF_RES = "eco_half_res"
    private const val KEY_ECO_MUTE_AUDIO = "eco_mute_audio"
    private const val KEY_ECO_WAKELOCK = "eco_wakelock"
    private const val MAX_LOG_LINES = 150
    private const val STATE_DIR_NAME = "lumi_session_states"
    private const val STATE_SAVE_DEBOUNCE_MS = 450L
    private const val COLD_START_RELOAD_DELAY_MS = 1200L

    private val instances = LinkedHashMap<String, WebInstanceMeta>()
    private val bundles = LinkedHashMap<String, SessionBundle>()
    private val diagnosticLogs = ArrayDeque<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateIoExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var runtime: GeckoRuntime? = null

    @Volatile
    private var ecoExtension: WebExtension? = null

    @Volatile
    private var ecoExtensionRequested = false

    @Volatile
    var activeInstanceId: String = "inst_1"
        private set

    @Volatile
    private var ecoSettings = EcoSettings()

    private var counter = 1
    private var prefsLoaded = false

    private fun log(tag: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(diagnosticLogs) {
            diagnosticLogs.addLast("[$ts][$tag] $message")
            while (diagnosticLogs.size > MAX_LOG_LINES) {
                diagnosticLogs.removeFirst()
            }
        }
    }

    fun getDiagnosticLogText(): String {
        synchronized(diagnosticLogs) {
            if (diagnosticLogs.isEmpty()) {
                return "ยังไม่มีบันทึกการทำงาน ($ENGINE_LABEL)"
            }
            return diagnosticLogs.joinToString("\n")
        }
    }

    fun clearDiagnosticLogs() {
        synchronized(diagnosticLogs) {
            diagnosticLogs.clear()
        }
    }

    fun getEngineLabel(): String = ENGINE_LABEL

    fun getRamRecommendation(context: Context): RamRecommendation {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val totalGb = ((info.totalMem / (1024.0 * 1024.0 * 1024.0)) + 0.5).toInt().coerceAtLeast(2)
        return when {
            totalGb <= 6 -> RamRecommendation(totalGb, 2, 3)
            totalGb <= 10 -> RamRecommendation(totalGb, 3, 5)
            else -> RamRecommendation(totalGb, 4, 6)
        }
    }

    fun getEcoSettings(context: Context): EcoSettings {
        ensureLoaded(context)
        return ecoSettings
    }

    fun updateEcoSettings(context: Context, settings: EcoSettings) {
        ensureLoaded(context)
        ecoSettings = settings
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_ECO_BG_FPS, settings.bgFps)
            .putBoolean(KEY_ECO_HALF_RES, settings.halfResBg)
            .putBoolean(KEY_ECO_MUTE_AUDIO, settings.muteBgAudio)
            .putBoolean(KEY_ECO_WAKELOCK, settings.wakeLockEnabled)
            .apply()
    }

    fun ensureLoaded(context: Context) {
        if (prefsLoaded) return
        prefsLoaded = true

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        counter = prefs.getInt(KEY_COUNTER, 1).coerceAtLeast(1)
        ecoSettings = EcoSettings(
            bgFps = prefs.getInt(KEY_ECO_BG_FPS, 5),
            halfResBg = prefs.getBoolean(KEY_ECO_HALF_RES, true),
            muteBgAudio = prefs.getBoolean(KEY_ECO_MUTE_AUDIO, true),
            wakeLockEnabled = prefs.getBoolean(KEY_ECO_WAKELOCK, true)
        )

        val raw = prefs.getString(KEY_INSTANCES_JSON, null)
        val loaded = ArrayList<Pair<Int, WebInstanceMeta>>()
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    val ctx = obj.optString("contextId").trim().ifEmpty { "lumi_$id" }
                    val url = obj.optString("url", TARGET_URL).ifBlank { TARGET_URL }
                    if (id.isNotEmpty() && name.isNotEmpty()) {
                        // เปิดทุกบัญชีที่เคยเพิ่มไว้อัตโนมัติทุกครั้งที่เปิดแอปใหม่/หลังอัปเดต
                        loaded.add(i to WebInstanceMeta(id, name, ctx, url, isSleeping = false))
                    }
                }
            } catch (_: Exception) {
                loaded.clear()
            }
        }

        // เรียงจากบัญชีที่เพิ่มก่อน (บน) ไปยังบัญชีที่เพิ่มถัดมา (ล่าง) เช่น บัญชี 1 -> บัญชี 2 -> บัญชี 3
        loaded
            .sortedWith(
                compareBy<Pair<Int, WebInstanceMeta>>(
                    { it.second.id.removePrefix("inst_").toIntOrNull() ?: Int.MAX_VALUE },
                    { it.first }
                )
            )
            .forEach { (_, meta) ->
                instances[meta.id] = meta
            }

        if (instances.isEmpty()) {
            val first = WebInstanceMeta(
                id = "inst_1",
                name = "บัญชี 1",
                contextId = "lumi_ctx_1",
                url = TARGET_URL,
                isSleeping = false
            )
            instances[first.id] = first
            counter = 1
        }

        val maxSavedNum = instances.keys
            .mapNotNull { it.removePrefix("inst_").toIntOrNull() }
            .maxOrNull() ?: 1
        if (counter < maxSavedNum) {
            counter = maxSavedNum
        }

        // เปิดแอปใหม่/หลังอัปเดตให้แสดงบัญชีแรกที่เพิ่มไว้ก่อน และโหลดบัญชีถัดไปเรียงตามลำดับเบื้องหลัง
        activeInstanceId = instances.keys.first()
        persist(context)
        log("Startup", "เปิดอัตโนมัติ ${instances.size} บัญชี: ${instances.values.joinToString(" -> ") { it.name }}")
    }

    private fun persist(context: Context) {
        val arr = JSONArray()
        for (meta in instances.values) {
            arr.put(
                JSONObject().apply {
                    put("id", meta.id)
                    put("name", meta.name)
                    put("contextId", meta.contextId)
                    put("url", meta.url)
                    put("isSleeping", meta.isSleeping)
                }
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_INSTANCES_JSON, arr.toString())
            .putString(KEY_ACTIVE_ID, activeInstanceId)
            .putInt(KEY_COUNTER, counter)
            .apply()
    }

    private fun isGameUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase(Locale.US)
        return lower.startsWith("https://lumivaraonline.com") ||
            lower.startsWith("http://lumivaraonline.com")
    }

    private fun getSessionStateFile(context: Context, contextId: String): File {
        val dir = File(context.applicationContext.filesDir, STATE_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val safeName = contextId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(dir, "$safeName.state")
    }

    private fun loadSavedSessionState(context: Context, contextId: String): GeckoSession.SessionState? {
        return try {
            val file = getSessionStateFile(context, contextId)
            if (!file.exists() || !file.isFile) return null
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank() || raw == "{}") return null
            GeckoSession.SessionState.fromString(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun writeSessionStateFile(context: Context, contextId: String, serialized: String) {
        if (serialized.isBlank() || serialized == "{}") return
        val appContext = context.applicationContext
        stateIoExecutor.execute {
            try {
                val target = getSessionStateFile(appContext, contextId)
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeText(serialized, Charsets.UTF_8)
                if (target.exists()) {
                    target.delete()
                }
                if (!tmp.renameTo(target)) {
                    target.writeText(serialized, Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun deleteSessionStateFile(context: Context, contextId: String) {
        val appContext = context.applicationContext
        stateIoExecutor.execute {
            try {
                val target = getSessionStateFile(appContext, contextId)
                if (target.exists()) target.delete()
                val tmp = File(target.parentFile, "${target.name}.tmp")
                if (tmp.exists()) tmp.delete()
            } catch (_: Exception) {
            }
        }
    }

    private fun scheduleSessionStateSave(context: Context, bundle: SessionBundle) {
        bundle.pendingStateSave?.let { mainHandler.removeCallbacks(it) }
        val appContext = context.applicationContext
        val task = Runnable {
            bundle.pendingStateSave = null
            flushBundleSessionState(appContext, bundle)
        }
        bundle.pendingStateSave = task
        mainHandler.postDelayed(task, STATE_SAVE_DEBOUNCE_MS)
    }

    private fun flushBundleSessionState(context: Context, bundle: SessionBundle) {
        bundle.pendingStateSave?.let {
            mainHandler.removeCallbacks(it)
            bundle.pendingStateSave = null
        }
        if (!bundle.stateDirty) return
        val state = bundle.latestSessionState ?: return
        if (bundle.currentUrl.startsWith("about:")) return
        val serialized = try {
            state.toString()
        } catch (_: Exception) {
            return
        }
        if (serialized.isBlank() || serialized == "{}") return
        bundle.stateDirty = false
        writeSessionStateFile(context, bundle.meta.contextId, serialized)
    }

    private fun cancelPendingColdStartReload(bundle: SessionBundle) {
        bundle.pendingColdStartReload = false
        bundle.pendingColdStartReloadTask?.let {
            mainHandler.removeCallbacks(it)
            bundle.pendingColdStartReloadTask = null
        }
    }

    fun flushAllSessionStates(context: Context) {
        val appContext = context.applicationContext
        for (bundle in bundles.values) {
            flushBundleSessionState(appContext, bundle)
        }
    }

    private fun getOrCreateRuntime(context: Context): GeckoRuntime {
        runtime?.let { return it }
        val appContext = context.applicationContext
        val settings = GeckoRuntimeSettings.Builder()
            .javaScriptEnabled(true)
            .consoleOutput(true)
            .automaticFontSizeAdjustment(false)
            .build()
        val created = GeckoRuntime.create(appContext, settings)
        runtime = created
        log("Runtime", "เปิดใช้ $ENGINE_LABEL สำเร็จ")
        ensureEcoExtensionInstalled(created)
        return created
    }

    private fun ensureEcoExtensionInstalled(rt: GeckoRuntime) {
        if (ecoExtensionRequested) return
        ecoExtensionRequested = true
        rt.webExtensionController
            .ensureBuiltIn(ECO_EXTENSION_URI, ECO_EXTENSION_ID)
            .accept(
                { ext ->
                    if (ext != null) {
                        ecoExtension = ext
                        log("Eco", "ติดตั้งส่วนเสริมลด FPS เบื้องหลังสำเร็จ")
                        for (bundle in bundles.values) {
                            attachEcoDelegate(bundle, ext)
                        }
                    }
                },
                { err ->
                    log("Eco", "โหลดส่วนเสริม Eco ไม่สำเร็จ: ${err?.message}")
                }
            )
    }

    private fun attachEcoDelegate(bundle: SessionBundle, ext: WebExtension) {
        bundle.session.webExtensionController.setMessageDelegate(
            ext,
            object : WebExtension.MessageDelegate {
                override fun onConnect(port: WebExtension.Port) {
                    bundle.ecoPort = port
                    port.setDelegate(object : WebExtension.PortDelegate {
                        override fun onDisconnect(disconnected: WebExtension.Port) {
                            if (bundle.ecoPort === disconnected) {
                                bundle.ecoPort = null
                            }
                        }
                    })
                    val isBg = bundle.meta.id != activeInstanceId || FloatingBubbleService.isRunning
                    sendEcoFpsToPort(bundle, isBg)
                }
            },
            ECO_NATIVE_APP
        )
    }

    private fun sendEcoFpsToPort(bundle: SessionBundle, isBackground: Boolean) {
        val port = bundle.ecoPort ?: return
        val fps = if (isBackground) ecoSettings.bgFps else 0
        try {
            port.postMessage(JSONObject().put("bgFps", fps))
        } catch (_: Exception) {
        }
    }

    fun getInstances(context: Context): List<WebInstanceMeta> {
        ensureLoaded(context)
        return instances.values.toList()
    }

    fun getActiveMeta(context: Context): WebInstanceMeta {
        ensureLoaded(context)
        return instances[activeInstanceId] ?: instances.values.first()
    }

    fun getInstanceCount(context: Context): Int {
        ensureLoaded(context)
        return instances.size
    }

    fun getAwakeInstanceCount(context: Context): Int {
        ensureLoaded(context)
        return instances.values.count { !it.isSleeping }
    }

    fun createInstance(context: Context, customUrl: String = TARGET_URL): WebInstanceMeta {
        ensureLoaded(context)
        counter += 1
        val num = counter
        val id = "inst_$num"
        val meta = WebInstanceMeta(
            id = id,
            name = "บัญชี $num",
            contextId = "lumi_ctx_$num",
            url = customUrl.ifBlank { TARGET_URL },
            isSleeping = false
        )
        instances[id] = meta
        activeInstanceId = id
        persist(context)
        getOrCreateBundle(context, id)
        return meta
    }

    fun setActiveInstance(context: Context, id: String): WebInstanceMeta? {
        ensureLoaded(context)
        val meta = instances[id] ?: return null
        val updated = if (meta.isSleeping) meta.copy(isSleeping = false) else meta
        instances[id] = updated
        activeInstanceId = id
        persist(context)
        getOrCreateBundle(context, id)
        return updated
    }

    fun renameInstance(context: Context, id: String, newName: String): Boolean {
        ensureLoaded(context)
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val meta = instances[id] ?: return false
        val updated = meta.copy(name = trimmed)
        instances[id] = updated
        persist(context)
        log(trimmed, "เปลี่ยนชื่อบัญชีจาก \"${meta.name}\" เป็น \"$trimmed\"")
        return true
    }

    fun sleepInstance(context: Context, id: String): Boolean {
        ensureLoaded(context)
        val meta = instances[id] ?: return false
        if (meta.isSleeping) return false
        val awakeOthers = instances.values.filter { it.id != id && !it.isSleeping }
        if (awakeOthers.isEmpty()) return false

        closeBundle(context, id, saveState = true)
        instances[id] = meta.copy(isSleeping = true)
        if (activeInstanceId == id) {
            activeInstanceId = awakeOthers.first().id
        }
        persist(context)
        log(meta.name, "พัก RAM แล้ว (เก็บเซสชัน ${meta.contextId} ไว้)")
        return true
    }

    fun removeInstance(context: Context, id: String): Boolean {
        ensureLoaded(context)
        if (instances.size <= 1) return false
        val meta = instances.remove(id) ?: return false

        closeBundle(context, id, saveState = false)
        deleteSessionStateFile(context, meta.contextId)
        // ล้างข้อมูล Cookies / Google Login / Storage เฉพาะบัญชีที่ลบออก
        try {
            runtime?.storageController?.clearDataForSessionContext(meta.contextId)
        } catch (_: Exception) {
        }

        if (activeInstanceId == id) {
            val nextAwake = instances.values.firstOrNull { !it.isSleeping }
            if (nextAwake != null) {
                activeInstanceId = nextAwake.id
            } else {
                val first = instances.values.first()
                instances[first.id] = first.copy(isSleeping = false)
                activeInstanceId = first.id
            }
        }
        persist(context)
        log(meta.name, "ปิดบัญชีและล้างข้อมูล ${meta.contextId} แล้ว")
        return true
    }

    private fun closeBundle(context: Context? = null, id: String, saveState: Boolean = true) {
        val bundle = bundles.remove(id) ?: return
        cancelPendingColdStartReload(bundle)
        if (saveState && context != null) {
            flushBundleSessionState(context, bundle)
        } else {
            bundle.pendingStateSave?.let {
                mainHandler.removeCallbacks(it)
                bundle.pendingStateSave = null
            }
        }
        bundle.ecoPort = null
        detachFromParent(bundle.view)
        try {
            bundle.view.releaseSession()
        } catch (_: Exception) {
        }
        try {
            bundle.session.stop()
            bundle.session.close()
        } catch (_: Exception) {
        }
    }

    private fun getOrCreateBundle(context: Context, id: String): SessionBundle {
        ensureLoaded(context)
        bundles[id]?.let { return it }

        val meta = instances[id] ?: getActiveMeta(context)
        val rt = getOrCreateRuntime(context)
        val appContext = context.applicationContext
        val wrapper = MutableContextWrapper(appContext)

        val sessionSettings = GeckoSessionSettings.Builder()
            .contextId(meta.contextId)
            .allowJavascript(true)
            .useTrackingProtection(false)
            .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .build()

        val session = GeckoSession(sessionSettings)
        val view = GeckoView(wrapper).apply {
            // ใช้ TextureView เพื่อซ้อน Floating Bubble, เมนู, และหลายจอใน FrameLayout ได้โดยไม่จอดำ
            setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
            setBackgroundColor(Color.parseColor("#060911"))
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val bundle = SessionBundle(
            meta = meta,
            wrapper = wrapper,
            view = view,
            session = session
        )

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                bundle.currentUrl = url
                log(meta.name, "เริ่มโหลด: $url")
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                log(
                    meta.name,
                    if (success) "โหลดหน้าเสร็จ: ${bundle.currentUrl}"
                    else "โหลดหน้าไม่สำเร็จ: ${bundle.currentUrl}"
                )
                flushBundleSessionState(appContext, bundle)
                val isBg = meta.id != activeInstanceId || FloatingBubbleService.isRunning
                applyEcoToBundle(bundle, isBackground = isBg)

                if (success && bundle.pendingColdStartReload) {
                    if (isGameUrl(bundle.currentUrl)) {
                        bundle.pendingColdStartReload = false
                        bundle.pendingColdStartReloadTask?.let { mainHandler.removeCallbacks(it) }
                        val reloadTask = Runnable {
                            bundle.pendingColdStartReloadTask = null
                            if (bundles[meta.id] === bundle &&
                                bundle.session.isOpen &&
                                isGameUrl(bundle.currentUrl)
                            ) {
                                log(meta.name, "รีเฟรชอัตโนมัติหลังเปิดแอปใหม่ 1 ครั้งเพื่อให้เกมเข้าเล่นต่อเอง")
                                try {
                                    bundle.session.reload()
                                } catch (_: Exception) {
                                }
                            }
                        }
                        bundle.pendingColdStartReloadTask = reloadTask
                        mainHandler.postDelayed(reloadTask, COLD_START_RELOAD_DELAY_MS)
                    } else if (!bundle.currentUrl.startsWith("about:")) {
                        // หากรอบแรกอยู่ที่หน้า Google OAuth / โดเมนอื่น ให้ยกเลิกรีเฟรชอัตโนมัติเพื่อไม่ขัดจังหวะล็อกอิน
                        cancelPendingColdStartReload(bundle)
                    }
                }
            }

            override fun onSessionStateChange(
                session: GeckoSession,
                sessionState: GeckoSession.SessionState
            ) {
                bundle.latestSessionState = sessionState
                bundle.stateDirty = true
                scheduleSessionStateSave(appContext, bundle)
            }
        }

        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                val uri = request.uri
                val lower = uri.lowercase(Locale.US)
                val allowedScheme = lower.startsWith("http://") ||
                    lower.startsWith("https://") ||
                    lower.startsWith("about:") ||
                    lower.startsWith("blob:") ||
                    lower.startsWith("data:")
                if (!allowedScheme) {
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                // บังคับ popup / target="_blank" (เช่น Google OAuth) ให้เปิดใน session แยกเดียวกัน
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW) {
                    session.loadUri(uri)
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }

            override fun onNewSession(
                session: GeckoSession,
                uri: String
            ): GeckoResult<GeckoSession>? {
                if (uri.startsWith("http://") || uri.startsWith("https://")) {
                    session.loadUri(uri)
                }
                return null
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                bundle.canGoBack = canGoBack
            }

            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError
            ): GeckoResult<String>? {
                log(meta.name, "ERR ${error.code}: ${error.category} ($uri)")
                return null
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCrash(session: GeckoSession) {
                log(meta.name, "เอนจินหยุดทำงาน (onCrash) — กำลังเปิดใหม่")
                try {
                    session.open(rt)
                    session.setActive(true)
                    val stateToRestore = bundle.latestSessionState ?: loadSavedSessionState(appContext, meta.contextId)
                    if (stateToRestore != null) {
                        session.restoreState(stateToRestore)
                    } else {
                        session.loadUri(bundle.currentUrl.ifBlank { meta.url })
                    }
                } catch (_: Exception) {
                }
            }

            override fun onKill(session: GeckoSession) {
                log(meta.name, "ระบบปิดแท็บเพราะ RAM เต็ม (onKill) — กำลังกู้คืน")
                try {
                    session.open(rt)
                    session.setActive(true)
                    val stateToRestore = bundle.latestSessionState ?: loadSavedSessionState(appContext, meta.contextId)
                    if (stateToRestore != null) {
                        session.restoreState(stateToRestore)
                    } else {
                        session.loadUri(bundle.currentUrl.ifBlank { meta.url })
                    }
                } catch (_: Exception) {
                }
            }
        }

        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int>? {
                return when (perm.permission) {
                    GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE ->
                        GeckoResult.fromValue(
                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                        )
                    else ->
                        GeckoResult.fromValue(
                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                        )
                }
            }
        }

        session.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
                bundle.mediaSession = mediaSession
                val isBg = meta.id != activeInstanceId || FloatingBubbleService.isRunning
                try {
                    mediaSession.muteAudio(isBg && ecoSettings.muteBgAudio)
                } catch (_: Exception) {
                }
            }

            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                if (bundle.mediaSession === mediaSession) {
                    bundle.mediaSession = null
                }
            }
        }

        session.promptDelegate = createPromptDelegate(bundle)

        ecoExtension?.let { attachEcoDelegate(bundle, it) }

        val savedState = loadSavedSessionState(appContext, meta.contextId)
        bundle.pendingColdStartReload = isGameUrl(meta.url)

        session.open(rt)
        session.setActive(true)
        view.setSession(session)

        if (savedState != null) {
            bundle.latestSessionState = savedState
            try {
                session.restoreState(savedState)
                log(meta.name, "กู้คืนสถานะแท็บล่าสุด (${meta.contextId})")
            } catch (err: Exception) {
                log(meta.name, "กู้คืนสถานะแท็บไม่สำเร็จ โหลดหน้าใหม่แทน: ${err.message}")
                session.loadUri(meta.url)
            }
        } else {
            session.loadUri(meta.url)
        }

        bundles[meta.id] = bundle
        log(meta.name, "สร้าง Session แยกอิสระ (${meta.contextId})")
        return bundle
    }

    fun getAllAwakeWebViews(context: Context): List<Pair<WebInstanceMeta, GeckoView>> {
        ensureLoaded(context)
        return instances.values
            .filter { !it.isSleeping }
            .map { meta -> meta to getOrCreateBundle(context, meta.id).view }
    }

    fun bindAllContexts(context: Context) {
        for (bundle in bundles.values) {
            bundle.wrapper.baseContext = context
        }
    }

    fun detachFromParent(view: View) {
        val parent = view.parent
        if (parent is ViewGroup) {
            parent.removeView(view)
        }
    }

    fun detachAllFrom(container: ViewGroup) {
        for (bundle in bundles.values) {
            if (bundle.view.parent === container) {
                container.removeView(bundle.view)
            }
        }
    }

    private fun applyEcoToBundle(bundle: SessionBundle, isBackground: Boolean) {
        // คง setActive(true) เสมอเพื่อให้เกมและ WebSocket ทำงานต่อเนื่องเบื้องหลัง
        try {
            bundle.session.setActive(true)
            bundle.session.setPriorityHint(
                if (isBackground) GeckoSession.PRIORITY_DEFAULT
                else GeckoSession.PRIORITY_HIGH
            )
            bundle.session.setFocused(!isBackground)
        } catch (_: Exception) {
        }

        try {
            bundle.mediaSession?.muteAudio(isBackground && ecoSettings.muteBgAudio)
        } catch (_: Exception) {
        }

        sendEcoFpsToPort(bundle, isBackground)
    }

    fun applyEcoState(allInBackground: Boolean) {
        val currentActive = activeInstanceId
        for ((id, bundle) in bundles) {
            val isBg = allInBackground || id != currentActive
            applyEcoToBundle(bundle, isBackground = isBg)
        }
    }

    fun keepAllRunning() {
        for ((id, bundle) in bundles) {
            bundle.view.visibility = View.VISIBLE
            bundle.view.alpha = 1f
            try {
                bundle.session.setActive(true)
            } catch (_: Exception) {
            }
            if (id == activeInstanceId && !FloatingBubbleService.isRunning) {
                bundle.view.requestFocus()
            }
        }
    }

    private fun resolveActivity(context: Context): Activity? {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) {
                return if (ctx.isFinishing || ctx.isDestroyed) null else ctx
            }
            ctx = ctx.baseContext
        }
        return null
    }

    private data class FlatChoiceRow(
        val label: String,
        val choice: GeckoSession.PromptDelegate.ChoicePrompt.Choice?,
        val selectable: Boolean,
        val selected: Boolean
    )

    private fun flattenChoices(
        choices: Array<GeckoSession.PromptDelegate.ChoicePrompt.Choice>,
        depth: Int = 0
    ): List<FlatChoiceRow> {
        val rows = ArrayList<FlatChoiceRow>()
        val indent = if (depth > 0) "    ".repeat(depth) else ""
        for (item in choices) {
            if (item.separator) {
                rows.add(FlatChoiceRow("──────────────", null, selectable = false, selected = false))
                continue
            }
            val subItems = item.items
            if (subItems != null && subItems.isNotEmpty()) {
                val groupLabel = item.label.orEmpty()
                if (groupLabel.isNotBlank()) {
                    rows.add(FlatChoiceRow("$indent$groupLabel", null, selectable = false, selected = false))
                }
                rows.addAll(flattenChoices(subItems, depth + 1))
            } else {
                val label = "$indent${item.label.orEmpty()}"
                rows.add(
                    FlatChoiceRow(
                        label = label,
                        choice = item,
                        selectable = !item.disabled,
                        selected = item.selected
                    )
                )
            }
        }
        return rows
    }

    private fun createPromptDelegate(bundle: SessionBundle): GeckoSession.PromptDelegate {
        return object : GeckoSession.PromptDelegate {
            override fun onChoicePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ChoicePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val activity = resolveActivity(bundle.wrapper)
                    ?: return GeckoResult.fromValue(prompt.dismiss())

                val rows = flattenChoices(prompt.choices)
                if (rows.isEmpty()) {
                    return GeckoResult.fromValue(prompt.dismiss())
                }

                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                var completed = false
                fun finish(action: () -> GeckoSession.PromptDelegate.PromptResponse) {
                    if (completed || prompt.isComplete) return
                    completed = true
                    try {
                        result.complete(action())
                    } catch (_: Exception) {
                    }
                }

                val title = prompt.title?.takeIf { it.isNotBlank() }

                try {
                    if (prompt.type == GeckoSession.PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
                        val selectableRows = rows.filter { it.choice != null }
                        val labels = selectableRows.map { it.label }.toTypedArray()
                        val checked = BooleanArray(selectableRows.size) { idx -> selectableRows[idx].selected }

                        AlertDialog.Builder(activity)
                            .setTitle(title)
                            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                                if (selectableRows[which].selectable) {
                                    checked[which] = isChecked
                                }
                            }
                            .setPositiveButton("ตกลง") { _, _ ->
                                val picked = selectableRows.indices
                                    .filter { checked[it] && selectableRows[it].choice != null }
                                    .mapNotNull { selectableRows[it].choice }
                                    .toTypedArray()
                                finish { prompt.confirm(picked) }
                            }
                            .setNegativeButton("ยกเลิก") { _, _ ->
                                finish { prompt.dismiss() }
                            }
                            .setOnCancelListener {
                                finish { prompt.dismiss() }
                            }
                            .show()
                    } else {
                        val displayLabels = rows.map { row ->
                            if (row.selected && row.selectable) "✓  ${row.label}" else row.label
                        }
                        val adapter = object : ArrayAdapter<String>(
                            activity,
                            android.R.layout.simple_list_item_1,
                            displayLabels
                        ) {
                            override fun areAllItemsEnabled(): Boolean = false

                            override fun isEnabled(position: Int): Boolean {
                                return rows[position].selectable
                            }

                            override fun getView(
                                position: Int,
                                convertView: View?,
                                parent: ViewGroup
                            ): View {
                                val v = super.getView(position, convertView, parent)
                                val row = rows[position]
                                if (v is TextView) {
                                    v.isEnabled = row.selectable
                                    v.alpha = when {
                                        row.choice == null -> 0.55f
                                        !row.selectable -> 0.45f
                                        else -> 1f
                                    }
                                    if (row.selected && row.selectable) {
                                        v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
                                    } else if (row.choice == null) {
                                        v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
                                    }
                                }
                                return v
                            }
                        }

                        AlertDialog.Builder(activity)
                            .setTitle(title)
                            .setAdapter(adapter) { dialog, which ->
                                val choice = rows.getOrNull(which)?.choice
                                if (choice != null && rows[which].selectable) {
                                    dialog.dismiss()
                                    finish { prompt.confirm(choice) }
                                }
                            }
                            .setNegativeButton("ปิด") { _, _ ->
                                finish { prompt.dismiss() }
                            }
                            .setOnCancelListener {
                                finish { prompt.dismiss() }
                            }
                            .show()
                    }
                } catch (err: Exception) {
                    log(bundle.meta.name, "เปิดเมนูตัวเลือกไม่สำเร็จ: ${err.message}")
                    finish { prompt.dismiss() }
                }

                return result
            }

            override fun onAlertPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AlertPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val activity = resolveActivity(bundle.wrapper)
                    ?: return GeckoResult.fromValue(prompt.dismiss())

                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                var completed = false
                fun finish() {
                    if (completed || prompt.isComplete) return
                    completed = true
                    try {
                        result.complete(prompt.dismiss())
                    } catch (_: Exception) {
                    }
                }

                try {
                    AlertDialog.Builder(activity)
                        .setTitle(prompt.title?.takeIf { it.isNotBlank() })
                        .setMessage(prompt.message.orEmpty())
                        .setPositiveButton("ตกลง") { _, _ -> finish() }
                        .setOnCancelListener { finish() }
                        .show()
                } catch (_: Exception) {
                    finish()
                }
                return result
            }

            override fun onButtonPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ButtonPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val activity = resolveActivity(bundle.wrapper)
                    ?: return GeckoResult.fromValue(prompt.dismiss())

                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                var completed = false
                fun finish(action: () -> GeckoSession.PromptDelegate.PromptResponse) {
                    if (completed || prompt.isComplete) return
                    completed = true
                    try {
                        result.complete(action())
                    } catch (_: Exception) {
                    }
                }

                try {
                    AlertDialog.Builder(activity)
                        .setTitle(prompt.title?.takeIf { it.isNotBlank() })
                        .setMessage(prompt.message.orEmpty())
                        .setPositiveButton("ตกลง") { _, _ ->
                            finish {
                                prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE)
                            }
                        }
                        .setNegativeButton("ยกเลิก") { _, _ ->
                            finish {
                                prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE)
                            }
                        }
                        .setOnCancelListener {
                            finish { prompt.dismiss() }
                        }
                        .show()
                } catch (_: Exception) {
                    finish { prompt.dismiss() }
                }
                return result
            }

            override fun onTextPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.TextPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val activity = resolveActivity(bundle.wrapper)
                    ?: return GeckoResult.fromValue(prompt.dismiss())

                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                var completed = false
                fun finish(action: () -> GeckoSession.PromptDelegate.PromptResponse) {
                    if (completed || prompt.isComplete) return
                    completed = true
                    try {
                        result.complete(action())
                    } catch (_: Exception) {
                    }
                }

                val input = EditText(activity).apply {
                    setText(prompt.defaultValue.orEmpty())
                    setSelection(text.length)
                }

                try {
                    AlertDialog.Builder(activity)
                        .setTitle(prompt.title?.takeIf { it.isNotBlank() })
                        .setMessage(prompt.message?.takeIf { it.isNotBlank() })
                        .setView(input)
                        .setPositiveButton("ตกลง") { _, _ ->
                            finish { prompt.confirm(input.text.toString()) }
                        }
                        .setNegativeButton("ยกเลิก") { _, _ ->
                            finish { prompt.dismiss() }
                        }
                        .setOnCancelListener {
                            finish { prompt.dismiss() }
                        }
                        .show()
                } catch (_: Exception) {
                    finish { prompt.dismiss() }
                }
                return result
            }
        }
    }

    /**
     * บังคับให้ GeckoView ผูก SurfaceTexture / GeckoDisplay ใหม่บน UI thread
     * แก้ปัญหาภาพค้างหลังสลับบัญชีหรือกลับมาจาก Floating Bubble โดยไม่รีโหลดหน้าเว็บ
     */
    fun rebindViewSurface(id: String) {
        val bundle = bundles[id] ?: return
        val doRebind = {
            if (bundle.view.isAttachedToWindow) {
                try {
                    if (bundle.view.session === bundle.session) {
                        bundle.view.releaseSession()
                    }
                    bundle.view.setSession(bundle.session)
                } catch (_: Exception) {
                }
            }
            try {
                bundle.session.setActive(true)
                bundle.session.setPriorityHint(GeckoSession.PRIORITY_HIGH)
                bundle.session.setFocused(true)
            } catch (_: Exception) {
            }
            bundle.view.visibility = View.VISIBLE
            bundle.view.alpha = 1f
            bundle.view.requestLayout()
            bundle.view.invalidate()
            bundle.view.postInvalidateOnAnimation()
            sendEcoFpsToPort(bundle, isBackground = false)
        }
        if (Thread.currentThread() == Looper.getMainLooper().thread) {
            doRebind()
        } else {
            bundle.view.post { doRebind() }
        }
    }

    fun refreshSurface(id: String, forceRebind: Boolean = false) {
        val bundle = bundles[id] ?: return
        bundle.view.visibility = View.VISIBLE
        bundle.view.alpha = 1f
        bundle.view.isEnabled = true
        bundle.view.isFocusable = true
        bundle.view.isFocusableInTouchMode = true
        applyEcoToBundle(bundle, isBackground = false)
        if (forceRebind) {
            bundle.view.post {
                rebindViewSurface(id)
            }
        } else {
            bundle.view.requestLayout()
            bundle.view.invalidate()
            bundle.view.postInvalidateOnAnimation()
        }
    }

    fun reloadActive() {
        val bundle = bundles[activeInstanceId] ?: return
        cancelPendingColdStartReload(bundle)
        bundle.session.reload()
    }

    fun clearCacheAndHardResetActive(context: Context) {
        ensureLoaded(context)
        val meta = instances[activeInstanceId] ?: return
        val bundle = bundles[meta.id] ?: return
        val rt = runtime ?: return

        cancelPendingColdStartReload(bundle)
        bundle.latestSessionState = null
        bundle.stateDirty = false
        bundle.pendingStateSave?.let {
            mainHandler.removeCallbacks(it)
            bundle.pendingStateSave = null
        }
        deleteSessionStateFile(context, meta.contextId)

        bundle.session.stop()
        try {
            rt.storageController.clearDataForSessionContext(meta.contextId)
            log(meta.name, "ล้างแคชและคุกกี้เฉพาะ ${meta.name} แล้ว")
        } catch (err: Exception) {
            log(meta.name, "ล้างข้อมูลไม่สำเร็จ: ${err.message}")
        }
        mainHandler.postDelayed({
            if (bundles[meta.id] === bundle && bundle.session.isOpen) {
                bundle.session.loadUri(meta.url)
            }
        }, 350L)
    }

    fun goBackIfPossible(): Boolean {
        val bundle = bundles[activeInstanceId] ?: return false
        return if (bundle.canGoBack) {
            bundle.session.goBack()
            true
        } else {
            false
        }
    }

    fun destroyAll(context: Context? = null) {
        val ids = bundles.keys.toList()
        for (id in ids) {
            closeBundle(context, id, saveState = context != null)
        }
        bundles.clear()
    }
}
