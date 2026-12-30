package com.uniqueroute.android.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.uniqueroute.android.MainActivity
import com.uniqueroute.android.R
import com.uniqueroute.android.UniqueRouteApp
import com.uniqueroute.android.data.ConnectionState
import com.uniqueroute.android.data.EngineSnapshot
import hev.htproxy.TProxyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class UniqueRouteVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var snapshotJob: Job? = null

    private val app: UniqueRouteApp get() = application as UniqueRouteApp

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        app.coordinator.attachSocketProtector { socket ->
            try {
                protect(socket)
            } catch (_: Exception) {
                false
            }
        }
        snapshotJob = scope.launch {
            app.coordinator.snapshot.collect { snap ->
                updateNotification(snap)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                scope.launch {
                    stopTunnelAndEngine(revoked = false)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_ROTATE -> {
                scope.launch {
                    app.coordinator.rotateAndBlacklistCurrent(reason = "Notification/Tile refresh")
                }
                return START_STICKY
            }
            ACTION_START, null -> {
                startForegroundCompat(buildNotification(app.coordinator.snapshot.value))
                scope.launch {
                    val ok = establishTunnelAndStartEngine()
                    if (!ok) {
                        stopTunnelAndEngine(revoked = false)
                        stopSelf()
                    }
                }
                return START_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onRevoke() {
        app.logger.warn("VPN", "System revoked VPN slot (another VPN connected)")
        scope.launch {
            stopTunnelAndEngine(revoked = true)
            stopSelf()
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        snapshotJob?.cancel()
        stopTProxySafely()
        closeTunFd()
        app.coordinator.detachSocketProtector()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun establishTunnelAndStartEngine(): Boolean {
        val cfg = app.configStore.current
        if (cfg.selectedPackages.isEmpty()) {
            app.logger.error("VPN", "Blocked Connect: 0 target apps selected (refusing empty allowlist).")
            return false
        }

        // Start local SOCKS5 proxy, self-IP block, Tor, scraper, and acquire first unused IP
        val engineReady = app.coordinator.startEngine()
        if (!engineReady) {
            return false
        }

        val builder = Builder()
            .setSession("UniqueRoute Android")
            .setMtu(HevConfigWriter.TUN_MTU)
            .addAddress(HevConfigWriter.TUN_IPV4, HevConfigWriter.TUN_PREFIX)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(HevConfigWriter.MAPDNS_ADDRESS)
            .setBlocking(true)

        // CRITICAL: Allowlist mode ONLY. Never mix addDisallowedApplication() and never include our own package.
        var addedApps = 0
        for (pkg in cfg.selectedPackages) {
            if (pkg == packageName) continue
            try {
                builder.addAllowedApplication(pkg)
                addedApps++
            } catch (_: PackageManager.NameNotFoundException) {
                app.logger.warn("VPN", "Skipping uninstalled package: $pkg")
            }
        }

        // CRITICAL: Never establish() with an empty allowlist (Android turns it into a full-device tunnel!)
        if (addedApps == 0) {
            app.logger.error("VPN", "No valid installed target apps remaining in allowlist; aborting VPN.")
            return false
        }

        val pfd = try {
            builder.establish()
        } catch (e: Exception) {
            app.logger.error("VPN", "VpnService.Builder.establish() failed: ${e.message}")
            return false
        }

        if (pfd == null) {
            app.logger.error("VPN", "VPN permission revoked or denied by system.")
            return false
        }

        vpnInterface = pfd
        val hevConfigFile = HevConfigWriter.writeConfig(
            context = this,
            localSocksPort = cfg.localSocksPort,
            lowRamMode = cfg.lowRamMode
        )

        return try {
            val started = TProxyService.TProxyStartService(hevConfigFile.absolutePath, pfd.fd)
            if (!started) {
                app.logger.error("HEV", "TProxyStartService returned false")
                false
            } else {
                app.logger.success(
                    "VPN",
                    "Split-tunnel ACTIVE for $addedApps app(s) -> 127.0.0.1:${cfg.localSocksPort} (mapdns ${HevConfigWriter.MAPDNS_ADDRESS})"
                )
                true
            }
        } catch (t: Throwable) {
            app.logger.error("HEV", "Failed to start native hev-socks5-tunnel: ${t.message}")
            false
        }
    }

    private suspend fun stopTunnelAndEngine(revoked: Boolean) {
        stopTProxySafely()
        closeTunFd()
        app.coordinator.stopEngine(revoked = revoked)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    private fun stopTProxySafely() {
        runCatching {
            if (TProxyService.TProxyIsRunning()) {
                TProxyService.TProxyStopService()
            }
        }
    }

    private fun closeTunFd() {
        runCatching { vpnInterface?.close() }
        vpnInterface = null
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "UniqueRoute VPN Tunnel",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Persistent status and one-tap IP rotation for UniqueRoute Android"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun updateNotification(snap: EngineSnapshot) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(snap))
    }

    private fun buildNotification(snap: EngineSnapshot): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val rotateIntent = Intent(this, UniqueRouteVpnService::class.java).apply {
            action = ACTION_ROTATE
        }
        val rotatePi = PendingIntent.getService(
            this, 1, rotateIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, UniqueRouteVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = when (snap.state) {
            ConnectionState.CONNECTED -> "Active: ${snap.activeExitIp ?: "—"}"
            ConnectionState.ROTATING -> "Rotating IP (Kill-Switch ON)"
            ConnectionState.CONNECTING -> "Connecting UniqueRoute..."
            ConnectionState.REVOKED -> "VPN Revoked"
            ConnectionState.ERROR -> "Tunnel Error"
            ConnectionState.DISCONNECTED -> "Disconnected"
        }

        val subtitle = buildString {
            append(snap.activeSource?.label ?: "No Source")
            if (snap.activeLatencyMs > 0) append(" • ${snap.activeLatencyMs}ms")
            append(" • Used: ${snap.usedCount}")
            append(" • Warm: ${snap.warmQueueCount}")
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_rotate)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(R.drawable.ic_tile_rotate, "Refresh IP", rotatePi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", stopPi)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "uniqueroute_vpn_channel"
        const val NOTIFICATION_ID = 4107
        const val ACTION_START = "com.uniqueroute.android.action.START"
        const val ACTION_STOP = "com.uniqueroute.android.action.STOP"
        const val ACTION_ROTATE = "com.uniqueroute.android.action.ROTATE"

        fun start(context: Context) {
            val intent = Intent(context, UniqueRouteVpnService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, UniqueRouteVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun rotate(context: Context) {
            val intent = Intent(context, UniqueRouteVpnService::class.java).apply {
                action = ACTION_ROTATE
            }
            context.startService(intent)
        }
    }
}
