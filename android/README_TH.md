# LumiMulti — Multi-Instance GeckoView & Eco Mode (Android Kotlin)

โปรเจกต์ **LumiMulti** สำหรับเปิดเกม `https://lumivaraonline.com/` แบบหลายบัญชีพร้อมกัน โดยใช้เอนจิน **Mozilla GeckoView 140 (Firefox Engine)** ฝังในตัวแอปโดยตรง:

## ฟีเจอร์หลัก
1. **ไม่พึ่ง Android System WebView ของเครื่อง/Emulator** — รองรับ CSS สมัยใหม่ (`@layer`, `aspect-ratio`, `inset`, `oklch`), WebGL2 และ JavaScript ES2024+ ครบถ้วน แก้ปัญหา UI เพี้ยนและเอฟเฟกต์สกิลแดงบังจอบน Emulator รุ่นเก่า
2. **แยก Google Login / Session 100% ในโปรเซสเดียว** — ใช้ `GeckoSessionSettings.contextId` แยก Cookies, `localStorage`, `IndexedDB`, และแคชของแต่ละบัญชีออกจากกันโดยสิ้นเชิง (เบากว่าแยกหลายโปรเซสและสลับบัญชีได้ทันที)
3. **รันเบื้องหลังต่อเนื่องไม่ค้างไม่จอดำ** — ใช้ `TextureView` backend และคง `session.setActive(true)` ไว้ตลอด พร้อมปุ่ม Bubble ลอยย่อแอปลง `FloatingBubbleService`
4. **Eco Mode ลด CPU / GPU / ความร้อน** — Built-in WebExtension ลด FPS เฉพาะจอเบื้องหลัง (**Full / 20 / 5 / 1 fps**) โดยไม่แตะ `WebSocket`/`setInterval`, ลดขนาดจอเบื้องหลัง `0.5x`, ปิดเสียงผ่าน `MediaSession.muteAudio`, และสลับ `PriorityHint` (`HIGH` / `DEFAULT`) พร้อมปุ่ม **WakeLock** (จำกัด 4 ชม.)
5. **พัก RAM (Sleep/Hibernate)** — กด `☾` เพื่อปิดแท็บคืน RAM โดยยังเก็บข้อมูล Login ไว้กลับมาเปิดใหม่ได้ทันที

## Build APK บนคลาวด์ด้วย GitHub Actions
1. แตกไฟล์ ZIP แล้วอัปโหลดไฟล์ทั้งหมดข้างใน `LumiMulti/` ขึ้น GitHub Repository
2. เปิดแท็บ **Actions** แล้วรอเวิร์กโฟลว์ **Build Android APK** ทำงานจนเสร็จ (ราว 3–6 นาที)
3. ดาวน์โหลด Artifact **LumiMulti-GeckoView-apk** แล้วแตกไฟล์เลือกติดตั้งตามเครื่อง:
   - **Emulator บน PC**: `app-x86_64-debug.apk`
   - **มือถือ Android ทั่วไป**: `app-arm64-v8a-debug.apk`
   - **มือถือ/Emulator 32-bit รุ่นเก่า**: `app-armeabi-v7a-debug.apk`
