package com.uniqueroute.android.core

import android.content.Context
import com.uniqueroute.android.R
import com.uniqueroute.android.data.LoggerStore
import com.uniqueroute.android.data.ProxyCandidate
import com.uniqueroute.android.data.ProxySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

class TorController(
    private val context: Context,
    private val logger: LoggerStore
) {
    private val torDataDir = File(context.filesDir, "tor-data").apply { mkdirs() }
    private val torrcFile = File(torDataDir, "torrc")
    private val cookieFile = File(torDataDir, "control_auth_cookie")
    private val geoIpFile = File(torDataDir, "geoip")
    private val mutex = Mutex()

    @Volatile
    private var torProcess: Process? = null

    @Volatile
    private var activeSocksPort: Int = 19050

    @Volatile
    private var activeControlPort: Int = 19051

    @Volatile
    private var lastNewNymMs: Long = 0L

    private val _bootstrapped = MutableStateFlow(false)
    val bootstrapped: StateFlow<Boolean> = _bootstrapped.asStateFlow()

    private val _bootstrapProgress = MutableStateFlow(0)
    val bootstrapProgress: StateFlow<Int> = _bootstrapProgress.asStateFlow()

    private val _exitCount = MutableStateFlow(0)
    val exitCount: StateFlow<Int> = _exitCount.asStateFlow()

    private val triedFingerprints = LinkedHashSet<String>()

    fun binaryFile(): File = File(context.applicationInfo.nativeLibraryDir, "libtor.so")

    fun isBinaryAvailable(): Boolean = binaryFile().exists() && binaryFile().canExecute()

    suspend fun start(socksPort: Int, controlPort: Int): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (torProcess?.isAlive == true && _bootstrapped.value) {
                return@withLock true
            }
            stopLocked()
            activeSocksPort = socksPort
            activeControlPort = controlPort

            val bin = binaryFile()
            if (!bin.exists()) {
                logger.error("Tor", "libtor.so not found at ${bin.absolutePath}")
                return@withLock false
            }

            ensureGeoIpExtracted()
            writeTorrc(socksPort, controlPort)

            try {
                logger.info("Tor", "Launching libtor.so (SOCKS $socksPort / Control $controlPort)...")
                val pb = ProcessBuilder(bin.absolutePath, "-f", torrcFile.absolutePath)
                    .directory(torDataDir)
                    .redirectErrorStream(true)
                pb.environment()["HOME"] = torDataDir.absolutePath
                val proc = pb.start()
                torProcess = proc

                val reader = BufferedReader(InputStreamReader(proc.inputStream))
                val startTime = System.currentTimeMillis()
                val timeoutMs = 90_000L

                while (System.currentTimeMillis() - startTime < timeoutMs) {
                    if (!proc.isAlive) {
                        logger.error("Tor", "libtor.so exited unexpectedly (code ${proc.exitValue()})")
                        return@withLock false
                    }
                    if (reader.ready()) {
                        val line = reader.readLine() ?: break
                        parseBootstrapLine(line)
                        if (_bootstrapped.value) {
                            break
                        }
                    } else {
                        delay(150)
                    }
                }

                // Drain remaining stdout asynchronously so Tor never blocks on full pipe buffer
                Thread {
                    runCatching {
                        while (proc.isAlive) {
                            val line = reader.readLine() ?: break
                            parseBootstrapLine(line)
                        }
                    }
                }.apply { isDaemon = true; start() }

                if (_bootstrapped.value) {
                    logger.success("Tor", "Bootstrapped 100% — ControlPort cookie auth ready")
                    true
                } else {
                    logger.warn("Tor", "Tor bootstrap timed out after 90s (${_bootstrapProgress.value}%)")
                    false
                }
            } catch (e: Exception) {
                logger.error("Tor", "Failed to start libtor.so: ${e.message}")
                stopLocked()
                false
            }
        }
    }

    private fun parseBootstrapLine(line: String) {
        val match = Regex("Bootstrapped (\\d+)%").find(line)
        if (match != null) {
            val pct = match.groupValues[1].toIntOrNull() ?: 0
            _bootstrapProgress.value = pct
            if (pct == 100) {
                _bootstrapped.value = true
            }
            if (pct in listOf(5, 25, 50, 75, 100)) {
                logger.info("Tor", "Bootstrap progress: $pct%")
            }
        } else if (line.contains("[err]")) {
            logger.error("Tor", line.substringAfter("[err]").trim())
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        mutex.withLock { stopLocked() }
    }

    private fun stopLocked() {
        runCatching {
            if (torProcess?.isAlive == true && cookieFile.exists()) {
                sendControlCommands(listOf("SIGNAL SHUTDOWN"))
            }
        }
        runCatching {
            torProcess?.destroy()
        }
        torProcess = null
        _bootstrapped.value = false
        _bootstrapProgress.value = 0
        triedFingerprints.clear()
    }

    /**
     * Queries Tor ControlPort for live Exit + Running relay fingerprints and returns candidates.
     */
    suspend fun fetchExitRelayCandidates(maxCount: Int = 250): List<ProxyCandidate> =
        withContext(Dispatchers.IO) {
            if (!_bootstrapped.value) return@withContext emptyList()
            val lines = sendControlCommands(listOf("GETINFO ns/all")) ?: return@withContext emptyList()
            val fingerprints = ArrayList<String>()
            var currentFp: String? = null
            var isExit = false
            var isRunning = false
            var isValid = false

            for (raw in lines) {
                val line = raw.trim()
                if (line.startsWith("r ")) {
                    if (currentFp != null && isExit && isRunning && isValid) {
                        fingerprints.add(currentFp)
                    }
                    val parts = line.split(" ")
                    currentFp = if (parts.size >= 3) base64ToHexFingerprint(parts[2]) else null
                    isExit = false
                    isRunning = false
                    isValid = false
                } else if (line.startsWith("s ")) {
                    isExit = line.contains(" Exit")
                    isRunning = line.contains(" Running")
                    isValid = line.contains(" Valid")
                }
            }
            if (currentFp != null && isExit && isRunning && isValid) {
                fingerprints.add(currentFp)
            }

            _exitCount.value = fingerprints.size
            val fresh = fingerprints.filter { !triedFingerprints.contains(it) }.shuffled()
            logger.info("Tor", "Indexed ${fingerprints.size} live Exit relays (${fresh.size} untried)")
            fresh.take(maxCount).map { fp ->
                ProxyCandidate(
                    host = "127.0.0.1",
                    port = activeSocksPort,
                    source = ProxySource.TOR,
                    torFingerprint = fp
                )
            }
        }

    /**
     * Pins Tor to a specific exit relay fingerprint with StrictNodes=1 and respects 10s NEWNYM cooldown.
     */
    suspend fun pinExitRelay(fingerprint: String): Boolean = withContext(Dispatchers.IO) {
        if (!_bootstrapped.value) return@withContext false
        triedFingerprints.add(fingerprint)
        val elapsed = System.currentTimeMillis() - lastNewNymMs
        if (elapsed < 10_200L && lastNewNymMs > 0L) {
            delay(10_200L - elapsed)
        }
        val res = sendControlCommands(
            listOf(
                "SETCONF ExitNodes=\$$fingerprint StrictNodes=1",
                "SIGNAL NEWNYM"
            )
        )
        lastNewNymMs = System.currentTimeMillis()
        val ok = res != null && res.any { it.startsWith("250") }
        if (ok) {
            logger.info("Tor", "Pinned ExitNode $${fingerprint.take(10)}... + NEWNYM")
        } else {
            logger.warn("Tor", "Failed pinning ExitNode $${fingerprint.take(10)}...")
        }
        ok
    }

    suspend fun clearExitPin(): Boolean = withContext(Dispatchers.IO) {
        if (!_bootstrapped.value) return@withContext false
        val res = sendControlCommands(listOf("RESETCONF ExitNodes StrictNodes"))
        res != null && res.any { it.startsWith("250") }
    }

    private fun sendControlCommands(commands: List<String>): List<String>? {
        if (!cookieFile.exists()) return null
        return runCatching {
            val cookieHex = cookieFile.readBytes().joinToString("") { "%02x".format(it) }
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", activeControlPort), 4000)
                socket.soTimeout = 10_000
                val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

                writer.write("AUTHENTICATE $cookieHex\r\n")
                writer.flush()
                val authResp = reader.readLine() ?: return null
                if (!authResp.startsWith("250")) {
                    logger.error("Tor", "ControlPort auth failed: $authResp")
                    return null
                }

                val output = ArrayList<String>()
                for (cmd in commands) {
                    writer.write("$cmd\r\n")
                    writer.flush()
                    var inData = false
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (inData) {
                            if (line == ".") {
                                inData = false
                            } else {
                                output.add(line)
                            }
                        } else {
                            output.add(line)
                            if (line.startsWith("250+")) {
                                inData = true
                            } else if (line.matches(Regex("^\\d{3} .*"))) {
                                break
                            }
                        }
                    }
                }
                writer.write("QUIT\r\n")
                writer.flush()
                output
            }
        }.onFailure {
            logger.warn("Tor", "ControlPort error: ${it.message}")
        }.getOrNull()
    }

    private fun ensureGeoIpExtracted() {
        if (geoIpFile.exists() && geoIpFile.length() > 100_000L) return
        val resId = context.resources.getIdentifier("geoip", "raw", context.packageName)
        if (resId == 0) {
            logger.warn("Tor", "res/raw/geoip not bundled — Tor will operate without local GeoIP")
            return
        }
        runCatching {
            context.resources.openRawResource(resId).use { input ->
                geoIpFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }.onFailure {
            logger.warn("Tor", "Failed extracting geoip: ${it.message}")
        }
    }

    private fun writeTorrc(socksPort: Int, controlPort: Int) {
        val geoLine = if (geoIpFile.exists()) "GeoIPFile ${geoIpFile.absolutePath}\n" else ""
        val content = """
            SocksPort 127.0.0.1:$socksPort IsolateClientAddr
            ControlPort 127.0.0.1:$controlPort
            DataDirectory ${torDataDir.absolutePath}
            CookieAuthentication 1
            CookieAuthFile ${cookieFile.absolutePath}
            ${geoLine}AvoidDiskWrites 1
            ClientOnly 1
            ExcludeSingleHopRelays 1
            NewCircuitPeriod 600
            MaxCircuitDirtiness 600
            Log notice stdout
        """.trimIndent() + "\n"
        torrcFile.writeText(content, Charsets.UTF_8)
    }

    private fun base64ToHexFingerprint(b64: String): String? {
        return runCatching {
            val padded = when (b64.length % 4) {
                2 -> "$b64=="
                3 -> "$b64="
                else -> b64
            }
            val bytes = android.util.Base64.decode(padded, android.util.Base64.DEFAULT)
            bytes.joinToString("") { "%02X".format(it) }
        }.getOrNull()
    }
}
