package com.musicplayer.android

import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MusicPlayerApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        com.musicplayer.android.ui.theme.AppAppearanceStore.init(this)
        com.musicplayer.android.core.audio.UnplayableTrackRegistry.init(this)

        // L1 FIX: Global uncaught exception logging to preserve crash diagnostics
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e("MusicPlayerApp", "Uncaught exception on thread ${thread.name}", throwable)
            defaultHandler?.uncaughtException(thread, throwable)
        }

        // Core Optimization: Warm up client-side YouTube extractor & clean temp artifacts on IO thread
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            com.musicplayer.android.core.audio.AudioCacheManager.cleanupOrphanTmpFiles(this@MusicPlayerApp)
            com.musicplayer.android.core.network.AppUpdateManager.cleanupOldUpdateApk(this@MusicPlayerApp)
            com.musicplayer.android.core.audio.YouTubeExtractorService.init()
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .allowRgb565(true)
            .crossfade(false)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.14)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(32L * 1024 * 1024)
                    .build()
            }
            .components {
                add(com.musicplayer.android.core.audio.AudioArtworkFetcher.Factory(this@MusicPlayerApp))
            }
            .respectCacheHeaders(false)
            .build()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            try {
                Coil.imageLoader(this).memoryCache?.clear()
                com.musicplayer.android.core.audio.AudioArtworkFetcher.clearCache()
                com.musicplayer.android.core.audio.YouTubeExtractorService.trimMemory()
                com.musicplayer.android.core.audio.AutoplayService.clearCache()
            } catch (_: Throwable) {
                // Non-fatal
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        try {
            Coil.imageLoader(this).memoryCache?.clear()
            com.musicplayer.android.core.audio.AudioArtworkFetcher.clearCache()
            com.musicplayer.android.core.audio.YouTubeExtractorService.trimMemory()
            com.musicplayer.android.core.audio.AutoplayService.clearCache()
        } catch (_: Throwable) {
            // Non-fatal
        }
    }
}
