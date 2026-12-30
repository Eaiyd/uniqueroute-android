package com.uniqueroute.android.data

import android.graphics.drawable.Drawable
import java.net.InetAddress

enum class ProxySource(val label: String) {
    TOR("Tor"),
    SOCKS5("SOCKS5"),
    HTTP("HTTP")
}

enum class ConnectionState(val label: String) {
    DISCONNECTED("DISCONNECTED"),
    CONNECTING("CONNECTING"),
    CONNECTED("CONNECTED"),
    ROTATING("ROTATING"),
    ERROR("ERROR"),
    REVOKED("REVOKED")
}

enum class IpRecordStatus(val label: String) {
    USED("USED"),
    MANUAL_SKIP("MANUAL_SKIP"),
    DEAD("DEAD"),
    DUPLICATE_SKIPPED("DUPLICATE_SKIPPED"),
    SELF_IP_BLOCKED("SELF_IP_BLOCKED")
}

enum class LogLevel(val tag: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
    SUCCESS("OK")
}

data class ProxyCandidate(
    val host: String,
    val port: Int,
    val source: ProxySource,
    val torFingerprint: String? = null
) {
    val key: String get() = "${source.name}:$host:$port${torFingerprint?.let { ":$it" } ?: ""}"
}

data class VerifiedCandidate(
    val candidate: ProxyCandidate,
    val exitIp: String,
    val latencyMs: Long,
    val verifiedAtMs: Long = System.currentTimeMillis()
)

data class UsedIpRecord(
    val ip: String,
    val timestampMs: Long,
    val source: String,
    val status: IpRecordStatus,
    val latencyMs: Long = -1L,
    val note: String = ""
)

data class LogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: LogLevel,
    val component: String,
    val message: String
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable? = null
)

data class SelfTestResult(
    val passed: Boolean,
    val directIp: String?,
    val proxiedIp: String?,
    val latencyMs: Long,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class ApiTestResult(
    val url: String,
    val statusCode: Int?,
    val latencyMs: Long,
    val error: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

data class EngineSnapshot(
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val activeExitIp: String? = null,
    val activeSource: ProxySource? = null,
    val activeLatencyMs: Long = -1L,
    val killSwitchActive: Boolean = true,
    val selfIp: String? = null,
    val usedCount: Int = 0,
    val warmQueueCount: Int = 0,
    val skippedCount: Int = 0,
    val rawPoolCount: Int = 0,
    val torBootstrapped: Boolean = false,
    val torBootstrapProgress: Int = 0,
    val torExitCount: Int = 0,
    val statusDetail: String = "Idle — select at least 1 target app to connect",
    val lastError: String? = null
)

object IpValidator {
    private val IPV4_REGEX = Regex(
        "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
    )
    private val IPV6_REGEX = Regex("^[0-9a-fA-F:]{2,45}$")

    fun parseStrictIp(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (cleaned.isEmpty() || cleaned.length > 45) return null
        if (cleaned.contains("<") || cleaned.contains(">") || cleaned.contains(" ")) return null

        if (IPV4_REGEX.matches(cleaned)) {
            return cleaned
        }
        if (cleaned.contains(":") && IPV6_REGEX.matches(cleaned)) {
            return runCatching {
                val addr = InetAddress.getByName(cleaned)
                addr.hostAddress
            }.getOrNull()
        }
        return null
    }

    fun isPublicIpv4OrV6(ip: String): Boolean {
        return runCatching {
            val addr = InetAddress.getByName(ip)
            !(addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress)
        }.getOrDefault(false)
    }
}
