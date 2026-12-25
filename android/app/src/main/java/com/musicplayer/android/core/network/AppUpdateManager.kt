package com.musicplayer.android.core.network

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val changelog: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long
)

/**
 * Checks GitHub Releases (public API, zero tokens) for newer APK versions
 * and installs updates over the current app via FileProvider.
 */
object AppUpdateManager {
    private const val TAG = "AppUpdateManager"
    private const val PREFS_NAME = "music_player_updates"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_LAST_SEEN_VERSION = "last_seen_changelog_version"
    private const val KEY_PENDING_INSTALL_PATH = "pending_install_apk_path"
    private const val KEY_PENDING_INSTALL_AT_MS = "pending_install_at_ms"
    private const val PENDING_INSTALL_TTL_MS = 30L * 60L * 1000L
    private const val CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    const val GITHUB_RELEASES_API = "https://api.github.com/repos/ivanchuvak11/music-player-android/releases/latest"

    val CURRENT_CHANGELOG_ITEMS: List<String> = listOf(
        "Додано «Острівець» — компактний міні-плеєр поверх інших додатків із плавною морфінг-анімацією без ривків",
        "Підтягування останнього треку й черги прямо в острівець та швидке приховування свайпом угору або ✕",
        "Виправлено «Source error» на SoundCloud (автоматичний YouTube-fallback для HLS / .m3u8 потоків)",
        "Зменшено споживання RAM (лінива ініціалізація YouTube-екстрактора, буфер ExoPlayer 2 МБ, менший кеш обкладинок) і виправлено краш на старті"
    )

