package com.possim.sim.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.possim.sim.PosSimApp
import com.possim.sim.R
import com.possim.sim.core.SimMode
import com.possim.sim.engine.EngineState
import com.possim.sim.remote.RemoteServer
import com.possim.sim.ui.MainActivity
import com.possim.sim.ui.Fmt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the engine alive while another app (the navigation app under
 * test) is in front. Hosts the notification controls, the optional overlay and the web remote.
 */
class SimService : LifecycleService() {
    private val app get() = application as PosSimApp
    private var remote: RemoteServer? = null
    private var overlay: OverlayController? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifyMs = 0L
    private var lastNotifyText = ""

    override fun onCreate() {
        super.onCreate()
        running = true
        startInForeground(app.controller.snapshot())
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PosSim:engine").apply { setReferenceCounted(false) }

        lifecycleScope.launch {
            app.controller.state.collect { st ->
                updateNotification(st)
                overlay?.update(st)
                if (st.sessionActive) wakeLock?.acquire(60 * 60 * 1000L) else wakeLock?.release()
                if (!st.sessionActive && !app.settings.value.remoteEnabled) stopSelfSafely()
            }
        }
        lifecycleScope.launch {
            app.settings.state.map { Triple(it.remoteEnabled, it.remotePort, it.remoteToken) }.distinctUntilChanged().collectLatest { (on, port, _) ->
                remote?.stop()
                remote = null
                if (on) {
                    try {
                        remote = RemoteServer(app, app.settings, app.commands, app.storage, port).also { it.startServer() }
                    } catch (e: Exception) {
                        Log.e(TAG, "remote server failed", e)
                    }
                }
            }
        }
        lifecycleScope.launch {
            app.settings.state.map { it.overlayEnabled }.distinctUntilChanged().collect { on -> setOverlay(on) }
        }
    }

    private fun setOverlay(on: Boolean) {
        if (on && AndroidSettings.canDrawOverlays(this)) {
            if (overlay == null) overlay = OverlayController(this, app.controller).also { it.show() }
        } else {
            overlay?.hide()
            overlay = null
        }
    }

    private fun startInForeground(st: EngineState) {
        val n = buildNotification(st)
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startInForeground(app.controller.snapshot())
        when (intent?.action) {
            ACTION_STOP_ALL -> {
                app.controller.shutdown()
                app.settings.update { it.copy(remoteEnabled = false) }
                stopSelfSafely()
            }
            ACTION_TOGGLE_PAUSE -> app.controller.togglePause()
            ACTION_STOP_DRIVE -> app.controller.stopDrive()
            ACTION_TUNNEL -> app.controller.tunnel(20.0)
            ACTION_COMMAND -> {
                val cmd = intent.getStringExtra("cmd")
                if (cmd != null) {
                    try {
                        val result = app.commands.execute(cmd, CommandReceiver.extrasToParams(intent))
                        Log.i(TAG, "command $cmd -> $result")
                    } catch (e: Exception) {
                        Log.w(TAG, "command $cmd failed: ${e.message}")
                    }
                }
            }
            ACTION_RESUME_SESSION -> app.controller.resumeLastSession()
        }
        return START_STICKY
    }

    private fun stopSelfSafely() {
        overlay?.hide()
        overlay = null
        remote?.stop()
        remote = null
        wakeLock?.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        overlay?.hide()
        remote?.stop()
        wakeLock?.release()
        super.onDestroy()
    }

    private fun updateNotification(st: EngineState) {
        val text = statusText(st)
        val now = System.currentTimeMillis()
        if (text == lastNotifyText && now - lastNotifyMs < 15_000) return
        if (now - lastNotifyMs < 1000) return
        lastNotifyMs = now
        lastNotifyText = text
        try {
            androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(st))
        } catch (_: SecurityException) { /* notifications denied */ }
    }

    private fun statusText(st: EngineState): String {
        val v = st.vehicle
        val units = app.settings.value.units
        return when (v.mode) {
            SimMode.ROUTE, SimMode.TRACE -> "${if (v.paused) "Paused" else "Driving"} · ${(v.progress * 100).toInt()} % · ${Fmt.speed(v.speedMps, units)}" +
                (st.route?.name?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            SimMode.MANUAL -> "Manual drive · ${Fmt.speed(v.speedMps, units)}"
            SimMode.STATIC -> if (st.streaming) "Streaming ${v.position.format(5)} every ${Fmt.seconds(st.intervalS)}"
            else if (app.settings.value.remoteEnabled) "Remote control ready on port ${app.settings.value.remotePort}" else "Idle"
        } + (st.scenarioName?.let { " · Scenario: $it" } ?: "")
    }

    private fun pending(action: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code, Intent(this, SimService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun buildNotification(st: EngineState): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val driving = st.vehicle.mode != SimMode.STATIC
        return NotificationCompat.Builder(this, PosSimApp.CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText(st))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply {
                if (driving) {
                    addAction(0, if (st.vehicle.paused) getString(R.string.resume) else getString(R.string.pause), pending(ACTION_TOGGLE_PAUSE, 1))
                    addAction(0, getString(R.string.stop), pending(ACTION_STOP_DRIVE, 2))
                    addAction(0, getString(R.string.tunnel_20s), pending(ACTION_TUNNEL, 3))
                } else {
                    addAction(0, getString(R.string.stop_all), pending(ACTION_STOP_ALL, 4))
                }
            }
            .build()
    }

    companion object {
        private const val TAG = "PosSim.Service"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP_ALL = "com.possim.sim.action.STOP_ALL"
        const val ACTION_TOGGLE_PAUSE = "com.possim.sim.action.TOGGLE_PAUSE"
        const val ACTION_STOP_DRIVE = "com.possim.sim.action.STOP_DRIVE"
        const val ACTION_TUNNEL = "com.possim.sim.action.TUNNEL"
        const val ACTION_COMMAND = "com.possim.sim.COMMAND"
        const val ACTION_RESUME_SESSION = "com.possim.sim.action.RESUME_SESSION"

        @Volatile var running = false
            private set

        /** Starts the service; returns false when Android refuses a background start. */
        fun start(context: Context, action: String? = null): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, SimService::class.java).setAction(action))
            true
        } catch (e: Exception) {
            Log.w(TAG, "Cannot start foreground service now: ${e.message}")
            false
        }
    }
}
