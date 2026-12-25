package com.musicplayer.android.core.audio

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Concrete implementation of PlayerController connecting to MusicPlayerService via MediaController.
 *
 * Fix #3 (pending queue): User taps a track before controller is ready — the queue/play
 * request is stored and executed immediately when the controller connects.
 *
 * Fix #4 (audio pop): volume restored to 1.0f AFTER pause() call, not in finally{} which
 * fires while audio is still draining.
 *
 * Fix #5 (IndexOutOfBounds): On reconnect, currentQueue is synced from controller's actual
 * media item count so removeFromQueue() can never crash.
 *
 * Fix #6 (infinite skip loop): Consecutive error counter stops auto-skip after 3 failures.
 */
class PlayerControllerImpl(
    private val context: Context,
    externalScope: CoroutineScope? = null
) : PlayerController {

    private val controllerJob = kotlinx.coroutines.SupervisorJob()
    private val scope: CoroutineScope = externalScope ?: CoroutineScope(Dispatchers.Main.immediate + controllerJob)
    private val connectivityObserver = com.musicplayer.android.core.network.NetworkConnectivityObserver(context.applicationContext)

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private val _playbackState = MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private var currentQueue: List<AudioTrack> = emptyList()
    private var lastLoadedToControllerQueue: List<AudioTrack> = emptyList()
    private var progressJob: Job? = null
    private var fadeJob: Job? = null
    private var retryJob: Job? = null
    private var deferredErrorJob: Job? = null
    private var connectRetryJob: Job? = null
    private var connectRetryAttempts = 0
    private var pendingShuffleMode: Boolean? = null
    private var pendingRepeatMode: Int? = null
    private var pendingSeekPositionMs: Long? = null

    // Fix #3: pending queue/play stored when controller not yet connected
    private data class PendingQueue(val tracks: List<AudioTrack>, val startIndex: Int, val autoPlay: Boolean, val startPositionMs: Long = 0L)
    private var pendingQueue: PendingQueue? = null

    // Fix #6: consecutive error counter to break infinite skip loops
    private var consecutiveErrors = 0
    private val maxConsecutiveErrors = 3
    private var pendingNetworkRecovery = false

    init {
        initializeController()
        scope.launch {
            connectivityObserver.observe()
                .distinctUntilChanged()
                .collect { isConnected ->
                    if (isConnected && pendingNetworkRecovery) {
                        pendingNetworkRecovery = false
                        val controller = mediaController ?: return@collect
                        _playbackState.value = _playbackState.value.copy(errorMessage = null)
                        controller.prepare()
                        controller.play()
                    }
                }
        }
    }

    private fun syncQueueFromController(controller: MediaController) {
        val count = controller.mediaItemCount
        if (count == 0) {
            if (currentQueue.isNotEmpty() || lastLoadedToControllerQueue.isNotEmpty()) {
                currentQueue = emptyList()
                lastLoadedToControllerQueue = emptyList()
            }
            return
        }
        val previous = currentQueue
        val restored = ArrayList<AudioTrack>(count)
        for (i in 0 until count) {
            val item = controller.getMediaItemAt(i)
            val dur = if (i == controller.currentMediaItemIndex) {
                controller.duration.coerceAtLeast(0L)
            } else {
                0L
            }
            val existing = previous.find { areTrackIdsEqual(it.id, item.mediaId) }
            restored.add(
                if (existing != null) {
                    if (dur > 0L && existing.durationMs <= 0L) existing.copy(durationMs = dur) else existing
                } else {
                    AudioTrack.fromMediaItem(item, dur)
                }
            )
        }
        currentQueue = restored
        lastLoadedToControllerQueue = restored
    }

    private fun initializeController() {
        val sessionToken = SessionToken(context, ComponentName(context, MusicPlayerService::class.java))
        controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture?.addListener({
            try {
                mediaController = controllerFuture?.get()
                val controller = mediaController ?: return@addListener
                connectRetryAttempts = 0

                // Fix #5: Sync local queue from service's actual item count on reconnect
                if (controller.mediaItemCount > 0 && currentQueue.isEmpty()) {
                    syncQueueFromController(controller)
                }

                // Apply pending shuffle/repeat preferences
                pendingShuffleMode?.let { controller.shuffleModeEnabled = it }
                pendingRepeatMode?.let { mode ->
                    controller.repeatMode = when (mode) {
                        PlaybackState.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ONE
                        PlaybackState.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ALL
                        else -> Player.REPEAT_MODE_OFF
                    }
                }
                pendingShuffleMode = null
                pendingRepeatMode = null

                setupPlayerListener()
                updateState()

                // Fix #3: Replay pending setQueue call now that controller is ready
                pendingQueue?.let { pq ->
                    pendingQueue = null
                    if (pq.startPositionMs > 0L) {
                        pendingSeekPositionMs = pq.startPositionMs
                    }
                    setQueue(pq.tracks, pq.startIndex, pq.autoPlay)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                if (connectRetryAttempts < 3) {
                    val delayMs = 1000L shl connectRetryAttempts
                    connectRetryAttempts++
                    connectRetryJob?.cancel()
                    connectRetryJob = scope.launch {
                        delay(delayMs)
                        initializeController()
                    }
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun setupPlayerListener() {
        mediaController?.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                val controller = mediaController ?: return
                syncQueueFromController(controller)
                updateState()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateState()
                if (isPlaying) {
                    startProgressTracker()
                } else {
                    stopProgressTracker()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                updateState()
                if (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING) {
                    deferredErrorJob?.cancel()
                    deferredErrorJob = null
                }
                if (playbackState == Player.STATE_READY) {
                    UnplayableTrackRegistry.clearIfPlayable(mediaController?.currentMediaItem?.mediaId, context)
                    consecutiveErrors = 0
                    retryJob?.cancel()
                    retryJob = null
                    if (_playbackState.value.errorMessage != null) {
                        _playbackState.value = _playbackState.value.copy(errorMessage = null)
                    }
                }
                if (playbackState == Player.STATE_ENDED) {
                    val controller = mediaController
                    if (controller != null) {
                        if (controller.hasNextMediaItem()) {
                            controller.seekToNextMediaItem()
                            controller.play()
                        } else if (currentQueue.isNotEmpty() && !controller.shuffleModeEnabled) {
                            val activeMediaId = controller.currentMediaItem?.mediaId
                            val currentIndex = controller.currentMediaItemIndex.takeIf { it in currentQueue.indices }
                                ?: currentQueue.indexOfFirst { areTrackIdsEqual(it.id, activeMediaId) }
                            if (currentIndex in 0 until currentQueue.lastIndex) {
                                // Next item exists in queue: advance and play
                                setQueue(currentQueue, startIndex = currentIndex + 1, autoPlay = true)
                            } else if (controller.repeatMode == Player.REPEAT_MODE_ALL && currentQueue.isNotEmpty()) {
                                setQueue(currentQueue, startIndex = 0, autoPlay = true)
                            }
                        }
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // Fix #6: Reset error counter and cancel any pending auto-skip retry on transition
                consecutiveErrors = 0
                retryJob?.cancel()
                retryJob = null
                deferredErrorJob?.cancel()
                deferredErrorJob = null
                _playbackState.value = _playbackState.value.copy(errorMessage = null)
                updateState()

                // Prefetch upcoming tracks in queue for instantaneous next track playback
                val controller = mediaController
                if (controller != null && currentQueue.isNotEmpty()) {
                    val currentIndex = controller.currentMediaItemIndex
                    val upcoming = currentQueue.drop(currentIndex + 1).take(3)
                    val upcomingIds = upcoming.map { it.id }.filter { it.startsWith("youtube_") || it.contains("youtu") }
                    YouTubeExtractorService.prefetchNextTracks(upcomingIds)
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                updateState()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                updateState()
            }

            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                updateState()
            }

            override fun onPlayerError(error: PlaybackException) {
                val isRealDeviceOffline = !connectivityObserver.isCurrentlyConnected()
                val failingTrack = _playbackState.value.currentTrack
                val detailReason = buildReadablePlaybackError(error)

                if (isRealDeviceOffline) {
                    deferredErrorJob?.cancel()
                    deferredErrorJob = null
                    _playbackState.value = _playbackState.value.copy(
                        errorMessage = "Немає підключення до мережі. Ви можете слухати збережені пісні та музику з пам'яті пристрою офлайн.",
                        isBuffering = false,
                        isPlaying = false
                    )
                    pendingNetworkRecovery = true
                    retryJob?.cancel()
                    retryJob = null
                    return
                }

                pendingNetworkRecovery = false

                // SoundCloud tracks may fail HLS first (e.g. encrypted SAMPLE-AES) and seamlessly
                // switch to YouTube in MusicPlayerService. Defer UI error & 24h ban briefly so
                // successful fallback never flashes an error or hides a playable track.
                val isSoundCloudTrack = failingTrack?.id?.startsWith("soundcloud_") == true
                if (isSoundCloudTrack) {
                    deferredErrorJob?.cancel()
                    deferredErrorJob = scope.launch {
                        delay(3500L)
                        val activeController = mediaController ?: return@launch
                        if (activeController.isPlaying ||
                            activeController.playbackState == Player.STATE_BUFFERING ||
                            activeController.playbackState == Player.STATE_READY
                        ) {
                            return@launch
                        }
                        _playbackState.value = _playbackState.value.copy(
                            errorMessage = detailReason,
                            isBuffering = false,
                            isPlaying = false
                        )
                        val isNetworkError = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                        if (!isNetworkError && !isExpiredStreamPlaybackError(error) && failingTrack != null && !failingTrack.isLiveStream) {
                            UnplayableTrackRegistry.markUnplayable(failingTrack.id, context)
                        }
                        scheduleAutoSkip(error)
                    }
                    return
                }

                _playbackState.value = _playbackState.value.copy(
                    errorMessage = detailReason,
                    isBuffering = false,
                    isPlaying = false
                )

                val isNetworkError = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                if (!isNetworkError && !isExpiredStreamPlaybackError(error)) {
                    if (failingTrack != null && !failingTrack.isLiveStream) {
                        UnplayableTrackRegistry.markUnplayable(failingTrack.id, context)
                    }
                }

                scheduleAutoSkip(error)
            }

            private fun buildReadablePlaybackError(error: PlaybackException): String {
                var cause: Throwable? = error
                var depth = 0
                while (cause != null && depth < 12) {
                    if (cause is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                        val code = cause.responseCode
                        return when (code) {
                            403, 410 -> "Не вдалося завантажити трек: посилання застаріло (HTTP $code)"
                            404 -> "Не вдалося завантажити трек: не знайдено або заблоковано (HTTP 404)"
                            429 -> "Забагато запитів до сервера (HTTP 429)"
                            else -> "Не вдалося завантажити трек (HTTP $code)"
                        }
                    }
                    cause = cause.cause
                    depth++
                }
                return when (error.errorCode) {
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
                        "Трек недоступний (DRM або непідтримуваний формат)"
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                        "Таймаут з'єднання під час завантаження треку"
                    else -> "Не вдалося завантажити цей трек: ${error.localizedMessage ?: "джерело недоступне"}"
                }
            }

            private fun scheduleAutoSkip(error: PlaybackException) {
                // Auto-skip to next playable track in queue when a stream fails online, up to maxConsecutiveErrors
                val controller = mediaController
                if (controller != null && controller.hasNextMediaItem()) {
                    consecutiveErrors++
                    if (consecutiveErrors <= maxConsecutiveErrors) {
                        retryJob?.cancel()
                        val retryDelayMs = if (isExpiredStreamPlaybackError(error)) 5000L else 1400L
                        retryJob = scope.launch {
                            delay(retryDelayMs)
                            val activeController = mediaController ?: return@launch
                            if (activeController.isPlaying ||
                                activeController.playbackState == Player.STATE_BUFFERING ||
                                activeController.playbackState == Player.STATE_READY
                            ) {
                                return@launch
                            }
                            if (activeController.hasNextMediaItem()) {
                                activeController.seekToNextMediaItem()
                                activeController.play()
                            }
                        }
                    } else {
                        consecutiveErrors = 0
                        retryJob?.cancel()
                        retryJob = null
                    }
                }
            }
        })
    }

    private fun startProgressTracker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val controller = mediaController
                if (controller != null && controller.isPlaying) {
                    val currentPos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.coerceAtLeast(0L)
                    val currentState = _playbackState.value
                    if (kotlin.math.abs(currentState.currentPositionMs - currentPos) >= 80L || currentState.durationMs != dur) {
                        _playbackState.value = currentState.copy(
                            currentPositionMs = currentPos,
                            durationMs = dur
                        )
                    }
                }
                delay(125)
            }
        }
    }

    private fun stopProgressTracker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun updateState() {
        val controller = mediaController ?: return
        val currentMediaItem = controller.currentMediaItem
        val currentTrack = currentMediaItem?.let { item ->
            currentQueue.find { areTrackIdsEqual(it.id, item.mediaId) }
                ?: AudioTrack.fromMediaItem(item, controller.duration.coerceAtLeast(0L))
        }

        val mappedRepeatMode = when (controller.repeatMode) {
            Player.REPEAT_MODE_ONE -> PlaybackState.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ALL -> PlaybackState.REPEAT_MODE_ALL
            else -> PlaybackState.REPEAT_MODE_OFF
        }

        _playbackState.value = _playbackState.value.copy(
            currentTrack = currentTrack,
            isPlaying = controller.isPlaying,
            currentPositionMs = controller.currentPosition.coerceAtLeast(0L),
            durationMs = controller.duration.coerceAtLeast(0L),
            isBuffering = controller.playbackState == Player.STATE_BUFFERING,
            isEnded = controller.playbackState == Player.STATE_ENDED,
            queue = currentQueue,
            hasNext = controller.hasNextMediaItem(),
            hasPrevious = controller.hasPreviousMediaItem(),
            shuffleModeEnabled = controller.shuffleModeEnabled,
            repeatMode = mappedRepeatMode
        )
    }

    override fun play() {
        val controller = mediaController ?: return
        fadeJob?.cancel()
        retryJob?.cancel()
        retryJob = null
        deferredErrorJob?.cancel()
        deferredErrorJob = null
        consecutiveErrors = 0
        pendingNetworkRecovery = false
        _playbackState.value = _playbackState.value.copy(isPlaying = true, errorMessage = null)
        if (controller.playbackState == Player.STATE_IDLE && controller.mediaItemCount > 0) {
            controller.prepare()
        }
        controller.play()
        updateState()
    }

    override fun pause() {
        val controller = mediaController ?: return
        fadeJob?.cancel()
        retryJob?.cancel()
        retryJob = null
        consecutiveErrors = 0
        pendingNetworkRecovery = false
        _playbackState.value = _playbackState.value.copy(isPlaying = false)
        controller.pause()
        updateState()
    }

    override fun playNext() {
        _playbackState.value = _playbackState.value.copy(errorMessage = null)
        consecutiveErrors = 0
        pendingNetworkRecovery = false
        retryJob?.cancel()
        retryJob = null
        val controller = mediaController ?: return
        if (controller.mediaItemCount > 0) {
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
            } else if (controller.repeatMode == Player.REPEAT_MODE_ALL) {
                controller.seekToDefaultPosition(0)
            }
            controller.play()
            updateState()
        }
    }

    override fun playPrevious() {
        _playbackState.value = _playbackState.value.copy(errorMessage = null)
        consecutiveErrors = 0
        pendingNetworkRecovery = false
        retryJob?.cancel()
        retryJob = null
        val controller = mediaController ?: return
        if (controller.mediaItemCount > 0) {
            controller.seekToPreviousMediaItem()
            controller.play()
            updateState()
        }
    }

    override fun seekTo(positionMs: Long) {
        val controller = mediaController
        if (controller != null) {
            controller.seekTo(positionMs)
            pendingSeekPositionMs = null
        } else {
            pendingSeekPositionMs = positionMs
        }
        _playbackState.value = _playbackState.value.copy(currentPositionMs = positionMs)
    }

    override fun setQueue(tracks: List<AudioTrack>, startIndex: Int, autoPlay: Boolean, startPositionMs: Long) {
        currentQueue = tracks
        retryJob?.cancel()
        retryJob = null
        consecutiveErrors = 0
        pendingNetworkRecovery = false
        _playbackState.value = _playbackState.value.copy(errorMessage = null)
        if (tracks.isEmpty()) {
            pendingQueue = null
            lastLoadedToControllerQueue = emptyList()
            mediaController?.clearMediaItems()
            updateState()
            return
        }

        val safeStartIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val targetTrack = tracks[safeStartIndex]
        val controller = mediaController
        val explicitStartPos = startPositionMs.takeIf { it > 0L } ?: pendingSeekPositionMs
        pendingSeekPositionMs = null

        if (controller == null) {
            pendingQueue = PendingQueue(tracks, safeStartIndex, autoPlay, explicitStartPos ?: 0L)
            return
        }

        val currentMediaItem = controller.currentMediaItem
        val isAlreadyTargetTrack = currentMediaItem != null && areTrackIdsEqual(currentMediaItem.mediaId, targetTrack.id)

        // Check if queue loaded in controller matches requested tracks
        val isSameQueue = controller.mediaItemCount == tracks.size &&
                lastLoadedToControllerQueue.size == tracks.size &&
                lastLoadedToControllerQueue.zip(tracks).all { areTrackIdsEqual(it.first.id, it.second.id) }

        if (isAlreadyTargetTrack && explicitStartPos == null && isSameQueue) {
            if (!autoPlay) {
                updateState()
                return
            }
            // If player is in STATE_IDLE (e.g. after Source error), re-prepare instead of doing nothing
            if (controller.playbackState == Player.STATE_IDLE) {
                controller.prepare()
                controller.play()
            } else if (controller.isPlaying) {
                pause()
            } else {
                play()
            }
            updateState()
            return
        }

        val mediaItems = tracks.map { it.toMediaItem() }
        // If track is already loaded but queue changed, retain current position instead of jumping to 0:00
        val actualStartPos = explicitStartPos ?: if (isAlreadyTargetTrack) controller.currentPosition.coerceAtLeast(0L) else 0L

        lastLoadedToControllerQueue = tracks
        controller.setMediaItems(mediaItems, safeStartIndex, actualStartPos)
        controller.prepare()
        if (autoPlay) {
            controller.play()
        }
        updateState()

        val upcoming = tracks.drop(safeStartIndex).take(4)
        val upcomingIds = upcoming.map { it.id }.filter { it.startsWith("youtube_") || it.contains("youtu") }
        YouTubeExtractorService.prefetchNextTracks(upcomingIds)
    }

    override fun playTrack(track: AudioTrack, startPositionMs: Long) {
        _playbackState.value = _playbackState.value.copy(errorMessage = null)
        consecutiveErrors = 0
        pendingNetworkRecovery = false
        if (startPositionMs > 0L) {
            pendingSeekPositionMs = startPositionMs
        }
        val existingIndex = currentQueue.indexOfFirst { areTrackIdsEqual(it.id, track.id) }
        if (existingIndex >= 0) {
            val controller = mediaController
            val pos = pendingSeekPositionMs ?: 0L
            pendingSeekPositionMs = null
            if (controller == null) {
                // The queue is known locally, but the MediaController is still connecting.
                pendingQueue = PendingQueue(currentQueue, existingIndex, autoPlay = true, startPositionMs = pos)
            } else {
                val currentMediaItem = controller.currentMediaItem
                val isCurrentlyActive = currentMediaItem != null &&
                        (controller.currentMediaItemIndex == existingIndex || areTrackIdsEqual(currentMediaItem.mediaId, track.id))

                if (isCurrentlyActive && pos == 0L) {
                    // If player is in STATE_IDLE (e.g. after Source error), re-prepare instead of doing nothing
                    if (controller.playbackState == Player.STATE_IDLE) {
                        controller.prepare()
                        controller.play()
                    } else if (controller.isPlaying) {
                        pause()
                    } else {
                        play()
                    }
                } else {
                    if (pos > 0L) {
                        controller.seekTo(existingIndex, pos)
                    } else {
                        controller.seekToDefaultPosition(existingIndex)
                    }
                    play()
                }
                updateState()
            }
        } else {
            setQueue(listOf(track), startIndex = 0, autoPlay = true)
        }
    }

    override fun setShuffleMode(enabled: Boolean) {
        val controller = mediaController
        if (controller != null) {
            controller.shuffleModeEnabled = enabled
            updateState()
        } else {
            pendingShuffleMode = enabled
            _playbackState.value = _playbackState.value.copy(shuffleModeEnabled = enabled)
        }
    }

    override fun toggleShuffle() {
        setShuffleMode(!_playbackState.value.shuffleModeEnabled)
    }

    override fun setRepeatMode(repeatMode: Int) {
        val controller = mediaController
        if (controller != null) {
            controller.repeatMode = when (repeatMode) {
                PlaybackState.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ONE
                PlaybackState.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_OFF
            }
            updateState()
        } else {
            pendingRepeatMode = repeatMode
            _playbackState.value = _playbackState.value.copy(repeatMode = repeatMode)
        }
    }

    override fun cycleRepeatMode() {
        val nextMode = when (_playbackState.value.repeatMode) {
            PlaybackState.REPEAT_MODE_OFF -> PlaybackState.REPEAT_MODE_ALL
            PlaybackState.REPEAT_MODE_ALL -> PlaybackState.REPEAT_MODE_ONE
            else -> PlaybackState.REPEAT_MODE_OFF
        }
        setRepeatMode(nextMode)
    }

    override fun skipToQueueItem(index: Int) {
        val controller = mediaController ?: return
        if (index in 0 until controller.mediaItemCount) {
            _playbackState.value = _playbackState.value.copy(errorMessage = null)
            consecutiveErrors = 0
            pendingNetworkRecovery = false
            retryJob?.cancel()
            retryJob = null
            if (controller.currentMediaItemIndex != index) {
                controller.seekToDefaultPosition(index)
            }
            controller.play()
            updateState()
        }
    }

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val controller = mediaController ?: return
        val safeSize = minOf(currentQueue.size, controller.mediaItemCount)
        if (fromIndex in 0 until safeSize && toIndex in 0 until safeSize && fromIndex != toIndex) {
            currentQueue = currentQueue.toMutableList().apply {
                val item = removeAt(fromIndex)
                add(toIndex, item)
            }
            lastLoadedToControllerQueue = currentQueue
            controller.moveMediaItem(fromIndex, toIndex)
            updateState()
        }
    }

    override fun addTracksToQueue(tracks: List<AudioTrack>) {
        if (tracks.isEmpty()) return
        currentQueue = currentQueue + tracks
        val controller = mediaController
        if (controller != null) {
            lastLoadedToControllerQueue = currentQueue
            controller.addMediaItems(tracks.map { it.toMediaItem() })
            updateState()
            val ytIds = tracks.take(3).map { it.id }
                .filter { it.startsWith("youtube_") || it.contains("youtu") }
            if (ytIds.isNotEmpty()) {
                YouTubeExtractorService.prefetchNextTracks(ytIds)
            }
        } else {
            val pending = pendingQueue
            pendingQueue = if (pending != null) {
                pending.copy(tracks = pending.tracks + tracks)
            } else {
                PendingQueue(tracks = tracks, startIndex = 0, autoPlay = false)
            }
        }
    }

    override fun addToQueue(track: AudioTrack) {
        currentQueue = currentQueue + track
        val controller = mediaController
        if (controller != null) {
            lastLoadedToControllerQueue = currentQueue
            controller.addMediaItem(track.toMediaItem())
            updateState()
            if (track.id.startsWith("youtube_") || track.id.contains("youtu")) {
                YouTubeExtractorService.prefetchNextTracks(listOf(track.id))
            }
        } else {
            val currentPq = pendingQueue
            pendingQueue = if (currentPq != null) {
                currentPq.copy(tracks = currentPq.tracks + track)
            } else {
                PendingQueue(listOf(track), startIndex = 0, autoPlay = false)
            }
        }
    }

    override fun removeFromQueue(index: Int) {
        val controller = mediaController ?: return
        // Fix #5: Guard against stale queue mismatch that caused IndexOutOfBoundsException
        val safeQueueSize = minOf(currentQueue.size, controller.mediaItemCount)
        if (index in 0 until safeQueueSize) {
            currentQueue = currentQueue.toMutableList().apply { removeAt(index) }
            lastLoadedToControllerQueue = currentQueue
            controller.removeMediaItem(index)
            updateState()
        }
    }

    override fun release() {
        fadeJob?.cancel()
        retryJob?.cancel()
        retryJob = null
        connectRetryJob?.cancel()
        connectRetryJob = null
        stopProgressTracker()
        controllerJob.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
        pendingQueue = null
        pendingSeekPositionMs = null
        lastLoadedToControllerQueue = emptyList()
    }
}
