package com.lumimulti.overlay

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val versionName: String,
    val tagName: String,
    val apkUrl: String,
    val apkName: String,
    val releaseNotes: String
)

object AppUpdater {

    private const val CHECK_COOLDOWN_MS = 15_000L
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val DOWNLOAD_READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var lastCheckTimeMs: Long = 0L

    @Volatile
    var latestAvailableRelease: AppReleaseInfo? = null
        private set

    @Volatile
    var isChecking: Boolean = false
        private set

    @Volatile
    var isDownloading: Boolean = false
        private set

    fun getCurrentVersionName(): String = BuildConfig.VERSION_NAME

    fun getConfiguredRepo(): String = BuildConfig.GITHUB_REPO.trim()

    fun isUpdateAvailable(remoteVersion: String, currentVersion: String = getCurrentVersionName()): Boolean {
        return compareVersions(remoteVersion, currentVersion) > 0
    }

    private fun normalizeVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        return cleaned.split('.')
            .map { part -> part.filter { it.isDigit() }.toIntOrNull() ?: 0 }
            .ifEmpty { listOf(0) }
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = normalizeVersionParts(a)
        val pb = normalizeVersionParts(b)
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun pickBestApkAsset(assets: JSONArray?): Pair<String, String>? {
        if (assets == null || assets.length() == 0) return null
        val apkEntries = ArrayList<Pair<String, String>>()
        for (i in 0 until assets.length()) {
            val obj = assets.optJSONObject(i) ?: continue
            val name = obj.optString("name", "")
            val url = obj.optString("browser_download_url", "")
            if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                apkEntries.add(name to url)
            }
        }
        if (apkEntries.isEmpty()) return null

        val abis = Build.SUPPORTED_ABIS ?: emptyArray()
        for (abi in abis) {
            val match = apkEntries.firstOrNull { (name, _) ->
                name.contains(abi, ignoreCase = true)
            }
            if (match != null) return match
        }

        val universal = apkEntries.firstOrNull { (name, _) ->
            name.contains("universal", ignoreCase = true)
        }
        return universal ?: apkEntries.first()
    }

    private fun openWithRedirects(initialUrl: String, accept: String, readTimeoutMs: Int): HttpURLConnection {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = readTimeoutMs
                requestMethod = "GET"
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "LumiMulti/${getCurrentVersionName()}")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect URL ว่าง")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                redirects += 1
                continue
            }
            return conn
        }
        throw IllegalStateException("Redirect เกินจำนวนที่กำหนด")
    }

    fun checkLatestRelease(
        force: Boolean = false,
        onResult: (release: AppReleaseInfo?, error: String?) -> Unit
    ) {
        val repo = getConfiguredRepo()
        if (repo.isEmpty() || !repo.contains('/')) {
            mainHandler.post { onResult(null, null) }
            return
        }

        val now = System.currentTimeMillis()
        if (!force && now - lastCheckTimeMs < CHECK_COOLDOWN_MS) {
            mainHandler.post { onResult(latestAvailableRelease, null) }
            return
        }
        if (isChecking) return

        isChecking = true
        lastCheckTimeMs = now

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
                conn = openWithRedirects(apiUrl, "application/vnd.github+json", READ_TIMEOUT_MS)
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                    latestAvailableRelease = null
                    mainHandler.post { onResult(null, null) }
                    return@Thread
                }
                if (code !in 200..299) {
                    mainHandler.post { onResult(latestAvailableRelease, "HTTP $code") }
                    return@Thread
                }

                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").trim()
                val version = tag.removePrefix("v").removePrefix("V").trim()
                val picked = pickBestApkAsset(json.optJSONArray("assets"))

                if (version.isNotEmpty() && picked != null && isUpdateAvailable(version)) {
                    val info = AppReleaseInfo(
                        versionName = version,
                        tagName = tag.ifEmpty { "v$version" },
                        apkUrl = picked.second,
                        apkName = picked.first,
                        releaseNotes = json.optString("body", "").trim()
                    )
                    latestAvailableRelease = info
                    mainHandler.post { onResult(info, null) }
                } else {
                    latestAvailableRelease = null
                    mainHandler.post { onResult(null, null) }
                }
            } catch (err: Exception) {
                mainHandler.post { onResult(latestAvailableRelease, err.message ?: "เช็กอัปเดตไม่สำเร็จ") }
            } finally {
                conn?.disconnect()
                isChecking = false
            }
        }.start()
    }

    fun downloadAndPrepareApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (percent: Int) -> Unit,
        onSuccess: (apkFile: File) -> Unit,
        onError: (message: String) -> Unit
    ) {
        if (isDownloading) return
        isDownloading = true

        val appContext = context.applicationContext
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                // ลบไฟล์อัปเดตเก่าทิ้งก่อนดาวน์โหลดไฟล์ใหม่
                updatesDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.name.endsWith(".apk", ignoreCase = true)) {
                        old.delete()
                    }
                }

                val targetFile = File(updatesDir, "LumiMulti-${release.versionName}.apk")
                val tmpFile = File(updatesDir, "LumiMulti-${release.versionName}.apk.part")
                if (tmpFile.exists()) tmpFile.delete()

                conn = openWithRedirects(release.apkUrl, "application/octet-stream", DOWNLOAD_READ_TIMEOUT_MS)
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("ดาวน์โหลดไม่สำเร็จ (HTTP $code)")
                }

                val totalBytes = conn.contentLengthLong
                var downloaded = 0L
                var lastReportedPercent = -1

                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastReportedPercent) {
                                    lastReportedPercent = pct
                                    mainHandler.post { onProgress(pct) }
                                }
                            }
                        }
                        output.flush()
                    }
                }

                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
                if (targetFile.length() < 100_000L) {
                    targetFile.delete()
                    throw IllegalStateException("ไฟล์ APK ไม่สมบูรณ์")
                }

                mainHandler.post { onSuccess(targetFile) }
            } catch (err: Exception) {
                mainHandler.post { onError(err.message ?: "ดาวน์โหลดอัปเดตไม่สำเร็จ") }
            } finally {
                conn?.disconnect()
                isDownloading = false
            }
        }.start()
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createUnknownSourcesIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun launchInstaller(context: Context, apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
