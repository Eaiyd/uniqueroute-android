package com.uniqueroute.android.core

import android.content.Context
import com.uniqueroute.android.data.ApiTestResult
import com.uniqueroute.android.data.ConfigStore
import com.uniqueroute.android.data.ConnectionState
import com.uniqueroute.android.data.EngineSnapshot
import com.uniqueroute.android.data.IpRecordStatus
import com.uniqueroute.android.data.IpValidator
import com.uniqueroute.android.data.LoggerStore
import com.uniqueroute.android.data.ProxyCandidate
import com.uniqueroute.android.data.ProxySource
import com.uniqueroute.android.data.SelfTestResult
import com.uniqueroute.android.data.UsedIpStore
import com.uniqueroute.android.data.VerifiedCandidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class EngineCoordinator(
    private val context: Context,
    val configStore: ConfigStore,
    val usedIpStore: UsedIpStore,
    val logger: LoggerStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMutex = Mutex()

    @Volatile
    private var socketProtector: (Socket) -> Boolean = { true }

    val torController = TorController(context, logger)
    private val scraper = ProxyScraperService(logger)
    val healthPool = HealthCheckPool(usedIpStore, logger) { socketProtector(it) }
    val localSocks = LocalSocks5Server(logger) { socketProtector(it) }

    private val _snapshot = MutableStateFlow(EngineSnapshot())
    val snapshot: StateFlow<EngineSnapshot> = _snapshot.asStateFlow()

    private var rawFeedCandidates: List<ProxyCandidate> = emptyList()
    private var feedCursor = 0
    private var torCandidates: List<ProxyCandidate> = emptyList()
    private var torCursor = 0

    private var poolKeeperJob: Job? = null
    private var currentActive: VerifiedCandidate? = null

    init {
        scope.launch {
            usedIpStore.usedCount.collect { used ->
                _snapshot.update { it.copy(usedCount = used) }
            }
        }
        scope.launch {
            usedIpStore.skippedCount.collect { skipped ->
                _snapshot.update { it.copy(skippedCount = skipped) }
            }
        }
        scope.launch {
            healthPool.warmCount.collect { warm ->
                _snapshot.update { it.copy(warmQueueCount = warm) }
            }
        }
        scope.launch {
            torController.bootstrapped.collect { boot ->
                _snapshot.update { it.copy(torBootstrapped = boot) }
            }
        }
        scope.launch {
            torController.bootstrapProgress.collect { pct ->
                _snapshot.update { it.copy(torBootstrapProgress = pct) }
            }
        }
        scope.launch {
            torController.exitCount.collect { cnt ->
                _snapshot.update { it.copy(torExitCount = cnt) }
            }
        }
    }

    fun attachSocketProtector(protector: (Socket) -> Boolean) {
        socketProtector = protector
    }

    fun detachSocketProtector() {
        socketProtector = { true }
    }

    suspend fun detectAndBlockSelfIp(): String? = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val ip = HealthCheckPool.fetchDirectIp(cfg.checkTimeoutSeconds * 1000) { socketProtector(it) }
        if (ip != null) {
            usedIpStore.logEvent(
                ip = ip,
                source = "DIRECT",
                status = IpRecordStatus.SELF_IP_BLOCKED,
                note = "Phone real ISP/mobile IP permanently blocked"
            )
            _snapshot.update { it.copy(selfIp = ip) }
            logger.success("SelfIP", "Detected & blocked real IP: $ip")
        } else {
            logger.warn("SelfIP", "Could not detect direct ISP IP right now")
        }
        ip
    }

    suspend fun refreshFeedsNow(): Int = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        rawFeedCandidates = scraper.fetchAllFeeds(
            socks5Urls = cfg.socks5FeedUrls,
            httpUrls = cfg.httpFeedUrls,
            enableSocks5 = cfg.enableSocks5Feeds,
            enableHttp = cfg.enableHttpFeeds
        )
        feedCursor = 0
        _snapshot.update { it.copy(rawPoolCount = rawFeedCandidates.size + torCandidates.size) }
        rawFeedCandidates.size
    }

    suspend fun startEngine(): Boolean = withContext(Dispatchers.IO) {
        stateMutex.withLock {
            val cfg = configStore.current
            if (cfg.selectedPackages.isEmpty()) {
                val msg = "Select at least 1 target app before connecting"
                logger.error("Engine", msg)
                _snapshot.update {
                    it.copy(
                        state = ConnectionState.ERROR,
                        lastError = msg,
                        statusDetail = msg
                    )
                }
                return@withLock false
            }

            _snapshot.update {
                it.copy(
                    state = ConnectionState.CONNECTING,
                    lastError = null,
                    killSwitchActive = true,
                    statusDetail = "Initializing kill-switch proxy & self-IP block..."
                )
            }

            localSocks.setConnectTimeoutMs(cfg.checkTimeoutSeconds * 1000)
            localSocks.setUpstream(null, blockTraffic = true)
            if (!localSocks.start(cfg.localSocksPort)) {
                val msg = "Failed to bind local SOCKS5 on 127.0.0.1:${cfg.localSocksPort}"
                _snapshot.update {
                    it.copy(state = ConnectionState.ERROR, lastError = msg, statusDetail = msg)
                }
                return@withLock false
            }

            // Detect real phone IP so it is strictly blocked forever
            detectAndBlockSelfIp()

            // Start Tor if enabled and binary exists
            if (cfg.enableTor && torController.isBinaryAvailable()) {
                _snapshot.update { it.copy(statusDetail = "Bootstrapping embedded Tor...") }
                val torOk = torController.start(cfg.torSocksPort, cfg.torControlPort)
                if (torOk) {
                    torCandidates = torController.fetchExitRelayCandidates()
                    torCursor = 0
                }
            }

            // Scrape public proxy feeds if enabled
            if (cfg.enableSocks5Feeds || cfg.enableHttpFeeds) {
                _snapshot.update { it.copy(statusDetail = "Fetching free proxy feeds...") }
                refreshFeedsNow()
            }

            _snapshot.update {
                it.copy(
                    rawPoolCount = rawFeedCandidates.size + torCandidates.size,
                    statusDetail = "Acquiring first unused verified IP..."
                )
            }

            val acquired = acquireAndLockNextIp(manualBlacklistCurrent = false)
            if (!acquired) {
                val msg = "No unused live IP found after ${cfg.maxAutoRetries} attempts. Check network or proxy feeds."
                _snapshot.update {
                    it.copy(state = ConnectionState.ERROR, lastError = msg, statusDetail = msg)
                }
                return@withLock false
            }

            startWarmPoolKeeper()
            true
        }
    }

    suspend fun stopEngine(revoked: Boolean = false) = withContext(Dispatchers.IO) {
        stateMutex.withLock {
            poolKeeperJob?.cancel()
            poolKeeperJob = null
            localSocks.stop()
            torController.stop()
            healthPool.clear()
            currentActive = null

            val targetState = if (revoked) ConnectionState.REVOKED else ConnectionState.DISCONNECTED
            val detail = if (revoked) {
                "Disconnected — another VPN took Android's VPN slot"
            } else {
                "Disconnected — all traffic uses normal internet"
            }
            _snapshot.update {
                it.copy(
                    state = targetState,
                    activeExitIp = null,
                    activeSource = null,
                    activeLatencyMs = -1L,
                    killSwitchActive = true,
                    statusDetail = detail
                )
            }
            logger.info("Engine", detail)
        }
    }

    suspend fun rotateAndBlacklistCurrent(reason: String = "Manual refresh"): Boolean =
        withContext(Dispatchers.IO) {
            stateMutex.withLock {
                if (_snapshot.value.state == ConnectionState.DISCONNECTED ||
                    _snapshot.value.state == ConnectionState.REVOKED
                ) {
                    logger.warn("Engine", "Cannot rotate while disconnected")
                    return@withLock false
                }
                // Engage fail-closed kill-switch immediately and drop active sockets
                localSocks.setUpstream(null, blockTraffic = true)
                val closedSockets = localSocks.forceCloseAllRelays()
                _snapshot.update {
                    it.copy(
                        state = ConnectionState.ROTATING,
                        killSwitchActive = true,
                        statusDetail = "Kill-switch ON ($closedSockets relays closed) — finding fresh IP..."
                    )
                }
                logger.info("Engine", "$reason — severed $closedSockets active relay sockets")

                val ok = acquireAndLockNextIp(manualBlacklistCurrent = true)
                if (!ok) {
                    _snapshot.update {
                        it.copy(
                            state = ConnectionState.ERROR,
                            lastError = "Rotation failed: no fresh IP available (kill-switch holding)",
                            statusDetail = "Rotation exhausted — traffic blocked by kill-switch"
                        )
                    }
                }
                ok
            }
        }

    private suspend fun acquireAndLockNextIp(manualBlacklistCurrent: Boolean): Boolean {
        val cfg = configStore.current
        if (manualBlacklistCurrent) {
            currentActive?.let { prev ->
                usedIpStore.logEvent(
                    ip = prev.exitIp,
                    source = prev.candidate.source.label,
                    status = IpRecordStatus.MANUAL_SKIP,
                    latencyMs = prev.latencyMs,
                    note = "Blacklisted on manual rotate"
                )
            }
        }

        // 1. Fast path: pop from Warm Pool
        val pooled = healthPool.dequeue()
        if (pooled != null) {
            return lockVerifiedCandidate(pooled)
        }

        // 2. Active probe loop across public feeds + Tor ExitNodes pinning
        val timeoutMs = cfg.checkTimeoutSeconds * 1000
        for (attempt in 1..cfg.maxAutoRetries) {
            // Try public feed candidates first (fast warm-up)
            val nextFeed = nextFeedBatch(batchSize = 1)
            if (nextFeed.isNotEmpty()) {
                val cand = nextFeed.first()
                val verified = healthPool.verifyCandidate(cand, timeoutMs)
                if (verified != null) {
                    if (usedIpStore.isBlocked(verified.exitIp)) {
                        usedIpStore.logEvent(
                            ip = verified.exitIp,
                            source = cand.source.label,
                            status = IpRecordStatus.DUPLICATE_SKIPPED,
                            latencyMs = verified.latencyMs
                        )
                        continue
                    }
                    if (lockVerifiedCandidate(verified)) return true
                }
            }

            // Try Tor ExitNodes pinning if Tor is ready
            if (cfg.enableTor && torController.bootstrapped.value) {
                val fpCand = nextTorCandidate()
                if (fpCand?.torFingerprint != null) {
                    if (torController.pinExitRelay(fpCand.torFingerprint)) {
                        val verified = healthPool.verifyCandidate(fpCand, (timeoutMs * 2).coerceAtLeast(10_000))
                        if (verified != null) {
                            if (usedIpStore.isBlocked(verified.exitIp)) {
                                usedIpStore.logEvent(
                                    ip = verified.exitIp,
                                    source = ProxySource.TOR.label,
                                    status = IpRecordStatus.DUPLICATE_SKIPPED,
                                    latencyMs = verified.latencyMs
                                )
                                continue
                            }
                            if (lockVerifiedCandidate(verified)) return true
                        }
                    }
                }
            }

            if (attempt % 5 == 0) {
                _snapshot.update {
                    it.copy(statusDetail = "Probing fresh IP (attempt $attempt/${cfg.maxAutoRetries})...")
                }
            }
        }
        return false
    }

    private suspend fun lockVerifiedCandidate(verified: VerifiedCandidate): Boolean {
        val reserved = usedIpStore.recordIfNew(
            ip = verified.exitIp,
            source = verified.candidate.source.label,
            status = IpRecordStatus.USED,
            latencyMs = verified.latencyMs,
            note = "Active exit locked"
        )
        if (!reserved) {
            return false
        }
        currentActive = verified
        localSocks.setUpstream(verified.candidate, blockTraffic = false)
        _snapshot.update {
            it.copy(
                state = ConnectionState.CONNECTED,
                activeExitIp = verified.exitIp,
                activeSource = verified.candidate.source,
                activeLatencyMs = verified.latencyMs,
                killSwitchActive = true,
                lastError = null,
                statusDetail = "Connected via ${verified.candidate.source.label} (${verified.latencyMs}ms)"
            )
        }
        logger.success(
            "Engine",
            "LOCKED ${verified.exitIp} via ${verified.candidate.source.label} (${verified.latencyMs}ms)"
        )
        return true
    }

    private fun startWarmPoolKeeper() {
        poolKeeperJob?.cancel()
        poolKeeperJob = scope.launch {
            while (isActive) {
                val cfg = configStore.current
                val st = _snapshot.value.state
                if (st == ConnectionState.CONNECTED && healthPool.currentQueueSize() < cfg.warmPoolTarget) {
                    val batch = nextFeedBatch(batchSize = cfg.warmPoolTarget * 6)
                    if (batch.isNotEmpty()) {
                        healthPool.fillWarmPool(
                            candidates = batch,
                            targetSize = cfg.warmPoolTarget,
                            timeoutMs = cfg.checkTimeoutSeconds * 1000,
                            maxConcurrency = cfg.maxConcurrentChecks
                        )
                    } else if (cfg.enableSocks5Feeds || cfg.enableHttpFeeds) {
                        refreshFeedsNow()
                    }
                }
                delay(4000L)
            }
        }
    }

    private fun nextFeedBatch(batchSize: Int): List<ProxyCandidate> {
        if (rawFeedCandidates.isEmpty()) return emptyList()
        if (feedCursor >= rawFeedCandidates.size) feedCursor = 0
        val end = (feedCursor + batchSize).coerceAtMost(rawFeedCandidates.size)
        val slice = rawFeedCandidates.subList(feedCursor, end)
        feedCursor = end
        return slice
    }

    private suspend fun nextTorCandidate(): ProxyCandidate? {
        if (torCandidates.isEmpty() || torCursor >= torCandidates.size) {
            torCandidates = torController.fetchExitRelayCandidates()
            torCursor = 0
            _snapshot.update { it.copy(rawPoolCount = rawFeedCandidates.size + torCandidates.size) }
        }
        if (torCandidates.isEmpty()) return null
        return torCandidates[torCursor++]
    }

    suspend fun clearUnusedCache() = withContext(Dispatchers.IO) {
        healthPool.clear()
        rawFeedCandidates = emptyList()
        torCandidates = emptyList()
        feedCursor = 0
        torCursor = 0
        _snapshot.update { it.copy(rawPoolCount = 0) }
        logger.info("Cache", "Cleared unused candidate cache (used_ips.txt untouched)")
    }

    suspend fun runNoLeakSelfTest(): SelfTestResult = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val start = System.currentTimeMillis()
        val directIp = HealthCheckPool.fetchDirectIp(cfg.checkTimeoutSeconds * 1000) { socketProtector(it) }
            ?: _snapshot.value.selfIp

        val localCand = ProxyCandidate("127.0.0.1", cfg.localSocksPort, ProxySource.SOCKS5)
        val proxiedIp = healthPool.probeExitIpViaProxy(localCand, cfg.checkTimeoutSeconds * 1000)
        val latency = System.currentTimeMillis() - start

        val result = when {
            proxiedIp == null -> SelfTestResult(
                passed = false,
                directIp = directIp,
                proxiedIp = null,
                latencyMs = latency,
                message = "FAIL — Local proxy did not return an exit IP (kill-switch blocking or disconnected)."
            )
            directIp != null && directIp == proxiedIp -> SelfTestResult(
                passed = false,
                directIp = directIp,
                proxiedIp = proxiedIp,
                latencyMs = latency,
                message = "FAIL — Proxied IP matches direct ISP IP! Traffic leak detected."
            )
            else -> SelfTestResult(
                passed = true,
                directIp = directIp,
                proxiedIp = proxiedIp,
                latencyMs = latency,
                message = "PASS — Exit IP ($proxiedIp) differs from direct IP (${directIp ?: "unknown"})."
            )
        }
        logger.info("SelfTest", result.message)
        result
    }

    suspend fun runApiTest(rawUrl: String): ApiTestResult = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val urlStr = rawUrl.trim()
        val start = System.currentTimeMillis()
        var raw: Socket? = null
        var ssl: SSLSocket? = null
        return@withContext try {
            val url = URL(urlStr)
            val isHttps = url.protocol.equals("https", ignoreCase = true)
            val host = url.host
            val port = if (url.port > 0) url.port else if (isHttps) 443 else 80
            val path = buildString {
                append(if (url.path.isNullOrEmpty()) "/" else url.path)
                if (!url.query.isNullOrEmpty()) append("?${url.query}")
            }

            raw = Socket()
            socketProtector(raw)
            raw.connect(InetSocketAddress("127.0.0.1", cfg.localSocksPort), cfg.checkTimeoutSeconds * 1000)
            raw.soTimeout = cfg.checkTimeoutSeconds * 1000

            if (!HealthCheckPool.performSocks5Handshake(raw, host, port)) {
                return@withContext ApiTestResult(
                    url = urlStr,
                    statusCode = null,
                    latencyMs = System.currentTimeMillis() - start,
                    error = "SOCKS5 upstream handshake failed or blocked by kill-switch"
                )
            }

            val ioSocket: Socket = if (isHttps) {
                val sf = SSLSocketFactory.getDefault() as SSLSocketFactory
                (sf.createSocket(raw, host, port, true) as SSLSocket).also {
                    it.soTimeout = cfg.checkTimeoutSeconds * 1000
                    it.startHandshake()
                    ssl = it
                }
            } else {
                raw
            }

            val req = "GET $path HTTP/1.1\r\nHost: $host\r\nConnection: close\r\nUser-Agent: UniqueRoute-Test/1.0\r\n\r\n"
            ioSocket.outputStream.write(req.toByteArray(Charsets.US_ASCII))
            ioSocket.outputStream.flush()

            val statusLine = BufferedReader(InputStreamReader(ioSocket.inputStream, Charsets.UTF_8)).readLine()
            val code = statusLine?.split(" ")?.getOrNull(1)?.toIntOrNull()
            val latency = System.currentTimeMillis() - start
            val res = ApiTestResult(urlStr, code, latency, if (code == null) "Invalid HTTP response" else null)
            logger.info("ApiTest", "${url.host} -> HTTP ${code ?: "ERR"} (${latency}ms)")
            res
        } catch (e: Exception) {
            val res = ApiTestResult(urlStr, null, System.currentTimeMillis() - start, e.message ?: "Timeout/Error")
            logger.warn("ApiTest", "Test failed: ${res.error}")
            res
        } finally {
            runCatching { ssl?.close() }
            runCatching { raw?.close() }
        }
    }
}
