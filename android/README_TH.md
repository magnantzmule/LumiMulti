# LumiMulti — Multi-Instance WebView & Eco Mode (Android Kotlin)

โปรเจกต์ **LumiMulti** สำหรับเปิดเกม `https://lumivaraonline.com/` แบบหลายบัญชีพร้อมกันบน Android จริง พร้อมระบบประหยัด CPU / GPU / RAM ครบชุด:

## ฟีเจอร์หลัก
1. **แยก Login Session โดยสมบูรณ์** — ใช้ `androidx.webkit:webkit:1.12.1` (`ProfileStore` + `WebViewCompat.setProfile()`) ให้แต่ละ Instance มี Cookies, `localStorage`, `IndexedDB`, และแคชแยกกัน 100%
2. **สลับบัญชีได้ทันทีโดยไม่รีโหลด / ไม่จอดำ** — ใช้ Z-order layering ใน `FrameLayout` โดยคง `visibility = VISIBLE` ไว้ตลอด
3. **Eco Mode ลด GPU & ความร้อน** — เลือกลด FPS เฉพาะจอเบื้องหลังได้ (**Full / 20 / 5 / 1 fps**) โดยชะลอเฉพาะ `requestAnimationFrame` และปล่อยให้ `setInterval` / `WebSocket` ทำงานปกติ พร้อมตัวเลือก **ลดความละเอียดจอเบื้องหลัง 0.5x** (ลดงาน GPU ~4x โดยไม่ลดเหลือ 1×1)
4. **ลด CPU & แบตเตอรี่** — **ปิดเสียง/พัก `AudioContext` อัตโนมัติ** สำหรับจอที่ไม่ได้ดู, ตั้งค่า `RendererPriorityPolicy` (`IMPORTANT` จอหลัก / `BOUND` จอเบื้องหลัง), และปุ่มเปิด/ปิด **WakeLock** (จำกัด 4 ชม.ต่อรอบ)
5. **ลด RAM** — ดัก `onTrimMemory()` ล้างเฉพาะ RAM cache โดยไม่หลุดล็อกอิน, ปุ่ม **☾ พัก RAM (Sleep/Hibernate)** รายบัญชี (คืน ~250–450MB โดยเก็บ Login Session ไว้), และตัวแจ้งเตือนจำนวนจอแนะนำตามขนาด RAM ของเครื่องจริง

## Build APK บนคลาวด์ด้วย GitHub Actions
1. แตกไฟล์ ZIP แล้วอัปโหลดไฟล์ทั้งหมดข้างใน `LumiMulti/` ขึ้น GitHub Repository
2. เปิดแท็บ **Actions** แล้วรอเวิร์กโฟลว์ **Build Android APK** ทำงานจนเสร็จ (2–4 นาที)
3. ดาวน์โหลดไฟล์ **LumiMulti-debug-apk** จากส่วน Artifacts แล้วแตกไฟล์เพื่อติดตั้ง `app-debug.apk`
