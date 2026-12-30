package com.uniqueroute.android.core

import com.uniqueroute.android.data.AppConfig
import com.uniqueroute.android.data.IpRecordStatus
import com.uniqueroute.android.data.IpValidator
import com.uniqueroute.android.data.LoggerStore
import com.uniqueroute.android.data.ProxyCandidate
import com.uniqueroute.android.data.ProxySource
import com.uniqueroute.android.data.UsedIpStore
import com.uniqueroute.android.data.VerifiedCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class HealthCheckPool(
    private val usedIpStore: UsedIpStore,
    private val logger: LoggerStore,
    private val protectSocket: (Socket) -> Boolean
) {
    private val warmQueue = ConcurrentLinkedQueue<VerifiedCandidate>()
    private val _warmCount = MutableStateFlow(0)
    val warmCount: StateFlow<Int> = _warmCount.asStateFlow()

    fun dequeue(): VerifiedCandidate? {
        while (true) {
            val item = warmQueue.poll() ?: break
            _warmCount.value = warmQueue.size
            if (!usedIpStore.isBlocked(item.exitIp)) {
                return item
            }
        }
        _warmCount.value = warmQueue.size
        return null
    }

    fun clear() {
        warmQueue.clear()
        _warmCount.value = 0
    }

    fun currentQueueSize(): Int = warmQueue.size

    /**
     * Checks raw candidates with bounded concurrency until warmQueue reaches targetSize or batch completes.
     */
    suspend fun fillWarmPool(
        candidates: List<ProxyCandidate>,
        targetSize: Int,
        timeoutMs: Int,
        maxConcurrency: Int
    ): Int = withContext(Dispatchers.IO) {
        if (warmQueue.size >= targetSize || candidates.isEmpty()) return@withContext 0
        val semaphore = Semaphore(maxConcurrency.coerceIn(1, 32))
        var added = 0

        coroutineScope {
            val batch = candidates.take((targetSize - warmQueue.size).coerceAtLeast(1) * 12)
            val jobs = batch.map { candidate ->
                async {
                    if (warmQueue.size >= targetSize) return@async null
                    semaphore.withPermit {
                        if (warmQueue.size >= targetSize) return@withPermit null
                        val verified = verifyCandidate(candidate, timeoutMs) ?: return@withPermit null
                        if (usedIpStore.isBlocked(verified.exitIp)) {
                            usedIpStore.logEvent(
                                ip = verified.exitIp,
                                source = candidate.source.label,
                                status = IpRecordStatus.DUPLICATE_SKIPPED,
                                latencyMs = verified.latencyMs,
                                note = "Already in used_ips.txt"
                            )
                            return@withPermit null
                        }
                        if (warmQueue.any { it.exitIp == verified.exitIp }) {
                            return@withPermit null
                        }
                        if (warmQueue.size < targetSize) {
                            warmQueue.offer(verified)
                            _warmCount.value = warmQueue.size
                            logger.success(
                                "Pool",
                                "Queued ${verified.exitIp} (${verified.candidate.source.label}, ${verified.latencyMs}ms)"
                            )
                            return@withPermit verified
                        }
                        null
                    }
                }
            }
            added = jobs.awaitAll().count { it != null }
        }
        added
    }

    suspend fun verifyCandidate(candidate: ProxyCandidate, timeoutMs: Int): VerifiedCandidate? =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val exitIp = probeExitIpViaProxy(candidate, timeoutMs) ?: return@withContext null
            val clean = IpValidator.parseStrictIp(exitIp) ?: return@withContext null
            if (!IpValidator.isPublicIpv4OrV6(clean)) return@withContext null
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            VerifiedCandidate(candidate, clean, latency)
        }

    fun probeExitIpViaProxy(candidate: ProxyCandidate, timeoutMs: Int): String? {
        val echoHost = "api.ipify.org"
        val echoPath = "/"
        var rawSocket: Socket? = null
        var sslSocket: SSLSocket? = null
        return try {
            rawSocket = Socket()
            protectSocket(rawSocket)
            rawSocket.connect(InetSocketAddress(candidate.host, candidate.port), timeoutMs)
            rawSocket.soTimeout = timeoutMs

            when (candidate.source) {
                ProxySource.TOR, ProxySource.SOCKS5 -> {
                    if (!performSocks5Handshake(rawSocket, echoHost, 443)) return null
                }
                ProxySource.HTTP -> {
                    if (!performHttpConnect(rawSocket, echoHost, 443)) return null
                }
            }

            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            sslSocket = factory.createSocket(rawSocket, echoHost, 443, true) as SSLSocket
            sslSocket.soTimeout = timeoutMs
            sslSocket.startHandshake()

            val req = "GET $echoPath HTTP/1.1\r\nHost: $echoHost\r\nConnection: close\r\nUser-Agent: UniqueRoute/1.0\r\n\r\n"
            sslSocket.outputStream.write(req.toByteArray(Charsets.US_ASCII))
            sslSocket.outputStream.flush()

            val reader = BufferedReader(InputStreamReader(sslSocket.inputStream, Charsets.UTF_8))
            var statusOk = false
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val l = line!!
                if (l.startsWith("HTTP/1.") && (l.contains(" 200 ") || l.endsWith(" 200"))) {
                    statusOk = true
                }
                if (l.isEmpty()) break
            }
            if (!statusOk) return null
            val body = reader.readLine()?.trim()
            IpValidator.parseStrictIp(body)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { sslSocket?.close() }
            runCatching { rawSocket?.close() }
        }
    }

    companion object {
        fun performSocks5Handshake(socket: Socket, targetHost: String, targetPort: Int): Boolean {
            val out: OutputStream = socket.outputStream
            val input = socket.inputStream
            // Greeting: VER=5, NMETHODS=1, NO_AUTH=0
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            val greetResp = ByteArray(2)
            if (readFully(input, greetResp) < 2) return false
            if (greetResp[0] != 0x05.toByte() || greetResp[1] != 0x00.toByte()) return false

            // CONNECT with ATYP=0x03 (domain name) so DNS resolves remotely on proxy/Tor
            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            if (hostBytes.size > 255) return false
            val req = ByteArray(4 + 1 + hostBytes.size + 2)
            req[0] = 0x05
            req[1] = 0x01 // CONNECT
            req[2] = 0x00
            req[3] = 0x03 // DOMAINNAME
            req[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
            req[5 + hostBytes.size] = ((targetPort shr 8) and 0xFF).toByte()
            req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
            out.write(req)
            out.flush()

            val header = ByteArray(4)
            if (readFully(input, header) < 4) return false
            if (header[0] != 0x05.toByte() || header[1] != 0x00.toByte()) return false

            val skipLen = when (header[3].toInt() and 0xFF) {
                0x01 -> 4 + 2 // IPv4 + port
                0x04 -> 16 + 2 // IPv6 + port
                0x03 -> {
                    val lenByte = input.read()
                    if (lenByte < 0) return false
                    lenByte + 2
                }
                else -> return false
            }
            val discard = ByteArray(skipLen)
            return readFully(input, discard) == skipLen
        }

        fun performHttpConnect(socket: Socket, targetHost: String, targetPort: Int): Boolean {
            val req = "CONNECT $targetHost:$targetPort HTTP/1.1\r\nHost: $targetHost:$targetPort\r\n\r\n"
            val out = socket.outputStream
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()

            val input = socket.inputStream
            val buf = StringBuilder()
            var prev = 0
            var matches = 0
            val deadline = System.currentTimeMillis() + 6000L
            while (System.currentTimeMillis() < deadline && buf.length < 4096) {
                val b = input.read()
                if (b < 0) return false
                buf.append(b.toChar())
                if (b == '\n'.code && prev == '\r'.code) {
                    if (matches >= 1) break
                    matches++
                } else if (b != '\r'.code) {
                    matches = 0
                }
                prev = b
            }
            val firstLine = buf.toString().lineSequence().firstOrNull().orEmpty()
            return firstLine.startsWith("HTTP/1.") && firstLine.contains(" 200")
        }

        fun readFully(input: java.io.InputStream, buffer: ByteArray): Int {
            var offset = 0
            while (offset < buffer.size) {
                val read = input.read(buffer, offset, buffer.size - offset)
                if (read <= 0) return offset
                offset += read
            }
            return offset
        }

        fun fetchDirectIp(timeoutMs: Int, protectSocket: (Socket) -> Boolean): String? {
            for (urlStr in AppConfig.IP_ECHO_ENDPOINTS) {
                var raw: Socket? = null
                var ssl: SSLSocket? = null
                try {
                    val host = urlStr.removePrefix("https://").substringBefore("/")
                    val path = "/" + urlStr.removePrefix("https://").substringAfter("/", "")
                    raw = Socket()
                    protectSocket(raw)
                    raw.connect(InetSocketAddress(host, 443), timeoutMs)
                    raw.soTimeout = timeoutMs
                    val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                    ssl = factory.createSocket(raw, host, 443, true) as SSLSocket
                    ssl.startHandshake()
                    val req = "GET $path HTTP/1.1\r\nHost: $host\r\nConnection: close\r\nUser-Agent: UniqueRoute/1.0\r\n\r\n"
                    ssl.outputStream.write(req.toByteArray(Charsets.US_ASCII))
                    ssl.outputStream.flush()
                    val reader = BufferedReader(InputStreamReader(ssl.inputStream, Charsets.UTF_8))
                    var ok = false
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val l = line!!
                        if (l.startsWith("HTTP/1.") && l.contains(" 200")) ok = true
                        if (l.isEmpty()) break
                    }
                    if (!ok) continue
                    val body = reader.readLine()?.trim()
                    val ip = IpValidator.parseStrictIp(body)
                    if (ip != null && IpValidator.isPublicIpv4OrV6(ip)) {
                        return ip
                    }
                } catch (_: Exception) {
                    // try next echo endpoint
                } finally {
                    runCatching { ssl?.close() }
                    runCatching { raw?.close() }
                }
            }
            return null
        }
    }
}
