package com.lumimulti.overlay

import android.app.Application
import android.os.Build
import android.webkit.WebView

/**
 * กำหนด WebView Data Directory Suffix ก่อนที่ WebView ตัวแรกจะถูกสร้างในแต่ละโปรเซส
 * ทำให้ Cookies, Google Login, localStorage, IndexedDB และ Cache แยกขาดจากกัน 100%
 * แม้บนเครื่องที่ใช้ Android System WebView รุ่นเก่า (ต่ำกว่า Chromium 116)
 */
class LumiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val slotNum = ProcessSlotHelper.currentSlot(this)
        val suffix = ProcessSlotHelper.dataDirSuffixFor(slotNum)

        if (suffix != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                if (SlotStateStore.consumePendingReset(this, slotNum, WebViewHolder.TARGET_URL)) {
                    ProcessSlotHelper.wipeSlotWebViewData(this, slotNum)
                }
            } catch (_: Exception) {
            }

            try {
                WebView.setDataDirectorySuffix(suffix)
            } catch (_: Exception) {
            }
        }
    }
}
