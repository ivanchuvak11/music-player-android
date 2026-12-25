package com.musicplayer.android.core.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.musicplayer.android.MainActivity
import com.musicplayer.android.core.audio.PlayerControllerImpl
import com.musicplayer.android.core.session.SavedPlaybackSession
import com.musicplayer.android.core.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Спільний контролер двох ПОСТІЙНИХ вікон фіксованої ширини:
 * 1. Компактне вікно (180×38dp) — завжди вузьке, не блокує кліки по краях екрана.
 * 2. Розгорнуте вікно (356×74dp) — ширина НІКОЛИ не змінюється (немає стрибків ±82dp на HyperOS!).
 *    У згорнутому стані має FLAG_NOT_TOUCHABLE та View.INVISIBLE.
 *
 * Працює як із TYPE_ACCESSIBILITY_OVERLAY (без жодного системного сповіщення Android),
 * так і з TYPE_APPLICATION_OVERLAY (резервний режим).
 */
class OverlayWindowHost(
    private val context: Context,
    private val windowType: Int,
    private val onDismissRequested: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var controller: PlayerControllerImpl? = null
    private var savedSession: SavedPlaybackSession? = null

    private var collapsedView: CollapsedIslandTouchView? = null
    private var collapsedParams: WindowManager.LayoutParams? = null
    private var expandedView: OverlayIslandView? = null
    private var expandedParams: WindowManager.LayoutParams? = null

    private var isStarted = false
    private var isInApp = false

    fun start(): Boolean {
        if (isStarted) return true
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
            windowManager = wm

            val ctrl = PlayerControllerImpl(context.applicationContext)
            controller = ctrl

            val density = context.resources.displayMetrics.density
            val topY = (IslandMetrics.TOP_WINDOW_OFFSET_DP * density).toInt()

            val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

            val cParams = WindowManager.LayoutParams(
                (IslandMetrics.COLLAPSED_WIN_W_DP * density).toInt(),
                (IslandMetrics.COLLAPSED_WIN_H_DP * density).toInt(),
                windowType,
                baseFlags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                windowAnimations = 0
                x = 0
                y = topY
            }
            collapsedParams = cParams

            val eParams = WindowManager.LayoutParams(
                (IslandMetrics.EXPANDED_WIN_W_DP * density).toInt(),
                (IslandMetrics.EXPANDED_WIN_H_DP * density).toInt(),
                windowType,
                baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                windowAnimations = 0
                x = 0
                y = topY
            }
            expandedParams = eParams

            val expView = OverlayIslandView(
                context = context.applicationContext,
                onPlayPause = { handlePlayPause(ctrl) },
                onNext = { handleNext(ctrl) },
                onPrevious = { handlePrevious(ctrl) },
                onOpenApp = { openApp() },
                onDismiss = { onDismissRequested() },
                onExpandStarted = {
                    setCollapsedTouchable(false)
                    setExpandedTouchable(true)
                    collapsedView?.setCardVisible(false)
                },
                onCollapseFinished = {
                    setExpandedTouchable(false)
                    if (!isInApp) {
                        collapsedView?.setCardVisible(true)
                        setCollapsedTouchable(true)
                    }
                }
            )
            expandedView = expView

            val colView = CollapsedIslandTouchView(
                context = context.applicationContext,
                onExpandRequest = { expandedView?.expand() },
                onDismiss = { onDismissRequested() }
            )
            collapsedView = colView

            // Додаємо спочатку розгорнуте (невидиме і неклікабельне), потім компактне поверх
            wm.addView(expView, eParams)
            wm.addView(colView, cParams)
            isStarted = true

            // Підтягуємо останній трек/чергу на IO-потоці
            scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    try {
                        SessionManager(context.applicationContext).getLastPlaybackSession()
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed to load saved playback session", t)
                        null
                    }
                }
                savedSession = loaded
                renderCurrentState(ctrl)
            }

            // Слухаємо живий стан плеєра
            scope.launch {
                ctrl.playbackState.collectLatest {
                    renderCurrentState(ctrl)
                }
            }

            // Ховаємо обидва вікна і зупиняємо анімації, поки відкрито сам застосунок
            scope.launch {
                OverlayPillService.appInForeground.collectLatest { inApp ->
                    isInApp = inApp
                    try {
                        if (inApp) {
                            collapsedView?.setAnimationsPaused(true)
                            setCollapsedTouchable(false)
                            collapsedView?.visibility = View.GONE
                            expandedView?.forceCollapseImmediate()
                            setExpandedTouchable(false)
                            expandedView?.visibility = View.GONE
                        } else {
                            collapsedView?.visibility = View.VISIBLE
                            collapsedView?.setCardVisible(true)
                            setCollapsedTouchable(true)
                            collapsedView?.setAnimationsPaused(false)
                            expandedView?.visibility = View.INVISIBLE
                            setExpandedTouchable(false)
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed to update overlay visibility", t)
                    }
                }
            }

            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start OverlayWindowHost (type=$windowType)", t)
            stop()
            false
        }
    }

    private fun setCollapsedTouchable(touchable: Boolean) {
        val wm = windowManager ?: return
        val params = collapsedParams ?: return
        val view = collapsedView ?: return
        val newFlags = if (touchable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (params.flags == newFlags) return
        params.flags = newFlags
        try {
            if (view.isAttachedToWindow) {
                wm.updateViewLayout(view, params)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to toggle collapsed touchable flag", t)
        }
    }

    private fun setExpandedTouchable(touchable: Boolean) {
        val wm = windowManager ?: return
        val params = expandedParams ?: return
        val view = expandedView ?: return
        val newFlags = if (touchable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (params.flags == newFlags) return
        params.flags = newFlags
        try {
            if (view.isAttachedToWindow) {
                wm.updateViewLayout(view, params)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to toggle expanded touchable flag", t)
        }
    }

    private fun renderCurrentState(ctrl: PlayerControllerImpl) {
        val state = ctrl.playbackState.value
        val activeTrack = state.currentTrack
        if (activeTrack != null) {
            collapsedView?.render(activeTrack, state.isPlaying)
            expandedView?.render(
                track = activeTrack,
                isPlaying = state.isPlaying,
                positionMs = state.currentPositionMs,
                durationMs = state.durationMs,
                hasPrev = state.hasPrevious,
                hasNext = state.hasNext
            )
        } else {
            val saved = savedSession
            val savedTrack = saved?.queue?.getOrNull(saved.startIndex)
            collapsedView?.render(savedTrack, false)
            expandedView?.render(
                track = savedTrack,
                isPlaying = false,
                positionMs = saved?.positionMs ?: 0L,
                durationMs = savedTrack?.durationMs ?: 0L,
                hasPrev = saved != null && saved.queue.size > 1 && saved.startIndex > 0,
                hasNext = saved != null && saved.queue.size > 1 && saved.startIndex < saved.queue.lastIndex
            )
        }
    }

    private fun handlePlayPause(ctrl: PlayerControllerImpl) {
        val state = ctrl.playbackState.value
        if (state.currentTrack != null) {
            if (state.isPlaying) ctrl.pause() else ctrl.play()
        } else {
            val saved = savedSession
            if (saved != null && saved.queue.isNotEmpty()) {
                ctrl.setQueue(
                    tracks = saved.queue,
                    startIndex = saved.startIndex,
                    autoPlay = true,
                    startPositionMs = saved.positionMs
                )
            } else {
                openApp()
            }
        }
    }

    private fun handleNext(ctrl: PlayerControllerImpl) {
        if (ctrl.playbackState.value.currentTrack != null) {
            ctrl.playNext()
        } else {
            val saved = savedSession
            if (saved != null && saved.queue.size > 1) {
                val nextIndex = (saved.startIndex + 1).coerceAtMost(saved.queue.lastIndex)
                ctrl.setQueue(tracks = saved.queue, startIndex = nextIndex, autoPlay = true, startPositionMs = 0L)
            }
        }
    }

    private fun handlePrevious(ctrl: PlayerControllerImpl) {
        if (ctrl.playbackState.value.currentTrack != null) {
            ctrl.playPrevious()
        } else {
            val saved = savedSession
            if (saved != null && saved.queue.size > 1) {
                val prevIndex = (saved.startIndex - 1).coerceAtLeast(0)
                ctrl.setQueue(tracks = saved.queue, startIndex = prevIndex, autoPlay = true, startPositionMs = 0L)
            }
        }
    }

    private fun openApp() {
        try {
            val intent = Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            context.startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "Error opening MainActivity from overlay", t)
        }
    }

    fun stop() {
        isStarted = false
        try {
            val wm = windowManager
            collapsedView?.let { v ->
                v.release()
                try {
                    if (v.isAttachedToWindow) wm?.removeView(v)
                    Unit
                } catch (t: Throwable) {
                    Log.e(TAG, "Error removing collapsed overlay view", t)
                }
            }
            expandedView?.let { v ->
                v.release()
                try {
                    if (v.isAttachedToWindow) wm?.removeView(v)
                    Unit
                } catch (t: Throwable) {
                    Log.e(TAG, "Error removing expanded overlay view", t)
                }
            }
            collapsedView = null
            expandedView = null
            collapsedParams = null
            expandedParams = null
            controller?.release()
            controller = null
            scope.cancel()
        } catch (t: Throwable) {
            Log.e(TAG, "Error stopping OverlayWindowHost", t)
        }
    }

    companion object {
        private const val TAG = "OverlayWindowHost"
    }
}
