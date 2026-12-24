# LumiMulti — Multi-Instance GeckoView & Eco Mode (Android Kotlin)

โปรเจกต์ **LumiMulti** (เวอร์ชันปัจจุบัน **`v0.2.1`**) สำหรับเปิดเกม `https://lumivaraonline.com/` แบบหลายบัญชีพร้อมกัน โดยใช้เอนจิน **Mozilla GeckoView 140 (Firefox Engine)** ฝังในตัวแอปโดยตรง:

## ฟีเจอร์หลัก
1. **ไม่พึ่ง Android System WebView ของเครื่อง/Emulator** — รองรับ CSS สมัยใหม่, WebGL2 และ JavaScript ES2024+ ครบถ้วน พร้อม `PromptDelegate` สำหรับ `<select>` dropdown และกล่องข้อความในเกม
2. **แยก Google Login / Session 100% ในโปรเซสเดียว** — ใช้ `GeckoSessionSettings.contextId` แยก Cookies, `localStorage`, `IndexedDB`, และแคชของแต่ละบัญชีออกจากกัน
3. **เปลี่ยนชื่อบัญชีได้ทันที** — แตะปุ่มรูปดินสอข้างชื่อบัญชีเพื่อตั้งชื่อใหม่โดยไม่หลุดล็อกอิน
4. **Eco Mode ลด CPU / GPU / ความร้อน** — Built-in WebExtension ลด FPS เฉพาะจอเบื้องหลัง (**Full / 20 / 5 / 1 fps**), ลดขนาดจอเบื้องหลัง `0.5x`, ปิดเสียงผ่าน `MediaSession.muteAudio`, และ **WakeLock**
5. **เช็กเวอร์ชันและอัปเดตในเมนู Bubble (In-App Update)** — เมื่อกดเปิดเมนู Bubble แอปจะเช็ก **GitHub Releases (`releases/latest`)** เทียบกับเวอร์ชันในเครื่อง เลือกโหลดไฟล์ APK ให้ตรง CPU (`arm64-v8a` / `x86_64` / `armeabi-v7a`) และติดตั้งทับตัวเดิมโดยที่ Login Session และ Setting อยู่ครบ

## Build APK บนคลาวด์ด้วย GitHub Actions
1. แตกไฟล์ ZIP แล้วอัปโหลดไฟล์ทั้งหมดข้างใน `LumiMulti/` ขึ้น GitHub Repository (แนะนำตั้งเป็น Public เพื่อให้แอปเช็ก Release ได้ไม่ต้องใช้ token)
2. **ตั้งค่า Keystore ถาวร (สำคัญ เพื่อให้ติดตั้งอัปเดตทับตัวเดิมได้โดยข้อมูลไม่หาย):**
   - สร้าง Keystore 1 ครั้งบนเครื่องด้วยคำสั่ง:
     `keytool -genkeypair -v -keystore lumimulti-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias lumimulti`
   - แปลงไฟล์เป็น Base64 แล้วนำไปใส่ใน **GitHub Repo → Settings → Secrets and variables → Actions** ทั้ง 4 ค่า:
     - `KEYSTORE_BASE64`
     - `KEYSTORE_PASSWORD`
     - `KEY_ALIAS` (`lumimulti`)
     - `KEY_PASSWORD`
   - *(ถ้ายังไม่ใส่ Secret เวิร์กโฟลว์จะ fallback ไปสร้าง `debug` APK ให้อัตโนมัติ)*
3. **เวลาจะออกเวอร์ชันใหม่:**
   - อัปเลข `versionCode` (เพิ่มทีละ 1) และ `versionName` ใน `app/build.gradle.kts` (เช่น `0.1.0` → `0.2.0`)
   - Push พร้อมสร้าง tag เช่น `v0.2.0` → GitHub Actions จะ build APK, เซ็นด้วย Keystore เดิม, และสร้าง **GitHub Release** ให้อัตโนมัติ แอปจะเด้งแจ้งอัปเดตทันทีเมื่อผู้ใช้เปิดเมนู Bubble
4. เลือกไฟล์ APK ตามเครื่อง:
   - **Emulator บน PC**: `app-x86_64-release.apk` (หรือ `-debug.apk`)
   - **มือถือ Android ทั่วไป**: `app-arm64-v8a-release.apk` (หรือ `-debug.apk`)
   - **มือถือ/Emulator 32-bit รุ่นเก่า**: `app-armeabi-v7a-release.apk` (หรือ `-debug.apk`)
