package com.uniqueroute.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class ConfigStore(context: Context) {
    private val dataDir = File(context.filesDir, "data").apply { mkdirs() }
    private val configFile = File(dataDir, "config.json")
    private val mutex = Mutex()

    private val _config = MutableStateFlow(loadFromDisk())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    val current: AppConfig get() = _config.value

    suspend fun update(transform: (AppConfig) -> AppConfig): AppConfig {
        return mutex.withLock {
            val next = sanitize(transform(_config.value))
            saveToDisk(next)
            _config.value = next
            next
        }
    }

    private fun sanitize(cfg: AppConfig): AppConfig {
        return cfg.copy(
            localSocksPort = cfg.localSocksPort.coerceIn(1024, 65535),
            torSocksPort = cfg.torSocksPort.coerceIn(1024, 65535),
            torControlPort = cfg.torControlPort.coerceIn(1024, 65535),
            checkTimeoutSeconds = cfg.checkTimeoutSeconds.coerceIn(2, 30),
            maxConcurrentChecks = cfg.maxConcurrentChecks.coerceIn(1, 32),
            warmPoolTarget = cfg.warmPoolTarget.coerceIn(1, 20),
            maxAutoRetries = cfg.maxAutoRetries.coerceIn(1, 200),
            socks5FeedUrls = cfg.socks5FeedUrls.map { it.trim() }.filter { it.startsWith("http") },
            httpFeedUrls = cfg.httpFeedUrls.map { it.trim() }.filter { it.startsWith("http") }
        )
    }

    private fun loadFromDisk(): AppConfig {
        if (!configFile.exists()) return AppConfig()
        return runCatching {
            val json = JSONObject(configFile.readText(Charsets.UTF_8))
            AppConfig(
                selectedPackages = json.optJSONArray("selectedPackages").toStringSet(),
                enableTor = json.optBoolean("enableTor", true),
                enableSocks5Feeds = json.optBoolean("enableSocks5Feeds", true),
                enableHttpFeeds = json.optBoolean("enableHttpFeeds", true),
                socks5FeedUrls = json.optJSONArray("socks5FeedUrls")
                    ?.toStringList()
                    ?.takeIf { it.isNotEmpty() }
                    ?: AppConfig.DEFAULT_SOCKS5_FEEDS,
                httpFeedUrls = json.optJSONArray("httpFeedUrls")
                    ?.toStringList()
                    ?.takeIf { it.isNotEmpty() }
                    ?: AppConfig.DEFAULT_HTTP_FEEDS,
                localSocksPort = json.optInt("localSocksPort", 10808),
                torSocksPort = json.optInt("torSocksPort", 19050),
                torControlPort = json.optInt("torControlPort", 19051),
                checkTimeoutSeconds = json.optInt("checkTimeoutSeconds", 6),
                maxConcurrentChecks = json.optInt("maxConcurrentChecks", 10),
                warmPoolTarget = json.optInt("warmPoolTarget", 5),
                maxAutoRetries = json.optInt("maxAutoRetries", 50),
                lowRamMode = json.optBoolean("lowRamMode", true),
                lastApiTestUrl = json.optString("lastApiTestUrl", "https://api.ipify.org?format=json")
            )
        }.getOrElse { AppConfig() }
    }

    private fun saveToDisk(cfg: AppConfig) {
        val json = JSONObject().apply {
            put("selectedPackages", JSONArray(cfg.selectedPackages.toList().sorted()))
            put("enableTor", cfg.enableTor)
            put("enableSocks5Feeds", cfg.enableSocks5Feeds)
            put("enableHttpFeeds", cfg.enableHttpFeeds)
            put("socks5FeedUrls", JSONArray(cfg.socks5FeedUrls))
            put("httpFeedUrls", JSONArray(cfg.httpFeedUrls))
            put("localSocksPort", cfg.localSocksPort)
            put("torSocksPort", cfg.torSocksPort)
            put("torControlPort", cfg.torControlPort)
            put("checkTimeoutSeconds", cfg.checkTimeoutSeconds)
            put("maxConcurrentChecks", cfg.maxConcurrentChecks)
            put("warmPoolTarget", cfg.warmPoolTarget)
            put("maxAutoRetries", cfg.maxAutoRetries)
            put("lowRamMode", cfg.lowRamMode)
            put("lastApiTestUrl", cfg.lastApiTestUrl)
        }
        val tmp = File(dataDir, "config.json.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(json.toString(2).toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(configFile)) {
            configFile.writeText(json.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun JSONArray?.toStringSet(): Set<String> {
        if (this == null) return emptySet()
        val set = LinkedHashSet<String>()
        for (i in 0 until length()) {
            val v = optString(i).trim()
            if (v.isNotEmpty()) set.add(v)
        }
        return set
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val list = ArrayList<String>(length())
        for (i in 0 until length()) {
            val v = optString(i).trim()
            if (v.isNotEmpty()) list.add(v)
        }
        return list
    }
}