    fun shouldShowWhatsNew(context: Context): Boolean {
        val current = getCurrentVersionName(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val seen = prefs.getString(KEY_LAST_SEEN_VERSION, null)
        return seen != current
    }

    fun markWhatsNewSeen(context: Context) {
        val current = getCurrentVersionName(context)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST_SEEN_VERSION, current).apply()
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun buildUnknownSourcesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun savePendingInstallApk(context: Context, apkFile: File) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_PENDING_INSTALL_PATH, apkFile.absolutePath)
            .putLong(KEY_PENDING_INSTALL_AT_MS, System.currentTimeMillis())
            .apply()
    }

    fun consumePendingInstallApk(context: Context): File? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val path = prefs.getString(KEY_PENDING_INSTALL_PATH, null) ?: return null
        val savedAt = prefs.getLong(KEY_PENDING_INSTALL_AT_MS, 0L)
        prefs.edit().remove(KEY_PENDING_INSTALL_PATH).remove(KEY_PENDING_INSTALL_AT_MS).apply()
        val file = File(path)
        val isFresh = System.currentTimeMillis() - savedAt in 0L..PENDING_INSTALL_TTL_MS
        return file.takeIf { isFresh && it.exists() && it.length() > 100_000L }
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun getCurrentVersionName(context: Context): String {
        return try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }

    fun cleanupOldUpdateApk(context: Context) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val pendingPath = prefs.getString(KEY_PENDING_INSTALL_PATH, null)
            val savedAt = prefs.getLong(KEY_PENDING_INSTALL_AT_MS, 0L)
            if (!pendingPath.isNullOrBlank()) {
                val pendingFile = File(pendingPath)
                val isFresh = System.currentTimeMillis() - savedAt in 0L..PENDING_INSTALL_TTL_MS
                if (isFresh && pendingFile.exists() && pendingFile.length() > 100_000L) {
                    // Keep downloaded APK alive across Android 11-14 process restart after granting unknown-sources permission
                    return
                }
                prefs.edit().remove(KEY_PENDING_INSTALL_PATH).remove(KEY_PENDING_INSTALL_AT_MS).apply()
            }
            val updatesDir = File(context.cacheDir, "updates")
            if (updatesDir.exists()) {
                updatesDir.deleteRecursively()
            }
        } catch (_: Throwable) {
            // Non-fatal
        }
    }

    suspend fun checkForUpdate(context: Context, force: Boolean = false): AppReleaseInfo? {
        return withContext(Dispatchers.IO) {
            try {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                if (!force && now - prefs.getLong(KEY_LAST_CHECK_MS, 0L) < CHECK_INTERVAL_MS) {
                    return@withContext null
                }

                val req = Request.Builder()
                    .url(GITHUB_RELEASES_API)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MusicPlayerPersonal-Android")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body?.string() ?: return@withContext null
                    // Record check timestamp only after a successful GitHub response
                    prefs.edit().putLong(KEY_LAST_CHECK_MS, now).apply()
                    val json = JSONObject(body)
                    val tagName = json.optString("tag_name", "").trim()
                    if (tagName.isBlank()) return@withContext null

                    val remoteVersion = tagName.removePrefix("v").removePrefix("V").trim()
                    val currentVersion = getCurrentVersionName(context)
                    if (!isNewerVersion(remoteVersion, currentVersion)) {
                        return@withContext null
                    }

                    val assets = json.optJSONArray("assets") ?: return@withContext null
                    var apkUrl: String? = null
                    var apkSize = 0L
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", "")
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                    if (apkUrl.isNullOrBlank()) return@withContext null

                    AppReleaseInfo(
                        tagName = tagName,
                        versionName = remoteVersion,
                        changelog = json.optString("body", "").trim().ifBlank { "Нова версія застосунку." },
                        apkDownloadUrl = apkUrl,
                        apkSizeBytes = apkSize
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed: ${e.message}")
                null
            }
        }
    }

    suspend fun downloadUpdateApk(
        context: Context,
        downloadUrl: String,
        expectedSizeBytes: Long = 0L,
        onProgress: (Float) -> Unit
    ): File? {
        return withContext(Dispatchers.IO) {
            val updatesDir = File(context.cacheDir, "updates")
            if (!updatesDir.exists()) updatesDir.mkdirs()
            val targetFile = File(updatesDir, "update.apk")
            val tempFile = File(updatesDir, "update.apk.tmp")
            if (tempFile.exists()) tempFile.delete()

            try {
                val req = Request.Builder()
                    .url(downloadUrl)
                    .header("User-Agent", "MusicPlayerPersonal-Android")
                    .build()

                var downloaded = 0L
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body ?: return@withContext null
                    val total = body.contentLength().takeIf { it > 0L } ?: expectedSizeBytes
                    var lastReportedMs = 0L
                    var lastReportedPct = -1

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buf = ByteArray(16 * 1024)
                            var read: Int
                            while (input.read(buf).also { read = it } != -1) {
                                coroutineContext.ensureActive()
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (total > 0L) {
                                    val frac = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    val pct = (frac * 100f).toInt()
                                    if (pct != lastReportedPct && (now - lastReportedMs >= 100L || pct >= 100)) {
                                        lastReportedPct = pct
                                        lastReportedMs = now
                                        onProgress(frac)
                                    }
                                } else if (now - lastReportedMs >= 200L) {
                                    lastReportedMs = now
                                    onProgress(0f)
                                }
                            }
                            output.flush()
                        }
                    }
                }

                val sizeValid = tempFile.exists() &&
                    tempFile.length() > 100_000L &&
                    (expectedSizeBytes <= 0L || downloaded >= (expectedSizeBytes * 9L) / 10L)
                if (!sizeValid) {
                    tempFile.delete()
                    return@withContext null
                }
                if (targetFile.exists()) targetFile.delete()
                if (tempFile.renameTo(targetFile)) {
                    onProgress(1f)
                    targetFile
                } else {
                    tempFile.delete()
                    null
                }
            } catch (e: CancellationException) {
                runCatching { tempFile.delete() }
                throw e
            } catch (e: Exception) {
                runCatching { tempFile.delete() }
                Log.e(TAG, "Failed to download update APK: ${e.message}")
                null
            }
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch APK installer: ${e.message}")
            false
        }
    }

    private data class ParsedVersion(val core: List<Int>, val preRelease: String?)

    private fun parseVersion(raw: String): ParsedVersion? {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+').trim()
        if (cleaned.isEmpty()) return null
        val dashIdx = cleaned.indexOf('-')
        val corePart = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val prePart = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).takeIf { it.isNotBlank() } else null
        val coreNums = corePart.split(".").map { seg ->
            seg.takeWhile { it.isDigit() }.toIntOrNull() ?: return null
        }
        if (coreNums.isEmpty()) return null
        return ParsedVersion(core = coreNums, preRelease = prePart)
    }

    private fun comparePreRelease(remote: String, current: String): Int {
        val rTokens = remote.split(".", "-", "_")
        val cTokens = current.split(".", "-", "_")
        val maxLen = maxOf(rTokens.size, cTokens.size)
        for (i in 0 until maxLen) {
            val r = rTokens.getOrNull(i) ?: return -1
            val c = cTokens.getOrNull(i) ?: return 1
            val rNum = r.toIntOrNull()
            val cNum = c.toIntOrNull()
            val cmp = when {
                rNum != null && cNum != null -> rNum.compareTo(cNum)
                rNum != null -> -1
                cNum != null -> 1
                else -> r.compareTo(c, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    internal fun isNewerVersion(remote: String, current: String): Boolean {
        val r = parseVersion(remote) ?: return false
        val c = parseVersion(current) ?: return false
        val maxLen = maxOf(r.core.size, c.core.size)
        for (i in 0 until maxLen) {
            val rNum = r.core.getOrElse(i) { 0 }
            val cNum = c.core.getOrElse(i) { 0 }
            if (rNum > cNum) return true
            if (rNum < cNum) return false
        }
        return when {
            r.preRelease == null && c.preRelease != null -> true
            r.preRelease != null && c.preRelease == null -> false
            r.preRelease != null && c.preRelease != null -> comparePreRelease(r.preRelease, c.preRelease) > 0
            else -> false
        }
    }
}
