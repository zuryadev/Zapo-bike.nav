package com.bikenav.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.bikenav.app.MainActivity
import com.bikenav.app.R
import com.bikenav.app.data.Destination
import com.bikenav.app.data.DestinationStore
import com.bikenav.app.data.GpsTracker
import com.bikenav.app.data.LinkStatus
import com.bikenav.app.data.NavState
import com.bikenav.app.data.RouteResult
import com.bikenav.app.data.WsClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class NavForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "bikenav_nav"
        const val ACTION_START = "com.bikenav.app.START"
        const val ACTION_STOP = "com.bikenav.app.STOP"
        const val ACTION_DEST = "com.bikenav.app.DEST"
        const val EXTRA_NAME = "name"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        const val EXTRA_HOST = "host"
        const val EXTRA_CLEAR_DEST = "clear_dest"

        val running = MutableStateFlow(false)
        val navState = MutableStateFlow(NavState())
        val linkStatus = MutableStateFlow(LinkStatus.DISCONNECTED)
        val statusText = MutableStateFlow("Idle")

        private var gps: GpsTracker? = null
        private var ws: WsClient? = null
        @Volatile private var desiredMode: String = "dir"

        fun start(ctx: Context, host: String) {
            val i = Intent(ctx, NavForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_HOST, host)
            }
            ctx.startForegroundService(i)
        }
        fun stop(ctx: Context) {
            val i = Intent(ctx, NavForegroundService::class.java).apply { action = ACTION_STOP }
            ctx.startService(i)
        }
        fun setDestination(ctx: Context, dest: Destination?) {
            val i = Intent(ctx, NavForegroundService::class.java).apply {
                action = ACTION_DEST
                if (dest == null) putExtra(EXTRA_CLEAR_DEST, true)
                else {
                    putExtra(EXTRA_NAME, dest.name)
                    putExtra(EXTRA_LAT, dest.lat)
                    putExtra(EXTRA_LON, dest.lon)
                }
            }
            ctx.startService(i)
        }
        fun setRoute(route: RouteResult?) {
            gps?.setRoute(route)
        }
        fun sendMode(mode: String) { desiredMode = mode; ws?.sendMode(mode) }
        fun sendMapPoints(points: List<Int>) { ws?.sendMapPoints(points) }
        fun desiredMode(): String = desiredMode
        fun ensureTracker(context: Context): GpsTracker {
            if (gps == null) gps = GpsTracker(context.applicationContext)
            return gps!!
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var sendJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (gps == null) gps = GpsTracker(applicationContext)
        if (ws == null) ws = WsClient()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopNav()
                return START_NOT_STICKY
            }
            ACTION_DEST -> {
                val clear = intent.getBooleanExtra(EXTRA_CLEAR_DEST, false)
                val dest = if (clear) null else Destination(
                    name = intent.getStringExtra(EXTRA_NAME) ?: "Destination",
                    lat = intent.getDoubleExtra(EXTRA_LAT, 0.0),
                    lon = intent.getDoubleExtra(EXTRA_LON, 0.0)
                )
                gps?.setDestination(dest)
            }
            ACTION_START, null -> {
                val host = intent?.getStringExtra(EXTRA_HOST) ?: DestinationStore(applicationContext).getHost()
                startNav(host)
            }
        }
        return START_STICKY
    }

    private fun startNav(host: String) {
        createChannel()
        startForeground(1, buildNotification("Connecting to display..."))
        if (running.value) {
            ws?.connect(host)
            return
        }
        running.value = true
        statusText.value = "Starting GPS..."
        val g = gps ?: GpsTracker(applicationContext).also { gps = it }
        val w = ws ?: WsClient().also { ws = it }
        g.start()
        w.connect(host)
        w.sendMode(desiredMode)
        sendJob?.cancel()
        sendJob = scope.launch {
            launch { g.state.collect { navState.value = it } }
            launch { w.status.collect { linkStatus.value = it } }
            var tick = 0
            while (running.value) {
                val s = g.state.value
                val ls = w.status.value
                val sent = if (ls == LinkStatus.CONNECTED) w.send(s) else false
                // send map points periodically
                if (ls == LinkStatus.CONNECTED && tick % 3 == 0) {
                    val pts = g.guidance.mapPoints(s.lat, s.lon, s.headingDeg, s.destination)
                    w.sendMapPoints(pts)
                }
                statusText.value = when {
                    ls != LinkStatus.CONNECTED && !s.hasFix -> "Waiting for display & GPS..."
                    ls != LinkStatus.CONNECTED -> "GPS ready, display disconnected"
                    !s.hasFix -> "Display connected, waiting for GPS..."
                    sent -> "Navigating"
                    else -> "Connected"
                }
                val note = when {
                    ls == LinkStatus.CONNECTED && s.hasFix && s.destination != null -> "${s.speedKmh.toInt()} km/h - ${String.format("%.2f km", s.distanceM / 1000f)} left"
                    ls == LinkStatus.CONNECTED && s.hasFix -> "Live: ${s.speedKmh.toInt()} km/h"
                    ls == LinkStatus.CONNECTED -> "Connected - waiting for GPS"
                    else -> "Searching for display..."
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(1, buildNotification(note))
                tick++
                delay(1000)
            }
        }
    }

    private fun stopNav() {
        running.value = false
        sendJob?.cancel()
        gps?.stop()
        ws?.disconnect()
        statusText.value = "Idle"
        linkStatus.value = LinkStatus.DISCONNECTED
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "BikeNav navigation", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Keeps BikeNav GPS sending active"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = Intent(this, NavForegroundService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("BikeNav active")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_nav)
            .setContentIntent(pi)
            .addAction(0, "Stop", stopPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onDestroy() {
        running.value = false
        sendJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
