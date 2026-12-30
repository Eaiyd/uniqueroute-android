package com.uniqueroute.android.vpn

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.uniqueroute.android.UniqueRouteApp
import com.uniqueroute.android.data.ConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class UniqueRouteTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null

    private val app: UniqueRouteApp get() = application as UniqueRouteApp

    override fun onStartListening() {
        super.onStartListening()
        stateJob?.cancel()
        stateJob = scope.launch {
            app.coordinator.snapshot.collect { snap ->
                val tile = qsTile ?: return@collect
                when (snap.state) {
                    ConnectionState.CONNECTED -> {
                        tile.state = Tile.STATE_ACTIVE
                        tile.label = "Rotate IP"
                        tile.subtitle = snap.activeExitIp ?: "Connected"
                    }
                    ConnectionState.ROTATING -> {
                        tile.state = Tile.STATE_ACTIVE
                        tile.label = "Rotating..."
                        tile.subtitle = "Kill-Switch ON"
                    }
                    ConnectionState.CONNECTING -> {
                        tile.state = Tile.STATE_ACTIVE
                        tile.label = "Connecting..."
                        tile.subtitle = "UniqueRoute"
                    }
                    else -> {
                        tile.state = Tile.STATE_INACTIVE
                        tile.label = "Rotate IP"
                        tile.subtitle = "Disconnected"
                    }
                }
                tile.updateTile()
            }
        }
    }

    override fun onStopListening() {
        stateJob?.cancel()
        stateJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val snap = app.coordinator.snapshot.value
        if (snap.state == ConnectionState.CONNECTED || snap.state == ConnectionState.ERROR) {
            UniqueRouteVpnService.rotate(this)
        } else {
            val launch = packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) {
                startActivityAndCollapse(launch)
            }
        }
    }

    override fun onDestroy() {
        stateJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
