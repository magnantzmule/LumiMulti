package com.lumimulti.overlay

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * ตรวจสอบว่าโปรเซสปัจจุบันคือ Slot ไหน (1..6) และใช้ Data Directory Suffix อะไร
 * - Slot 1 (main process): suffix = null (เก็บ Default directory เดิมเพื่อไม่ให้บัญชี 1 หลุด)
 * - Slot 2..6 (:slot2..:slot6): suffix = "lumi_slot_N" แยก Cookies / Google Login / Storage ขาดจากกัน 100%
 */
object ProcessSlotHelper {
    const val MAX_PROCESS_SLOTS = 6

    @Volatile
    private var cachedProcessName: String? = null

    fun currentProcessName(context: Context): String {
        cachedProcessName?.let { return it }
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            val pid = Process.myPid()
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
                ?: context.packageName
        }
        cachedProcessName = name
        return name
    }

    fun currentSlot(context: Context): Int {
        val proc = currentProcessName(context)
        val idx = proc.indexOf(":slot")
        if (idx >= 0) {
            val parsed = proc.substring(idx + 5).toIntOrNull()
            if (parsed != null && parsed in 2..MAX_PROCESS_SLOTS) {
                return parsed
            }
        }
        return 1
    }

    fun dataDirSuffixFor(slotNum: Int): String? =
        if (slotNum in 2..MAX_PROCESS_SLOTS) "lumi_slot_$slotNum" else null

    fun currentDataDirSuffix(context: Context): String? =
        dataDirSuffixFor(currentSlot(context))

    fun isProcessIsolationNeeded(): Boolean =
        !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    /**
     * ลบข้อมูล WebView ของ Slot ที่แยกโปรเซส (ใช้เมื่อสร้าง Slot เดิมขึ้นใหม่หลังถูกลบ)
     * ต้องเรียกก่อน WebView.setDataDirectorySuffix และก่อนสร้าง WebView ตัวแรก
     */
    fun wipeSlotWebViewData(context: Context, slotNum: Int) {
        val suffix = dataDirSuffixFor(slotNum) ?: return
        try {
            val dataDir = File(context.applicationInfo.dataDir)
            val webDir = File(dataDir, "app_webview_$suffix")
            if (webDir.exists()) webDir.deleteRecursively()

            val cacheRoot = context.cacheDir.parentFile
            if (cacheRoot != null) {
                val webCache = File(cacheRoot, "cache/WebView_$suffix")
                if (webCache.exists()) webCache.deleteRecursively()
                val codeCache = File(cacheRoot, "code_cache/WebView_$suffix")
                if (codeCache.exists()) codeCache.deleteRecursively()
            }
        } catch (_: Exception) {
        }
    }
}

/**
 * แผนที่ Slot 1..6 -> Activity และ Service ประจำโปรเซส
 */
object SlotRoutes {
    fun activityClassFor(slotNum: Int): Class<out MainActivity> = when (slotNum) {
        2 -> Slot2Activity::class.java
        3 -> Slot3Activity::class.java
        4 -> Slot4Activity::class.java
        5 -> Slot5Activity::class.java
        6 -> Slot6Activity::class.java
        else -> MainActivity::class.java
    }

    fun keepAliveServiceClassFor(slotNum: Int): Class<out SlotKeepAliveService> = when (slotNum) {
        2 -> Slot2KeepAliveService::class.java
        3 -> Slot3KeepAliveService::class.java
        4 -> Slot4KeepAliveService::class.java
        5 -> Slot5KeepAliveService::class.java
        6 -> Slot6KeepAliveService::class.java
        else -> Slot1KeepAliveService::class.java
    }

    fun slotFromInstanceId(id: String): Int {
        val parsed = id.removePrefix("inst_").toIntOrNull()
        return if (parsed != null && parsed in 1..ProcessSlotHelper.MAX_PROCESS_SLOTS) parsed else 1
    }

    fun instanceIdForSlot(slotNum: Int): String = "inst_$slotNum"
}

