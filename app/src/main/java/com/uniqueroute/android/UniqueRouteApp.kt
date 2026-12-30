package com.uniqueroute.android

import android.app.Application
import com.uniqueroute.android.core.EngineCoordinator
import com.uniqueroute.android.data.ConfigStore
import com.uniqueroute.android.data.LoggerStore
import com.uniqueroute.android.data.UsedIpStore

class UniqueRouteApp : Application() {
    lateinit var configStore: ConfigStore
        private set
    lateinit var usedIpStore: UsedIpStore
        private set
    lateinit var logger: LoggerStore
        private set
    lateinit var coordinator: EngineCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        configStore = ConfigStore(this)
        usedIpStore = UsedIpStore(this)
        logger = LoggerStore()
        coordinator = EngineCoordinator(this, configStore, usedIpStore, logger)
        logger.info("App", "UniqueRoute Android initialized (${usedIpStore.usedCount.value} historical IPs loaded)")
    }
}
