package com.musicplayer.android.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.widget.RemoteViews
import androidx.compose.ui.graphics.luminance
import coil.Coil
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.musicplayer.android.MainActivity
import com.musicplayer.android.R
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.MusicPlayerService
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.core.audio.TrackDownloadManager
import com.musicplayer.android.core.database.AppDatabase
import com.musicplayer.android.core.database.FavoriteTrackEntity
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.ui.theme.AppAppearanceStore
import com.musicplayer.android.ui.theme.LIGHT_MODE_LUMINANCE_THRESHOLD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * 2x1 Compact Home Screen Music Widget.
 */
class MusicWidgetCompactProvider : MusicWidgetProvider() {
    override val fixedLayoutRes: Int = R.layout.widget_music_compact
}

/**
 * 4x2 Card Home Screen Music Widget.
 */
class MusicWidgetCardProvider : MusicWidgetProvider() {
    override val fixedLayoutRes: Int = R.layout.widget_music_xlarge
}

/**
 * Base Home Screen Music Widget provider (defaults to 4x1 Bar layout).
 * Shared like/legacy broadcast actions route to this receiver; playback buttons
 * launch [MusicPlayerService] directly via [PendingIntent.getForegroundService]
 * so cold-start control works reliably on Android 12–14 / MIUI.
 */
open class MusicWidgetProvider : AppWidgetProvider() {

    protected open val fixedLayoutRes: Int = R.layout.widget_music_player

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        AppAppearanceStore.init(context)
        val pendingResult = goAsync()
        try {
            val appCtx = context.applicationContext
            val targets = listOf(fixedLayoutRes to appWidgetIds)
            val startedAsync = refreshWidgetTargets(
                appCtx = appCtx,
                manager = appWidgetManager,
                targets = targets,
                forceReloadArtwork = true,
                onAsyncFinished = { pendingResult.finish() }
            )
            if (!startedAsync) {
                pendingResult.finish()
            }
        } catch (_: Throwable) {
            pendingResult.finish()
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        AppAppearanceStore.init(context)
        val pendingResult = goAsync()
        try {
            val startedAsync = refreshWidgetTargets(
                appCtx = context.applicationContext,
                manager = appWidgetManager,
                targets = listOf(fixedLayoutRes to intArrayOf(appWidgetId)),
                onAsyncFinished = { pendingResult.finish() }
            )
            if (!startedAsync) {
                pendingResult.finish()
            }
        } catch (_: Throwable) {
            pendingResult.finish()
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_PLAY_PAUSE -> sendServiceAction(context, MusicPlayerService.ACTION_WIDGET_PLAY_PAUSE)
            ACTION_NEXT -> sendServiceAction(context, MusicPlayerService.ACTION_WIDGET_NEXT)
            ACTION_PREV -> sendServiceAction(context, MusicPlayerService.ACTION_WIDGET_PREV)
            ACTION_TOGGLE_SHUFFLE -> sendServiceAction(context, MusicPlayerService.ACTION_WIDGET_SHUFFLE)
            ACTION_TOGGLE_REPEAT -> sendServiceAction(context, MusicPlayerService.ACTION_WIDGET_REPEAT)
            ACTION_TOGGLE_LIKE -> handleToggleLike(context)
        }
    }

