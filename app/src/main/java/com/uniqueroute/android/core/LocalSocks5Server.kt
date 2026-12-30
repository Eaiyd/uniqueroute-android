package com.uniqueroute.android.core

import com.uniqueroute.android.data.LoggerStore
import com.uniqueroute.android.data.ProxyCandidate
import com.uniqueroute.android.data.ProxySource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class LocalSocks5Server(
    private val logger: LoggerStore,
    private val protectSocket: (Socket) -> Boolean
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val relaySeq = AtomicLong(1L)
    private val activeSockets = ConcurrentHashMap<Long, Pair<Socket, Socket>>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var activeUpstream: ProxyCandidate? = null

    @Volatile
    private var killSwitchBlocked: Boolean = true

    @Volatile
    private var connectTimeoutMs: Int = 8000

    val isRunning: Boolean get() = serverSocket?.isClosed == false

    fun setUpstream(candidate: ProxyCandidate?, blockTraffic: Boolean = false) {
        activeUpstream = candidate
        killSwitchBlocked = blockTraffic || (candidate == null)
    }

    fun setConnectTimeoutMs(timeoutMs: Int) {
        connectTimeoutMs = timeoutMs.coerceIn(2000, 20000)
    }

    /**
     * Immediately severs all live TCP relays so the target app's very next request exits via the new IP.
     */
    fun forceCloseAllRelays(): Int {
        var closed = 0
        val iter = activeSockets.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            iter.remove()
            runCatching { entry.value.first.close() }
            runCatching { entry.value.second.close() }
            closed++
        }
        return closed
    }

    fun start(bindPort: Int): Boolean {
        stop()
        return try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), bindPort), 128)
            serverSocket = ss
            acceptJob = scope.launch {
                logger.info("LocalSOCKS", "Listening on 127.0.0.1:$bindPort (fail-closed enabled)")
                while (isActive && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch { handleClient(client) }
                }
            }
            true
        } catch (e: Exception) {
            logger.error("LocalSOCKS", "Failed to bind 127.0.0.1:$bindPort: ${e.message}")
            false
        }
    }

    fun stop() {
        forceCloseAllRelays()
        runCatching { acceptJob?.cancel() }
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeUpstream = null
        killSwitchBlocked = true
    }

    private fun handleClient(client: Socket) {
        var upstreamSocket: Socket? = null
        var relayId = -1L
        try {
            client.soTimeout = 30_000
            val input = client.getInputStream()
            val out = client.getOutputStream()

            // SOCKS5 Greeting
            val ver = input.read()
            val nMethods = input.read()
            if (ver != 0x05 || nMethods <= 0) {
                client.close()
                return
            }
            val methods = ByteArray(nMethods)
            HealthCheckPool.readFully(input, methods)
            // Reply NO AUTH
            out.write(byteArrayOf(0x05, 0x00))
            out.flush()

            // SOCKS5 Request header
            val header = ByteArray(4)
            if (HealthCheckPool.readFully(input, header) < 4) {
                client.close()
                return
            }
            val cmd = header[1].toInt() and 0xFF
            val atyp = header[3].toInt() and 0xFF

            val targetHost = when (atyp) {
                0x01 -> {
                    val ip = ByteArray(4)
                    if (HealthCheckPool.readFully(input, ip) < 4) return
                    InetAddress.getByAddress(ip).hostAddress ?: return
                }
                0x03 -> {
                    val len = input.read()
                    if (len <= 0) return
                    val domain = ByteArray(len)
                    if (HealthCheckPool.readFully(input, domain) < len) return
                    String(domain, Charsets.UTF_8)
                }
                0x04 -> {
                    val ip6 = ByteArray(16)
                    if (HealthCheckPool.readFully(input, ip6) < 16) return
                    InetAddress.getByAddress(ip6).hostAddress ?: return
                }
                else -> {
                    sendSocksReply(out, 0x08) // Address type not supported
                    return
                }
            }
            val portBytes = ByteArray(2)
            if (HealthCheckPool.readFully(input, portBytes) < 2) return
            val targetPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)

            if (cmd != 0x01) {
                // Only TCP CONNECT supported; reject UDP ASSOCIATE cleanly so apps fall back to TCP/mapdns
                sendSocksReply(out, 0x07)
                return
            }

            // FAIL-CLOSED KILL-SWITCH: NEVER fall back to direct mobile/Wi-Fi traffic!
            val upstream = activeUpstream
            if (killSwitchBlocked || upstream == null) {
                sendSocksReply(out, 0x01)
                client.close()
                return
            }

            upstreamSocket = Socket()
            protectSocket(upstreamSocket)
            upstreamSocket.connect(InetSocketAddress(upstream.host, upstream.port), connectTimeoutMs)
            upstreamSocket.soTimeout = 30_000

            val tunnelOk = when (upstream.source) {
                ProxySource.TOR, ProxySource.SOCKS5 -> {
                    HealthCheckPool.performSocks5Handshake(upstreamSocket, targetHost, targetPort)
                }
                ProxySource.HTTP -> {
                    HealthCheckPool.performHttpConnect(upstreamSocket, targetHost, targetPort)
                }
            }

            if (!tunnelOk) {
                sendSocksReply(out, 0x04) // Host unreachable
                return
            }

            // Success reply
            sendSocksReply(out, 0x00)
            client.soTimeout = 180_000
            upstreamSocket.soTimeout = 180_000

            relayId = relaySeq.getAndIncrement()
            activeSockets[relayId] = client to upstreamSocket

            // Bidirectional relay
            val upJob = scope.launch {
                pipe(client.getInputStream(), upstreamSocket.getOutputStream())
                runCatching { upstreamSocket.shutdownOutput() }
            }
            pipe(upstreamSocket.getInputStream(), client.getOutputStream())
            runCatching { client.shutdownOutput() }
            upJob.cancel()
        } catch (_: Exception) {
            // Silently close on reset/kill-switch
        } finally {
            if (relayId >= 0) {
                activeSockets.remove(relayId)
            }
            runCatching { upstreamSocket?.close() }
            runCatching { client.close() }
        }
    }

    private fun pipe(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun sendSocksReply(out: OutputStream, rep: Int) {
        runCatching {
            out.write(byteArrayOf(0x05, rep.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            out.flush()
        }
    }
}
