# LumiMulti — Multi-Instance WebView & Floating Bubble (Android Kotlin)

โปรเจกต์ **LumiMulti** สำหรับเปิดเกม `https://lumivaraonline.com/` แบบหลายบัญชีพร้อมกันบน Android จริง:

1. **แยก Login Session โดยสมบูรณ์** — ใช้ `androidx.webkit:webkit:1.12.1` (`ProfileStore` + `WebViewCompat.setProfile()`) ให้แต่ละ Instance มี Cookies, `localStorage`, `IndexedDB`, และแคชแยกออกจากกัน 100%
2. **สลับบัญชีได้ทันทีโดยไม่รีโหลด / ไม่ค้าง / ไม่จอดำ** — ทุก Instance คงอยู่ใน `FrameLayout` ด้วย `visibility = VISIBLE` และเรนเดอร์ต่อเนื่องผ่าน Z-order layering
3. **ย่อทำงานเบื้องหลังทั้งหมด** — เมื่อกดย่อเป็น **Floating Bubble** ระบบจะย้ายทุก WebView Instance ไปทำงานต่อใน `ForegroundService` (`WindowManager.TYPE_APPLICATION_OVERLAY`) พร้อมกัน
4. **ล้างแคชเฉพาะบัญชี** — ปุ่มล้างแคชจะลบคุกกี้/ข้อมูลเฉพาะ Instance ที่กำลังเปิดอยู่ บัญชีอื่นไม่หลุดล็อกอิน

## Build APK บนคลาวด์ด้วย GitHub Actions

1. แตกไฟล์ ZIP แล้วอัปโหลดไฟล์ทั้งหมดข้างใน `LumiMulti/` ขึ้น GitHub Repository
2. เปิดแท็บ **Actions** แล้วรอเวิร์กโฟลว์ **Build Android APK** ทำงานจนเสร็จ (2–4 นาที)
3. ดาวน์โหลดไฟล์ **LumiMulti-debug-apk** จากส่วน Artifacts แล้วแตกไฟล์เพื่อติดตั้ง `app-debug.apk`
