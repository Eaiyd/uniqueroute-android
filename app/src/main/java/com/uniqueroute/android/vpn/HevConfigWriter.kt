package com.uniqueroute.android.vpn

import android.content.Context
import java.io.File

object HevConfigWriter {
    const val TUN_IPV4 = "198.18.0.1"
    const val TUN_PREFIX = 24
    const val MAPDNS_ADDRESS = "198.18.0.2"
    const val TUN_MTU = 1500

    fun writeConfig(
        context: Context,
        localSocksPort: Int,
        lowRamMode: Boolean
    ): File {
        val dir = File(context.filesDir, "hev").apply { mkdirs() }
        val cfgFile = File(dir, "hev-config.yml")

        // Upstream hev-socks5-tunnel 2.21.0 low-memory guidance:
        // task-stack-size = 20480 + tcp-buffer-size
        val tcpBufferSize = if (lowRamMode) 4096 else 65536
        val taskStackSize = if (lowRamMode) 24576 else 86016
        val maxSessions = if (lowRamMode) 1200 else 0
        val mapDnsCache = if (lowRamMode) 2048 else 10000

        val yaml = """
            tunnel:
              name: tun0
              mtu: $TUN_MTU
              multi-queue: false
              ipv4: $TUN_IPV4
              icmp: 'off'

            socks5:
              port: $localSocksPort
              address: 127.0.0.1
              udp: 'tcp'

            mapdns:
              address: $MAPDNS_ADDRESS
              port: 53
              network: 100.64.0.0
              netmask: 255.192.0.0
              cache-size: $mapDnsCache

            misc:
              task-stack-size: $taskStackSize
              tcp-buffer-size: $tcpBufferSize
              udp-copy-buffer-nums: ${if (lowRamMode) 4 else 10}
              max-session-count: $maxSessions
              connect-timeout: 10000
              tcp-read-write-timeout: 180000
              udp-new-timeout: 10000
              udp-read-write-timeout: 30000
              log-file: null
              log-level: warn
        """.trimIndent() + "\n"

        cfgFile.writeText(yaml, Charsets.UTF_8)
        return cfgFile
    }
}
