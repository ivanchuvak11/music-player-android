package com.musicplayer.android.core.overlay

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Сервіс «Острівця» через TYPE_APPLICATION_OVERLAY (два постійні вікна без стрибків ±82dp).
 * Без BIND_ACCESSIBILITY_SERVICE, щоб Google Play Protect / HyperOS не блокували встановлення APK.
 */
class OverlayPillService : Service() {

    private var host: OverlayWindowHost? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            }

            if (!canDrawOverlays(this)) {
                stopSelf()
                return
            }

            val newHost = OverlayWindowHost(
                context = this,
                windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                onDismissRequested = { stopSelf() }
            )
            if (newHost.start()) {
                host = newHost
            } else {
                stopSelf()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Error in OverlayPillService.onCreate", t)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        host?.stop()
        host = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OverlayPillService"
        private const val LEGACY_CHANNEL_ID = "overlay_pill"
        private const val PREFS = "overlay_prefs"
        private const val KEY_ENABLED = "enabled"

        private val _appInForeground = MutableStateFlow(false)
        val appInForeground: StateFlow<Boolean> = _appInForeground.asStateFlow()
        fun setAppInForeground(value: Boolean) { _appInForeground.value = value }

        fun canDrawOverlays(context: Context): Boolean = try {
            Settings.canDrawOverlays(context)
        } catch (t: Throwable) {
            Log.e(TAG, "canDrawOverlays failed", t)
            false
        }

        fun isEnabled(context: Context): Boolean = try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)
        } catch (t: Throwable) {
            Log.e(TAG, "isEnabled failed", t)
            false
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            try {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
            } catch (t: Throwable) {
                Log.e(TAG, "setEnabled failed", t)
            }
        }

        fun permissionIntent(context: Context): Intent =
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Запускає острівець через TYPE_APPLICATION_OVERLAY, лише якщо увімкнено і є дозвіл. */
        fun startIfEnabled(context: Context) {
            if (!isEnabled(context) || !canDrawOverlays(context)) return
            try {
                context.startService(Intent(context, OverlayPillService::class.java))
            } catch (t: Throwable) {
                Log.e(TAG, "startIfEnabled failed", t)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, OverlayPillService::class.java))
            } catch (t: Throwable) {
                Log.e(TAG, "stop failed", t)
            }
        }
    }
}
