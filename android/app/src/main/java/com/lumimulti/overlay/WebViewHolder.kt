package com.lumimulti.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject

data class WebInstanceMeta(
    val id: String,
    val name: String,
    val profileName: String,
    val url: String
)

/**
 * จัดการหลาย WebView Instance พร้อมแยก Login Session (Cookies / LocalStorage / IndexedDB / Cache)
 * ออกจากกันโดยสมบูรณ์ด้วย AndroidX WebKit Multi-Profile API
 * และย้ายไปมาระหว่าง MainActivity กับ FloatingBubbleService ได้โดยไม่โหลดใหม่ ไม่ดับ ไม่จอดำ
 */
object WebViewHolder {

    const val TARGET_URL = "https://lumivaraonline.com/"
    private const val PREFS_NAME = "lumimulti_instances_prefs"
    private const val KEY_INSTANCES_JSON = "instances_json"
    private const val KEY_ACTIVE_ID = "active_instance_id"
    private const val KEY_COUNTER = "instance_counter"

    private val instances = LinkedHashMap<String, WebInstanceMeta>()
    private val webViews = LinkedHashMap<String, WebView>()
    private val contextWrappers = LinkedHashMap<String, MutableContextWrapper>()
    private val initializedIds = HashSet<String>()

    @Volatile
    var activeInstanceId: String = "inst_1"
        private set

    private var counter = 1
    private var prefsLoaded = false