    private fun handleToggleLike(context: Context) {
        val pendingResult = goAsync()
        val appCtx = context.applicationContext
        val sp = appCtx.getSharedPreferences(PREFS_WIDGET, Context.MODE_PRIVATE)
        val trackId = sp.getString(KEY_TRACK_ID, null)
        if (trackId.isNullOrBlank()) {
            pendingResult.finish()
            return
        }
        val title = sp.getString(KEY_TITLE, "") ?: ""
        val artist = sp.getString(KEY_ARTIST, "") ?: ""
        val artwork = sp.getString(KEY_ARTWORK, null)
        val audioUrl = sp.getString(KEY_AUDIO_URL, "") ?: ""

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = AppDatabase.getDatabase(appCtx).favoriteTrackDao()
                val exists = dao.isFavorite(trackId).first()
                val nowFav = if (exists) {
                    dao.deleteFavorite(trackId)
                    false
                } else {
                    dao.insertFavorite(
                        FavoriteTrackEntity(
                            id = trackId,
                            title = title,
                            artist = artist,
                            audioUrl = audioUrl,
                            artworkUrl = artwork,
                            durationMs = 0L
                        )
                    )
                    true
                }
                val latest = readSnapshot(appCtx)
                if (latest.trackId == trackId) {
                    sp.edit().putBoolean(KEY_FAVORITE, nowFav).apply()
                    updateAllPlacedWidgets(appCtx)
                }
            } catch (_: Throwable) {
                // Non-fatal
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun sendServiceAction(context: Context, serviceAction: String) {
        val active = MusicPlayerService.activeInstance
        if (active != null) {
            active.handleWidgetAction(serviceAction)
            return
        }
        val svc = Intent(context, MusicPlayerService::class.java).apply { action = serviceAction }
        try {
            androidx.core.content.ContextCompat.startForegroundService(context, svc)
            return
        } catch (_: Throwable) {
            try {
                context.startService(svc)
                return
            } catch (_: Throwable) {
                // Fall back to media key event
            }
        }
        val keyCode = when (serviceAction) {
            MusicPlayerService.ACTION_WIDGET_PLAY_PAUSE -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            MusicPlayerService.ACTION_WIDGET_NEXT -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
            MusicPlayerService.ACTION_WIDGET_PREV -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> null
        }
        if (keyCode != null) {
            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                am?.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode))
                am?.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode))
            } catch (_: Throwable) {
                // Non-fatal
            }
        }
    }

    private data class WidgetSnapshot(
        val trackId: String?,
        val title: String,
        val artist: String,
        val audioUrl: String?,
        val artworkUrl: String?,
        val isPlaying: Boolean,
        val isFavorite: Boolean,
        val progressPercent: Int,
        val isShuffle: Boolean,
        val repeatMode: Int,
        val isLiveStream: Boolean
    ) {
        val artworkCacheKey: String
            get() = "${trackId.orEmpty()}|${artworkUrl.orEmpty()}|${audioUrl.orEmpty()}"
    }

    companion object {
        private const val PREFS_WIDGET = "music_player_widget_state"
        private const val KEY_TRACK_ID = "track_id"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_AUDIO_URL = "audio_url"
        private const val KEY_ARTWORK = "artwork"
        private const val KEY_PLAYING = "playing"
        private const val KEY_FAVORITE = "favorite"
        private const val KEY_PROGRESS = "progress"
        private const val KEY_SHUFFLE = "shuffle"
        private const val KEY_REPEAT = "repeat"
        private const val KEY_IS_LIVE = "is_live"

        private const val ARTWORK_PX = 192
        private const val ARTWORK_RADIUS_PX = 28f
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        const val ACTION_PLAY_PAUSE = "com.musicplayer.android.widget.PLAY_PAUSE"
        const val ACTION_NEXT = "com.musicplayer.android.widget.NEXT"
        const val ACTION_PREV = "com.musicplayer.android.widget.PREV"
        const val ACTION_TOGGLE_LIKE = "com.musicplayer.android.widget.TOGGLE_LIKE"
        const val ACTION_TOGGLE_SHUFFLE = "com.musicplayer.android.widget.TOGGLE_SHUFFLE"
        const val ACTION_TOGGLE_REPEAT = "com.musicplayer.android.widget.TOGGLE_REPEAT"

        private val ALL_PROVIDERS = listOf(
            MusicWidgetCompactProvider::class.java to R.layout.widget_music_compact,
            MusicWidgetProvider::class.java to R.layout.widget_music_player,
            MusicWidgetCardProvider::class.java to R.layout.widget_music_xlarge
        )

        @Volatile
        private var cachedArtworkKey: String? = null

        @Volatile
        private var cachedArtworkBitmap: Bitmap? = null

        @Volatile
        private var lastFailedArtworkKey: String? = null

        @Volatile
        private var lastFailedArtworkTimeMs: Long = 0L

        @Volatile
        private var inFlightArtworkKey: String? = null

        private const val ARTWORK_RETRY_COOLDOWN_MS = 30_000L

        fun hasAnyWidgets(context: Context): Boolean {
            return runCatching {
                val appCtx = context.applicationContext
                val manager = AppWidgetManager.getInstance(appCtx)
                ALL_PROVIDERS.any { (cls, _) ->
                    manager.getAppWidgetIds(ComponentName(appCtx, cls)).isNotEmpty()
                }
            }.getOrDefault(false)
        }

        fun refreshTheme(context: Context) {
            runCatching {
                updateAllPlacedWidgets(context.applicationContext)
            }
        }

        fun updateShuffleState(context: Context, enabled: Boolean) {
            runCatching {
                val appCtx = context.applicationContext
                appCtx.getSharedPreferences(PREFS_WIDGET, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_SHUFFLE, enabled)
                    .apply()
                updateAllPlacedWidgets(appCtx)
            }
        }

        fun updatePlaybackControlsState(context: Context, isShuffle: Boolean, repeatMode: Int) {
            runCatching {
                val appCtx = context.applicationContext
                appCtx.getSharedPreferences(PREFS_WIDGET, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_SHUFFLE, isShuffle)
                    .putInt(KEY_REPEAT, repeatMode)
                    .apply()
                updateAllPlacedWidgets(appCtx)
            }
        }

        fun updateWidgetState(
            context: Context,
            trackId: String?,
            title: String,
            artist: String,
            artworkUrl: String?,
            isPlaying: Boolean,
            isFavorite: Boolean,
            progressPercent: Int = 0,
            audioUrl: String? = null,
            isShuffle: Boolean? = null,
            repeatMode: Int? = null,
            isLiveStream: Boolean = false
        ) {
            val appCtx = context.applicationContext
            val sp = appCtx.getSharedPreferences(PREFS_WIDGET, Context.MODE_PRIVATE)
            val prevTrackId = sp.getString(KEY_TRACK_ID, null)
            sp.edit().apply {
                putString(KEY_TRACK_ID, trackId)
                putString(KEY_TITLE, title)
                putString(KEY_ARTIST, artist)
                putString(KEY_ARTWORK, artworkUrl)
                if (!audioUrl.isNullOrBlank()) {
                    putString(KEY_AUDIO_URL, audioUrl)
                } else if (prevTrackId != trackId) {
                    remove(KEY_AUDIO_URL)
                }
                putBoolean(KEY_PLAYING, isPlaying)
                putBoolean(KEY_FAVORITE, isFavorite)
                putInt(KEY_PROGRESS, progressPercent.coerceIn(0, 100))
                if (isShuffle != null) putBoolean(KEY_SHUFFLE, isShuffle)
                if (repeatMode != null) putInt(KEY_REPEAT, repeatMode)
                putBoolean(KEY_IS_LIVE, isLiveStream)
                apply()
            }
            updateAllPlacedWidgets(appCtx)
        }

        private fun collectAllPlacedTargets(appCtx: Context, manager: AppWidgetManager): List<Pair<Int, IntArray>> {
            return ALL_PROVIDERS.mapNotNull { (cls, layoutRes) ->
                val ids = manager.getAppWidgetIds(ComponentName(appCtx, cls))
                if (ids.isEmpty()) null else layoutRes to ids
            }
        }

        private fun updateAllPlacedWidgets(appCtx: Context) {
            val manager = AppWidgetManager.getInstance(appCtx)
            val targets = collectAllPlacedTargets(appCtx, manager)
            if (targets.isEmpty()) return
            AppAppearanceStore.init(appCtx)
            refreshWidgetTargets(appCtx, manager, targets)
        }

        private fun readSnapshot(context: Context): WidgetSnapshot {
            val sp = context.applicationContext.getSharedPreferences(PREFS_WIDGET, Context.MODE_PRIVATE)
            return WidgetSnapshot(
                trackId = sp.getString(KEY_TRACK_ID, null),
                title = sp.getString(KEY_TITLE, context.getString(R.string.app_name))
                    ?: context.getString(R.string.app_name),
                artist = sp.getString(KEY_ARTIST, "Натисніть, щоб слухати") ?: "",
                audioUrl = sp.getString(KEY_AUDIO_URL, null),
                artworkUrl = sp.getString(KEY_ARTWORK, null),
                isPlaying = sp.getBoolean(KEY_PLAYING, false),
                isFavorite = sp.getBoolean(KEY_FAVORITE, false),
                progressPercent = sp.getInt(KEY_PROGRESS, 0).coerceIn(0, 100),
                isShuffle = sp.getBoolean(KEY_SHUFFLE, false),
                repeatMode = sp.getInt(KEY_REPEAT, PlaybackState.REPEAT_MODE_OFF),
                isLiveStream = sp.getBoolean(KEY_IS_LIVE, false)
            )
        }

        private fun refreshWidgetTargets(
            appCtx: Context,
            manager: AppWidgetManager,
            targets: List<Pair<Int, IntArray>>,
            forceReloadArtwork: Boolean = false,
            onAsyncFinished: (() -> Unit)? = null
        ): Boolean {
            val snapshot = readSnapshot(appCtx)
            val cacheKey = snapshot.artworkCacheKey
            val cachedBmp = if (cachedArtworkKey == cacheKey) cachedArtworkBitmap else null
            val initialBitmap = cachedBmp ?: createFallbackArtworkBitmap(
                seedKey = snapshot.trackId ?: snapshot.title,
                isLiveStream = snapshot.isLiveStream
            )

            // Push fresh RemoteViews immediately so text & controls update without delay
            pushRemoteViews(appCtx, manager, targets, snapshot, initialBitmap)

            val now = System.currentTimeMillis()
            val isCoolingDown = !forceReloadArtwork &&
                lastFailedArtworkKey == cacheKey &&
                (now - lastFailedArtworkTimeMs) < ARTWORK_RETRY_COOLDOWN_MS

            val shouldAttemptLoad = cachedBmp == null &&
                !isCoolingDown &&
                inFlightArtworkKey != cacheKey &&
                (!snapshot.artworkUrl.isNullOrBlank() ||
                    !snapshot.audioUrl.isNullOrBlank() ||
                    !snapshot.trackId.isNullOrBlank())

            if (shouldAttemptLoad) {
                inFlightArtworkKey = cacheKey
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val loaded = withTimeoutOrNull(6_500L) {
                            loadArtworkBitmap(
                                appCtx = appCtx,
                                trackId = snapshot.trackId,
                                title = snapshot.title,
                                artist = snapshot.artist,
                                artworkUrl = snapshot.artworkUrl,
                                audioUrl = snapshot.audioUrl
                            )
                        }
                        if (loaded != null) {
                            cachedArtworkKey = cacheKey
                            cachedArtworkBitmap = loaded
                            lastFailedArtworkKey = null
                            val latest = readSnapshot(appCtx)
                            if (latest.artworkCacheKey == cacheKey) {
                                val allTargets = collectAllPlacedTargets(appCtx, manager)
                                pushRemoteViews(appCtx, manager, allTargets, latest, loaded)
                            }
                        } else {
                            lastFailedArtworkKey = cacheKey
                            lastFailedArtworkTimeMs = System.currentTimeMillis()
                        }
                    } finally {
                        if (inFlightArtworkKey == cacheKey) {
                            inFlightArtworkKey = null
                        }
                        onAsyncFinished?.invoke()
                    }
                }
                return true
            }
            return false
        }

        private fun pushRemoteViews(
            context: Context,
            manager: AppWidgetManager,
            targets: List<Pair<Int, IntArray>>,
            snapshot: WidgetSnapshot,
            artworkBitmap: Bitmap
        ) {
            targets.forEach { (layoutRes, ids) ->
                ids.forEach { widgetId ->
                    val freshViews = buildRemoteViews(context, layoutRes, snapshot, artworkBitmap)
                    manager.updateAppWidget(widgetId, freshViews)
                }
            }
        }

        private fun buildRemoteViews(
            context: Context,
            layoutRes: Int,
            snapshot: WidgetSnapshot,
            artworkBitmap: Bitmap
        ): RemoteViews {
            val isLight = AppAppearanceStore.effectiveBackgroundColor.luminance() > LIGHT_MODE_LUMINANCE_THRESHOLD
            val views = RemoteViews(context.packageName, layoutRes)

            views.setInt(
                R.id.widget_root,
                "setBackgroundResource",
                if (isLight) R.drawable.widget_bg_light else R.drawable.widget_bg
            )

            if (layoutRes != R.layout.widget_music_compact) {
                views.setTextViewText(R.id.widget_title, snapshot.title)
                views.setTextViewText(R.id.widget_artist, snapshot.artist)
                views.setTextColor(
                    R.id.widget_title,
                    if (isLight) 0xFF1B1917.toInt() else 0xFFF3EFE6.toInt()
                )
                views.setTextColor(
                    R.id.widget_artist,
                    if (isLight) 0xFF5D564E.toInt() else 0xFFA09E97.toInt()
                )
                views.setImageViewResource(
                    R.id.widget_btn_like,
                    when {
                        snapshot.isFavorite && isLight -> R.drawable.ic_widget_heart_filled_dark
                        snapshot.isFavorite -> R.drawable.ic_widget_heart_filled
                        isLight -> R.drawable.ic_widget_heart_outline_dark
                        else -> R.drawable.ic_widget_heart_outline
                    }
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_like,
                    broadcastPending(context, ACTION_TOGGLE_LIKE, 3)
                )
                views.setViewVisibility(
                    R.id.widget_progress,
                    if (snapshot.isLiveStream) android.view.View.GONE else android.view.View.VISIBLE
                )
                views.setProgressBar(R.id.widget_progress, 100, snapshot.progressPercent, false)
                views.setImageViewResource(
                    R.id.widget_btn_prev,
                    if (isLight) R.drawable.ic_widget_prev_dark else R.drawable.ic_widget_prev
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_prev,
                    servicePendingIntent(context, MusicPlayerService.ACTION_WIDGET_PREV, 14)
                )
            }

            if (layoutRes == R.layout.widget_music_xlarge) {
                views.setTextViewText(
                    R.id.widget_status,
                    when {
                        snapshot.isLiveStream && snapshot.isPlaying -> "ПРЯМИЙ ЕФІР"
                        snapshot.isPlaying -> "ЗАРАЗ ГРАЄ"
                        else -> "НА ПАУЗІ"
                    }
                )
                views.setTextColor(
                    R.id.widget_status,
                    if (isLight) 0xFF9C5B2C.toInt() else 0xFFE5955D.toInt()
                )
                views.setImageViewResource(
                    R.id.widget_btn_shuffle,
                    when {
                        snapshot.isShuffle && isLight -> R.drawable.ic_widget_shuffle_on_dark
                        snapshot.isShuffle -> R.drawable.ic_widget_shuffle_on
                        isLight -> R.drawable.ic_widget_shuffle_off_dark
                        else -> R.drawable.ic_widget_shuffle_off
                    }
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_shuffle,
                    servicePendingIntent(context, MusicPlayerService.ACTION_WIDGET_SHUFFLE, 15)
                )
                views.setImageViewResource(
                    R.id.widget_btn_repeat,
                    when (snapshot.repeatMode) {
                        PlaybackState.REPEAT_MODE_ONE -> if (isLight) R.drawable.ic_widget_repeat_one_dark else R.drawable.ic_widget_repeat_one
                        PlaybackState.REPEAT_MODE_ALL -> if (isLight) R.drawable.ic_widget_repeat_all_dark else R.drawable.ic_widget_repeat_all
                        else -> if (isLight) R.drawable.ic_widget_repeat_off_dark else R.drawable.ic_widget_repeat_off
                    }
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_repeat,
                    servicePendingIntent(context, MusicPlayerService.ACTION_WIDGET_REPEAT, 16)
                )
            }

            views.setImageViewResource(
                R.id.widget_btn_next,
                if (isLight) R.drawable.ic_widget_next_dark else R.drawable.ic_widget_next
            )
            views.setInt(
                R.id.widget_btn_play_pause,
                "setBackgroundResource",
                if (isLight) R.drawable.widget_play_btn_bg_dark else R.drawable.widget_play_btn_bg
            )
            views.setImageViewResource(
                R.id.widget_btn_play_pause,
                when {
                    snapshot.isPlaying && isLight -> R.drawable.ic_widget_pause_light
                    snapshot.isPlaying -> R.drawable.ic_widget_pause
                    isLight -> R.drawable.ic_widget_play_light
                    else -> R.drawable.ic_widget_play
                }
            )

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val openAppPending = PendingIntent.getActivity(
                context,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openAppPending)
            views.setOnClickPendingIntent(
                R.id.widget_btn_play_pause,
                servicePendingIntent(context, MusicPlayerService.ACTION_WIDGET_PLAY_PAUSE, 11)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_next,
                servicePendingIntent(context, MusicPlayerService.ACTION_WIDGET_NEXT, 12)
            )
            views.setImageViewBitmap(R.id.widget_artwork, artworkBitmap)
            return views
        }

        private fun isRealArtworkBitmap(bmp: Bitmap?): Boolean {
            return bmp != null &&
                bmp.width > 4 &&
                bmp.height > 4 &&
                bmp.config != Bitmap.Config.ALPHA_8
        }

        private fun toWidgetArtwork(bmp: Bitmap): Bitmap {
            val square = centerCropSquare(bmp, ARTWORK_PX)
            return roundBitmapCorners(square, ARTWORK_RADIUS_PX)
        }

        private fun computeInSampleSize(outW: Int, outH: Int, reqPx: Int): Int {
            var inSample = 1
            if (outH > reqPx || outW > reqPx) {
                val halfH = outH / 2
                val halfW = outW / 2
                while ((halfH / inSample) >= reqPx && (halfW / inSample) >= reqPx) {
                    inSample *= 2
                }
            }
            return inSample
        }

        private fun decodeSampledFile(path: String, reqPx: Int = 256): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeFile(path, opts)
        }

        private fun decodeSampledBytes(bytes: ByteArray, reqPx: Int = 256): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }

        private fun decodeFileBitmap(pathOrUri: String): Bitmap? {
            return try {
                val file = TrackDownloadManager.resolveLocalFileFromUriString(pathOrUri) ?: return null
                if (!file.exists() || file.length() <= 500L) return null
                val decoded = decodeSampledFile(file.absolutePath)
                if (isRealArtworkBitmap(decoded)) decoded else null
            } catch (_: Throwable) {
                null
            }
        }

        private fun decodeContentUriBitmap(context: Context, uriStr: String): Bitmap? {
            val uri = try {
                Uri.parse(uriStr)
            } catch (_: Throwable) {
                return null
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !uriStr.contains("albumart")) {
                try {
                    val thumb = context.contentResolver.loadThumbnail(uri, Size(256, 256), null)
                    if (isRealArtworkBitmap(thumb)) return thumb
                } catch (_: Throwable) {
                }
            }
            if (uriStr.contains("albumart")) {
                try {
                    val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                    if (isRealArtworkBitmap(decoded)) return decoded
                } catch (_: Throwable) {
                }
            }
            return extractEmbeddedBitmap(context, uriStr)
        }

        private fun extractEmbeddedBitmap(context: Context, source: String): Bitmap? {
            val retriever = MediaMetadataRetriever()
            return try {
                if (source.startsWith("/")) {
                    retriever.setDataSource(source)
                } else {
                    retriever.setDataSource(context.applicationContext, Uri.parse(source))
                }
                val embedded = retriever.embeddedPicture
                if (embedded != null && embedded.isNotEmpty()) {
                    val decoded = decodeSampledBytes(embedded)
                    if (isRealArtworkBitmap(decoded)) decoded else null
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            } finally {
                try {
                    retriever.release()
                } catch (_: Throwable) {
                }
            }
        }

        private suspend fun fetchRemoteBitmap(appCtx: Context, candidates: List<String>): Bitmap? {
            val client = NetworkClient.getExternalOkHttpClient(appCtx).newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            for (url in candidates) {
                if (!url.startsWith("http://") && !url.startsWith("https://")) continue
                try {
                    val req = ImageRequest.Builder(appCtx)
                        .data(url)
                        .size(256)
                        .allowHardware(false)
                        .build()
                    val res = Coil.imageLoader(appCtx).execute(req)
                    if (res is ErrorResult) {
                        val msg = res.throwable.message.orEmpty()
                        if (msg.contains("404") || msg.contains("410")) {
                            continue
                        }
                    }
                    val bmp = ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                    if (isRealArtworkBitmap(bmp)) return bmp
                } catch (_: Throwable) {
                }
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val bytes = resp.body?.bytes() ?: return@use
                        if (bytes.size <= 500) return@use
                        val decoded = decodeSampledBytes(bytes)
                        if (isRealArtworkBitmap(decoded)) return decoded
                    }
                } catch (_: Throwable) {
                }
            }
            return null
        }

        private suspend fun loadArtworkBitmap(
            appCtx: Context,
            trackId: String?,
            title: String,
            artist: String,
            artworkUrl: String?,
            audioUrl: String?
        ): Bitmap? {
            // 1. Direct local file artwork
            if (!artworkUrl.isNullOrBlank() && (artworkUrl.startsWith("file://") || artworkUrl.startsWith("/"))) {
                decodeFileBitmap(artworkUrl)?.let { return toWidgetArtwork(it) }
            }

            // 2. Offline cover cached by TrackDownloadManager
            if (!trackId.isNullOrBlank()) {
                TrackDownloadManager.findOfflineCoverFile(appCtx, trackId)?.let { coverFile ->
                    decodeFileBitmap(coverFile.absolutePath)?.let { return toWidgetArtwork(it) }
                }
            }

            // 3. For local_* MediaStore tracks, check matched CachedTrackEntity in Room
            if (trackId?.startsWith("local_") == true) {
                val cachedMatch = runCatching {
                    val probe = AudioTrack(
                        id = trackId,
                        title = title,
                        artist = artist,
                        audioUrl = audioUrl.orEmpty(),
                        artworkUrl = artworkUrl,
                        isLocal = true
                    )
                    AppDatabase.getDatabase(appCtx).cachedTrackDao().getDownloadedTracksSync()
                        .filter { it.hasValidDownloadedFile() }
                        .firstOrNull { TrackDownloadManager.doesCachedEntityMatchLocalTrack(it, probe) }
                }.getOrNull()
                if (cachedMatch != null) {
                    TrackDownloadManager.findOfflineCoverFile(appCtx, cachedMatch.id)?.let { coverFile ->
                        decodeFileBitmap(coverFile.absolutePath)?.let { return toWidgetArtwork(it) }
                    }
                    val matchArt = cachedMatch.artworkUrl
                    if (!matchArt.isNullOrBlank() && (matchArt.startsWith("file://") || matchArt.startsWith("/"))) {
                        decodeFileBitmap(matchArt)?.let { return toWidgetArtwork(it) }
                    }
                    val remoteCandidates = TrackDownloadManager.buildArtworkDownloadCandidates(cachedMatch.id, matchArt)
                        .filter { it.startsWith("http://") || it.startsWith("https://") }
                    if (remoteCandidates.isNotEmpty()) {
                        fetchRemoteBitmap(appCtx, remoteCandidates)?.let { return toWidgetArtwork(it) }
                    }
                }
            }

            // 4. MediaStore content:// artwork or embedded ID3 picture
            if (!artworkUrl.isNullOrBlank() && artworkUrl.startsWith("content://")) {
                decodeContentUriBitmap(appCtx, artworkUrl)?.let { return toWidgetArtwork(it) }
            }
            if (!audioUrl.isNullOrBlank() &&
                (audioUrl.startsWith("content://") || audioUrl.startsWith("file://") || audioUrl.startsWith("/"))
            ) {
                val embedded = if (audioUrl.startsWith("content://")) {
                    decodeContentUriBitmap(appCtx, audioUrl)
                } else {
                    extractEmbeddedBitmap(appCtx, audioUrl)
                }
                embedded?.let { return toWidgetArtwork(it) }
            }

            // 5. Remote artwork URL (plus YouTube thumbnail fallback even when artworkUrl is empty)
            val remoteCandidates = TrackDownloadManager.buildArtworkDownloadCandidates(
                trackId = trackId.orEmpty(),
                artworkUrl = artworkUrl
            ).filter { it.startsWith("http://") || it.startsWith("https://") }
            if (remoteCandidates.isNotEmpty()) {
                fetchRemoteBitmap(appCtx, remoteCandidates)?.let { return toWidgetArtwork(it) }
            }

            return null
        }

        private fun centerCropSquare(src: Bitmap, targetSize: Int): Bitmap {
            val side = min(src.width, src.height)
            val left = (src.width - side) / 2
            val top = (src.height - side) / 2
            val srcRect = Rect(left, top, left + side, top + side)
            val dstRect = Rect(0, 0, targetSize, targetSize)
            val out = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(src, srcRect, dstRect, paint)
            return out
        }

        private fun createFallbackArtworkBitmap(seedKey: String, isLiveStream: Boolean): Bitmap {
            val size = ARTWORK_PX
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val palettes = arrayOf(
                intArrayOf(0xFF7D4E34.toInt(), 0xFF3E261A.toInt()),
                intArrayOf(0xFF3E5485.toInt(), 0xFF202B46.toInt()),
                intArrayOf(0xFF316457.toInt(), 0xFF1A3730.toInt()),
                intArrayOf(0xFF703F5F.toInt(), 0xFF3A1E31.toInt())
            )
            val pair = palettes[(seedKey.hashCode() and 0x7FFFFFFF) % palettes.size]
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, size.toFloat(), size.toFloat(),
                    pair[0], pair[1], Shader.TileMode.CLAMP
                )
            }
            val bounds = RectF(0f, 0f, size.toFloat(), size.toFloat())
            canvas.drawRoundRect(bounds, ARTWORK_RADIUS_PX, ARTWORK_RADIUS_PX, bgPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = 0x38FFF8EE
            }
            canvas.drawRoundRect(
                RectF(2f, 2f, size - 2f, size - 2f),
                ARTWORK_RADIUS_PX - 2f,
                ARTWORK_RADIUS_PX - 2f,
                borderPaint
            )

            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = 0x2EFFF8EE
            }
            canvas.drawCircle(size / 2f, size / 2f, 52f, ringPaint)

            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xF5FFF8EE.toInt()
            }
            if (isLiveStream) {
                // Radio broadcast waves
                val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 5.5f
                    strokeCap = Paint.Cap.ROUND
                    color = 0xF5FFF8EE.toInt()
                }
                canvas.drawCircle(80f, 80f, 10f, iconPaint)
                canvas.drawArc(RectF(56f, 56f, 104f, 104f), -45f, 90f, false, wavePaint)
                canvas.drawArc(RectF(56f, 56f, 104f, 104f), 135f, 90f, false, wavePaint)
                canvas.drawArc(RectF(40f, 40f, 120f, 120f), -45f, 90f, false, wavePaint)
                canvas.drawArc(RectF(40f, 40f, 120f, 120f), 135f, 90f, false, wavePaint)
            } else {
                // Centered bright musical note
                canvas.drawCircle(64f, 106f, 13.5f, iconPaint)
                canvas.drawRect(72f, 44f, 81f, 106f, iconPaint)
                canvas.drawRoundRect(RectF(72f, 42f, 108f, 54f), 4f, 4f, iconPaint)
            }
            return out
        }

        private fun roundBitmapCorners(src: Bitmap, radiusPx: Float): Bitmap {
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val rect = Rect(0, 0, src.width, src.height)
            canvas.drawRoundRect(RectF(rect), radiusPx, radiusPx, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(src, rect, rect, paint)
            return out
        }

        private fun servicePendingIntent(context: Context, serviceAction: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, MusicPlayerService::class.java).setAction(serviceAction)
            return PendingIntent.getForegroundService(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun broadcastPending(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, MusicWidgetProvider::class.java).setAction(action)
            return PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