/**
 * ส่งคำสั่งข้ามโปรเซสแบบปลอดภัยภายในแอปเดียวกัน (RECEIVER_NOT_EXPORTED)
 */
object SlotBroadcast {
    const val ACTION_SLOT_COMMAND = "com.lumimulti.overlay.ACTION_SLOT_COMMAND"
    const val EXTRA_CMD = "cmd"
    const val EXTRA_TARGET_SLOT = "target_slot"

    const val CMD_SLEEP = "sleep"
    const val CMD_CLOSE = "close"
    const val CMD_UPDATE_ECO = "update_eco"
    const val CMD_CLOSE_ALL = "close_all"

    fun send(context: Context, cmd: String, targetSlot: Int = -1) {
        val intent = Intent(ACTION_SLOT_COMMAND).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_CMD, cmd)
            putExtra(EXTRA_TARGET_SLOT, targetSlot)
        }
        context.sendBroadcast(intent)
    }
}

/**
 * ข้อมูล Instance / Eco ที่ซิงก์ข้ามโปรเซสผ่านไฟล์ JSON แบบ atomic rename
 * เพื่อหลีกเลี่ยงปัญหา cache ค้างของ SharedPreferences ในโหมดหลายโปรเซส
 */
data class SharedSlotState(
    val instances: List<WebInstanceMeta>,
    val activeInstanceId: String,
    val counter: Int,
    val eco: EcoSettings,
    val pendingResetSlots: Set<Int>
)

object SlotStateStore {
    private const val FILE_NAME = "lumimulti_shared_state.json"
    private val lock = Any()