    fun isMultiProfileSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    fun ensureLoaded(context: Context) {
        if (prefsLoaded) return
        prefsLoaded = true

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        counter = prefs.getInt(KEY_COUNTER, 1).coerceAtLeast(1)
        val raw = prefs.getString(KEY_INSTANCES_JSON, null)

        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    val profileName = obj.optString("profileName").trim()
                    val url = obj.optString("url", TARGET_URL).ifBlank { TARGET_URL }
                    if (id.isNotEmpty() && name.isNotEmpty() && profileName.isNotEmpty()) {
                        instances[id] = WebInstanceMeta(id, name, profileName, url)
                    }
                }
            } catch (_: Exception) {
                instances.clear()
            }
        }

        if (instances.isEmpty()) {
            val first = WebInstanceMeta(
                id = "inst_1",
                name = "บัญชี 1",
                profileName = "lumi_profile_1",
                url = TARGET_URL
            )
            instances[first.id] = first
            counter = 1
        }

        val savedActive = prefs.getString(KEY_ACTIVE_ID, null)
        activeInstanceId = if (savedActive != null && instances.containsKey(savedActive)) {
            savedActive
        } else {
            instances.keys.first()
        }
        persist(context)
    }

    private fun persist(context: Context) {
        val arr = JSONArray()
        for (meta in instances.values) {
            arr.put(
                JSONObject().apply {
                    put("id", meta.id)
                    put("name", meta.name)
                    put("profileName", meta.profileName)
                    put("url", meta.url)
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

    fun createInstance(context: Context, customUrl: String = TARGET_URL): WebInstanceMeta {
        ensureLoaded(context)
        counter += 1
        val num = counter
        val id = "inst_$num"
        val meta = WebInstanceMeta(
            id = id,
            name = "บัญชี $num",
            profileName = "lumi_profile_$num",
            url = customUrl.ifBlank { TARGET_URL }
        )
        instances[id] = meta
        activeInstanceId = id
        persist(context)
        getOrCreateWebView(context, id)
        return meta
    }

    fun setActiveInstance(context: Context, id: String): WebInstanceMeta? {
        ensureLoaded(context)
        val meta = instances[id] ?: return null
        activeInstanceId = id
        persist(context)
        getOrCreateWebView(context, id)
        return meta
    }

    fun removeInstance(context: Context, id: String): Boolean {
        ensureLoaded(context)
        if (instances.size <= 1) return false
        val meta = instances.remove(id) ?: return false

        val view = webViews.remove(id)
        contextWrappers.remove(id)
        initializedIds.remove(id)

        if (view != null) {
            val parent = view.parent
            if (parent is ViewGroup) {
                parent.removeView(view)
            }
            view.stopLoading()
            view.removeAllViews()
            view.destroy()
        }

        // ลบ Profile ที่แยกไว้หลัง destroy WebView เพื่อล้างเซสชันบัญชีนั้นออกจริง ๆ
        if (isMultiProfileSupported()) {
            try {
                ProfileStore.getInstance().deleteProfile(meta.profileName)
            } catch (_: Exception) {
                // ignore if profile is still releasing or absent
            }
        }

        if (activeInstanceId == id) {
            activeInstanceId = instances.keys.first()
        }
        persist(context)
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(context: Context, id: String): WebView {
        ensureLoaded(context)
        val existing = webViews[id]
        if (existing != null) {
            return existing
        }

        val meta = instances[id] ?: getActiveMeta(context)
        val appContext = context.applicationContext
        val wrapper = MutableContextWrapper(appContext)
        contextWrappers[meta.id] = wrapper

        val view = WebView(wrapper)

        // สำคัญมาก: ผูก Profile แยกเซสชันทันทีหลังสร้าง WebView และก่อนเรียก loadUrl()
        if (isMultiProfileSupported()) {
            try {
                val profileStore = ProfileStore.getInstance()
                val profile = profileStore.getOrCreateProfile(meta.profileName)
                WebViewCompat.setProfile(view, profile.name)
                profile.cookieManager.apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(view, true)
                }
            } catch (_: Exception) {
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(view, true)
                }
            }
        } else {
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(view, true)
            }
        }

        view.apply {
            settings.apply {
                javaScriptEnabled = true
                javaScriptCanOpenWindowsAutomatically = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                allowFileAccess = false
                allowContentAccess = true
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    safeBrowsingEnabled = true
                }
            }

            isFocusable = true
            isFocusableInTouchMode = true
            keepScreenOn = false

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    webView: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    return uri.scheme != "http" && uri.scheme != "https"
                }
            }
            webChromeClient = WebChromeClient()

            if (!initializedIds.contains(meta.id)) {
                initializedIds.add(meta.id)
                loadUrl(meta.url)
            }
        }

        webViews[meta.id] = view
        return view
    }

    /** สร้าง WebView สำหรับทุก instance ที่มีอยู่ (ถ้ายังไม่ถูกสร้าง) */
    fun getAllWebViews(context: Context): List<Pair<WebInstanceMeta, WebView>> {
        ensureLoaded(context)
        return instances.values.map { meta ->
            meta to getOrCreateWebView(context, meta.id)
        }
    }

    fun getExistingWebViews(): List<WebView> = webViews.values.toList()

    /** สลับ Context ของทุก WebView ให้ชี้ Activity เมื่ออยู่หน้าแรก หรือ Application เมื่ออยู่เบื้องหลัง */
    fun bindAllContexts(context: Context) {
        for (wrapper in contextWrappers.values) {
            wrapper.baseContext = context
        }
    }

    fun detachFromParent(view: WebView) {
        val parent = view.parent
        if (parent is ViewGroup) {
            parent.removeView(view)
        }
    }

    /** ถอดเฉพาะ WebView ที่ยังอยู่ใน container นั้นจริง ๆ เพื่อกัน Service แย่งกลับจาก Activity */
    fun detachAllFrom(container: ViewGroup) {
        for (view in webViews.values) {
            if (view.parent === container) {
                container.removeView(view)
            }
        }
    }

    /** บังคับให้ JS timers และเอนจินของทุก Instance ทำงานต่อตลอดเวลา */
    fun keepAllRunning() {
        for (view in webViews.values) {
            view.visibility = View.VISIBLE
            view.onResume()
            view.resumeTimers()
        }
    }

    /** บังคับให้ WebView ของ Instance ที่เลือกอยู่ด้านบนสุด วาด surface ใหม่และไม่จอดำ */
    fun refreshSurface(id: String) {
        val view = webViews[id] ?: return
        view.visibility = View.VISIBLE
        view.alpha = 1f
        view.isEnabled = true
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.onResume()
        view.resumeTimers()
        view.requestLayout()
        view.invalidate()
        view.post {
            view.requestLayout()
            view.invalidate()
            view.evaluateJavascript(
                "window.dispatchEvent(new Event('resize'));",
                null
            )
        }
    }

    fun reloadActive() {
        webViews[activeInstanceId]?.reload()
    }

    /**
     * ล้างแคช, คุกกี้, localStorage/IndexedDB เฉพาะ Instance ที่กำลังเปิดอยู่เท่านั้น
     * บัญชีอื่นจะไม่หลุดล็อกอินและยังทำงานต่อตามปกติ
     */
    fun clearCacheAndHardResetActive(context: Context) {
        ensureLoaded(context)
        val meta = instances[activeInstanceId] ?: return
        val view = webViews[meta.id] ?: return

        view.stopLoading()
        view.clearCache(true)
        view.clearHistory()
        view.clearFormData()

        if (isMultiProfileSupported()) {
            try {
                val profile = ProfileStore.getInstance().getOrCreateProfile(meta.profileName)
                profile.webStorage.deleteAllData()
                val cookieManager = profile.cookieManager
                cookieManager.removeAllCookies {
                    cookieManager.flush()
                    view.post {
                        view.loadUrl(meta.url)
                    }
                }
                return
            } catch (_: Exception) {
                // fallback below
            }
        }

        WebStorage.getInstance().deleteAllData()
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies {
            cookieManager.flush()
            view.post {
                view.loadUrl(meta.url)
            }
        }
    }

    fun goBackIfPossible(): Boolean {
        val view = webViews[activeInstanceId] ?: return false
        return if (view.canGoBack()) {
            view.goBack()
            true
        } else {
            false
        }
    }

    /** เรียกเฉพาะเมื่อผู้ใช้กดปิดแอป/ปิด Service จริง ๆ เท่านั้น */
    fun destroyAll() {
        for (view in webViews.values) {
            detachFromParent(view)
            view.stopLoading()
            view.removeAllViews()
            view.destroy()
        }
        webViews.clear()
        contextWrappers.clear()
        initializedIds.clear()
    }
}
