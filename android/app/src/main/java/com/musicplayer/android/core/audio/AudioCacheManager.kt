package com.musicplayer.android.core.audio

import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Manages ExoPlayer SimpleCache for caching online audio streams and tracks locally.
 */
@OptIn(UnstableApi::class)
object AudioCacheManager {
    private const val PREFS_NAME = "music_player_cache_prefs"
    private const val KEY_MAX_CACHE_MB = "max_cache_mb"
    const val DEFAULT_CACHE_LIMIT_MB = 128
    val CACHE_LIMIT_OPTIONS_MB = listOf(50, 128, 256)

    private var simpleCache: SimpleCache? = null
    private var activeCacheDir: File? = null

    fun getMaxCacheLimitMb(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getInt(KEY_MAX_CACHE_MB, DEFAULT_CACHE_LIMIT_MB)
        return if (stored in CACHE_LIMIT_OPTIONS_MB) stored else DEFAULT_CACHE_LIMIT_MB
    }

    fun setMaxCacheLimitMb(context: Context, limitMb: Int) {
        val safeMb = if (limitMb in CACHE_LIMIT_OPTIONS_MB) limitMb else DEFAULT_CACHE_LIMIT_MB
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_MAX_CACHE_MB, safeMb).apply()
    }

    fun getOfflineTracksSizeBytes(context: Context): Long {
        val appContext = context.applicationContext
        return try {
            val dirs = buildList {
                add(TrackDownloadManager.getOfflineTracksDirectory(appContext))
                add(TrackDownloadManager.getOfflineCoversDirectory(appContext))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let { add(it) }
                }
            }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }

            dirs.sumOf { dir ->
                if (dir.exists()) {
                    dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.sumOf { it.length() }
                } else 0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    fun cleanupOrphanTmpFiles(context: Context) {
        val appContext = context.applicationContext
        try {
            TrackDownloadManager.cleanupOrphanTempFiles(appContext)
            AndroidAudioEnvelopeReader.cleanupOrphanScanFiles(appContext)
        } catch (_: Throwable) {
            // Non-fatal
        }
    }

    @Synchronized
    fun getCache(context: Context): SimpleCache {
        val appContext = context.applicationContext
        if (simpleCache == null) {
            val cacheDir = File(appContext.cacheDir, "media_cache")
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val maxCacheBytes = getMaxCacheLimitMb(appContext).toLong() * 1024L * 1024L
            val evictor = LeastRecentlyUsedCacheEvictor(maxCacheBytes)
            val databaseProvider = StandaloneDatabaseProvider(appContext)
            try {
                simpleCache = SimpleCache(cacheDir, evictor, databaseProvider)
                activeCacheDir = cacheDir
            } catch (e: Exception) {
                e.printStackTrace()
                if (SimpleCache.isCacheFolderLocked(cacheDir)) {
                    val altCacheDir = File(appContext.cacheDir, "media_cache_alt")
                    if (!altCacheDir.exists()) altCacheDir.mkdirs()
                    simpleCache = SimpleCache(altCacheDir, evictor, databaseProvider)
                    activeCacheDir = altCacheDir
                } else {
                    throw e
                }
            }
        }
        return simpleCache!!
    }

    fun buildCacheDataSourceFactory(context: Context): DataSource.Factory {
        val appContext = context.applicationContext
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)

        val defaultDataSourceFactory = DefaultDataSource.Factory(appContext, httpDataSourceFactory)

        return CacheDataSource.Factory()
            .setCache(getCache(appContext))
            .setUpstreamDataSourceFactory(defaultDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun isTrackCached(context: Context, audioUrl: String): Boolean {
        return try {
            val cache = getCache(context.applicationContext)
            cache.getCachedSpans(audioUrl).isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    private fun dirSizeBytes(dir: File): Long =
        if (dir.exists()) dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L

    fun getCacheSizeBytes(context: Context): Long {
        val appContext = context.applicationContext
        val primaryDir = File(appContext.cacheDir, "media_cache")
        val altDir = File(appContext.cacheDir, "media_cache_alt")
        return try {
            val cache = simpleCache
            if (cache != null) {
                val inactiveDir = if (activeCacheDir?.name == "media_cache_alt") primaryDir else altDir
                cache.cacheSpace.coerceAtLeast(0L) + dirSizeBytes(inactiveDir)
            } else {
                dirSizeBytes(primaryDir) + dirSizeBytes(altDir)
            }
        } catch (_: Exception) {
            dirSizeBytes(primaryDir) + dirSizeBytes(altDir)
        }
    }

    @Synchronized
    fun clearCache(context: Context) {
        val appContext = context.applicationContext
        val primaryDir = File(appContext.cacheDir, "media_cache")
        val altDir = File(appContext.cacheDir, "media_cache_alt")
        try {
            val cache = simpleCache
            if (cache != null) {
                val keys = cache.keys.toList()  // snapshot to avoid concurrent modification
                for (key in keys) {
                    try { cache.removeResource(key) } catch (e: Exception) { e.printStackTrace() }
                }
                // Only remove the inactive folder; deleting activeCacheDir corrupts the open SimpleCache
                val inactiveDir = if (activeCacheDir?.name == "media_cache_alt") primaryDir else altDir
                if (inactiveDir.exists()) inactiveDir.deleteRecursively()
            } else {
                if (primaryDir.exists()) primaryDir.deleteRecursively()
                if (altDir.exists()) altDir.deleteRecursively()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @Synchronized
    fun evictKey(context: Context, key: String) {
        if (key.isBlank()) return
        runCatching {
            val cache = getCache(context.applicationContext)
            cache.removeResource(key)
        }
    }

    @Synchronized
    fun evictSoundCloudPoisonedCache(context: Context) {
        runCatching {
            val cache = getCache(context.applicationContext)
            val scKeys = cache.keys.filter { it.startsWith("soundcloud_") }
            for (key in scKeys) {
                runCatching { cache.removeResource(key) }
            }
        }
    }

    @Synchronized
    fun releaseCache() {
        simpleCache?.release()
        simpleCache = null
        activeCacheDir = null
    }
}