    private fun stateFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    fun read(context: Context, defaultUrl: String): SharedSlotState = synchronized(lock) {
        val file = stateFile(context)
        if (!file.exists()) {
            val first = WebInstanceMeta(
                id = "inst_1",
                name = "บัญชี 1",
                profileName = WebViewHolder.DEFAULT_PROFILE_NAME,
                url = defaultUrl,
                isSleeping = false
            )
            val initial = SharedSlotState(
                instances = listOf(first),
                activeInstanceId = first.id,
                counter = 1,
                eco = EcoSettings(),
                pendingResetSlots = emptySet()
            )
            writeLocked(context, initial)
            return initial
        }

        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val list = mutableListOf<WebInstanceMeta>()
            val arr = obj.optJSONArray("instances") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val it = arr.getJSONObject(i)
                val id = it.optString("id").trim()
                val name = it.optString("name").trim()
                val profileName = it.optString("profileName").trim()
                    .ifEmpty { if (id == "inst_1") WebViewHolder.DEFAULT_PROFILE_NAME else "lumi_profile_${SlotRoutes.slotFromInstanceId(id)}" }
                val url = it.optString("url", defaultUrl).ifBlank { defaultUrl }
                val isSleeping = it.optBoolean("isSleeping", false)
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    list.add(WebInstanceMeta(id, name, profileName, url, isSleeping))
                }
            }
            if (list.isEmpty()) {
                list.add(
                    WebInstanceMeta(
                        id = "inst_1",
                        name = "บัญชี 1",
                        profileName = WebViewHolder.DEFAULT_PROFILE_NAME,
                        url = defaultUrl,
                        isSleeping = false
                    )
                )
            }

            val savedActive = obj.optString("activeInstanceId", list.first().id)
            val activeId = if (list.any { it.id == savedActive }) savedActive else list.first().id
            val counter = obj.optInt("counter", list.size).coerceAtLeast(1)

            val ecoObj = obj.optJSONObject("eco")
            val eco = if (ecoObj != null) {
                EcoSettings(
                    bgFps = ecoObj.optInt("bgFps", 5),
                    halfResBg = ecoObj.optBoolean("halfResBg", true),
                    muteBgAudio = ecoObj.optBoolean("muteBgAudio", true),
                    wakeLockEnabled = ecoObj.optBoolean("wakeLockEnabled", true)
                )
            } else {
                EcoSettings()
            }

            val resetSet = mutableSetOf<Int>()
            val resetArr = obj.optJSONArray("pendingResetSlots") ?: JSONArray()
            for (i in 0 until resetArr.length()) {
                val slotNum = resetArr.optInt(i, -1)
                if (slotNum in 2..ProcessSlotHelper.MAX_PROCESS_SLOTS) {
                    resetSet.add(slotNum)
                }
            }

            SharedSlotState(list, activeId, counter, eco, resetSet)
        } catch (_: Exception) {
            val first = WebInstanceMeta(
                id = "inst_1",
                name = "บัญชี 1",
                profileName = WebViewHolder.DEFAULT_PROFILE_NAME,
                url = defaultUrl,
                isSleeping = false
            )
            SharedSlotState(listOf(first), first.id, 1, EcoSettings(), emptySet())
        }
    }

    fun write(context: Context, state: SharedSlotState) = synchronized(lock) {
        writeLocked(context, state)
    }

    fun update(context: Context, defaultUrl: String, transform: (SharedSlotState) -> SharedSlotState): SharedSlotState =
        synchronized(lock) {
            val next = transform(read(context, defaultUrl))
            writeLocked(context, next)
            next
        }

    fun consumePendingReset(context: Context, slotNum: Int, defaultUrl: String): Boolean =
        synchronized(lock) {
            val file = stateFile(context)
            if (!file.exists()) return false
            val cur = read(context, defaultUrl)
            if (!cur.pendingResetSlots.contains(slotNum)) return false
            val next = cur.copy(pendingResetSlots = cur.pendingResetSlots - slotNum)
            writeLocked(context, next)
            true
        }

    private fun writeLocked(context: Context, state: SharedSlotState) {
        try {
            val obj = JSONObject().apply {
                put("activeInstanceId", state.activeInstanceId)
                put("counter", state.counter)
                put(
                    "instances",
                    JSONArray().apply {
                        for (meta in state.instances) {
                            put(
                                JSONObject().apply {
                                    put("id", meta.id)
                                    put("name", meta.name)
                                    put("profileName", meta.profileName)
                                    put("url", meta.url)
                                    put("isSleeping", meta.isSleeping)
                                }
                            )
                        }
                    }
                )
                put(
                    "eco",
                    JSONObject().apply {
                        put("bgFps", state.eco.bgFps)
                        put("halfResBg", state.eco.halfResBg)
                        put("muteBgAudio", state.eco.muteBgAudio)
                        put("wakeLockEnabled", state.eco.wakeLockEnabled)
                    }
                )
                put(
                    "pendingResetSlots",
                    JSONArray().apply {
                        for (slotNum in state.pendingResetSlots) {
                            put(slotNum)
                        }
                    }
                )
            }

            val target = stateFile(context)
            val tmp = File(target.parentFile, "$FILE_NAME.tmp.${Process.myPid()}")
            tmp.writeText(obj.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(obj.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun hasPendingFile(context: Context): Boolean = stateFile(context).exists()

    fun getActiveSlot(context: Context, defaultUrl: String): Int =
        SlotRoutes.slotFromInstanceId(read(context, defaultUrl).activeInstanceId)
}

/**
 * Activity แยกโปรเซสสำหรับบัญชี 2..6 (ใช้ UI และ logic ทั้งหมดร่วมกับ MainActivity)
 */
class Slot2Activity : MainActivity()
class Slot3Activity : MainActivity()
class Slot4Activity : MainActivity()
class Slot5Activity : MainActivity()
class Slot6Activity : MainActivity()

/**
 * Keep-Alive Foreground Service แยกตามโปรเซส เพื่อคงให้ WebView ของแต่ละ Slot รันต่อเนื่องเบื้องหลัง
 */
class Slot1KeepAliveService : SlotKeepAliveService()
class Slot2KeepAliveService : SlotKeepAliveService()
class Slot3KeepAliveService : SlotKeepAliveService()
class Slot4KeepAliveService : SlotKeepAliveService()
class Slot5KeepAliveService : SlotKeepAliveService()
class Slot6KeepAliveService : SlotKeepAliveService()
