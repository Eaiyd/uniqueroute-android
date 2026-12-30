package com.uniqueroute.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class UsedIpStore(context: Context) {
    private val dataDir = File(context.filesDir, "data").apply { mkdirs() }
    val usedIpsTxtFile = File(dataDir, "used_ips.txt")
    val usedIpsJsonlFile = File(dataDir, "used_ips_log.jsonl")

    private val mutex = Mutex()
    private val blockedIps: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val _records = MutableStateFlow<List<UsedIpRecord>>(emptyList())
    val records: StateFlow<List<UsedIpRecord>> = _records.asStateFlow()

    private val _usedCount = MutableStateFlow(0)
    val usedCount: StateFlow<Int> = _usedCount.asStateFlow()

    private val _skippedCount = MutableStateFlow(0)
    val skippedCount: StateFlow<Int> = _skippedCount.asStateFlow()

    init {
        loadExisting()
    }

    private fun loadExisting() {
        val loadedRecords = ArrayList<UsedIpRecord>()
        if (usedIpsJsonlFile.exists()) {
            runCatching {
                usedIpsJsonlFile.forEachLine(Charsets.UTF_8) { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) return@forEachLine
                    runCatching {
                        val obj = JSONObject(trimmed)
                        val ip = IpValidator.parseStrictIp(obj.optString("ip")) ?: return@forEachLine
                        val status = IpRecordStatus.entries.firstOrNull {
                            it.name == obj.optString("status")
                        } ?: IpRecordStatus.USED
                        blockedIps.add(ip)
                        loadedRecords.add(
                            UsedIpRecord(
                                ip = ip,
                                timestampMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                                source = obj.optString("source", "UNKNOWN"),
                                status = status,
                                latencyMs = obj.optLong("latencyMs", -1L),
                                note = obj.optString("note", "")
                            )
                        )
                    }
                }
            }
        }
        if (usedIpsTxtFile.exists()) {
            runCatching {
                usedIpsTxtFile.forEachLine(Charsets.UTF_8) { line ->
                    val ip = IpValidator.parseStrictIp(line)
                    if (ip != null && blockedIps.add(ip)) {
                        loadedRecords.add(
                            UsedIpRecord(
                                ip = ip,
                                timestampMs = System.currentTimeMillis(),
                                source = "LEGACY",
                                status = IpRecordStatus.USED
                            )
                        )
                    }
                }
            }
        }
        loadedRecords.reverse()
        _records.value = loadedRecords
        recalculateCounts(loadedRecords)
    }

    fun isBlocked(ip: String): Boolean {
        val clean = IpValidator.parseStrictIp(ip) ?: return true
        return blockedIps.contains(clean)
    }

    /**
     * Atomically reserves an IP if never used before, persists it to used_ips.txt + used_ips_log.jsonl.
     * Returns true if newly reserved, false if already present.
     */
    suspend fun recordIfNew(
        ip: String,
        source: String,
        status: IpRecordStatus,
        latencyMs: Long = -1L,
        note: String = ""
    ): Boolean {
        val clean = IpValidator.parseStrictIp(ip) ?: return false
        return mutex.withLock {
            if (!blockedIps.add(clean)) {
                return@withLock false
            }
            val record = UsedIpRecord(
                ip = clean,
                timestampMs = System.currentTimeMillis(),
                source = source,
                status = status,
                latencyMs = latencyMs,
                note = note
            )
            persistLocked(record, appendOnlyTxt = true)
            val updated = listOf(record) + _records.value
            _records.value = updated
            recalculateCounts(updated)
            true
        }
    }

    /**
     * Records a status update (e.g. SELF_IP_BLOCKED, MANUAL_SKIP, DEAD, DUPLICATE_SKIPPED)
     * and guarantees the IP is in used_ips.txt and blocked permanently (unless DUPLICATE_SKIPPED).
     */
    suspend fun logEvent(
        ip: String,
        source: String,
        status: IpRecordStatus,
        latencyMs: Long = -1L,
        note: String = ""
    ) {
        val clean = IpValidator.parseStrictIp(ip) ?: return
        mutex.withLock {
            val isNewTxt = blockedIps.add(clean)
            val record = UsedIpRecord(
                ip = clean,
                timestampMs = System.currentTimeMillis(),
                source = source,
                status = status,
                latencyMs = latencyMs,
                note = note
            )
            persistLocked(record, appendOnlyTxt = isNewTxt)
            val updated = listOf(record) + _records.value.take(4999)
            _records.value = updated
            recalculateCounts(updated)
        }
    }

    private fun persistLocked(record: UsedIpRecord, appendOnlyTxt: Boolean) {
        if (appendOnlyTxt) {
            val allIps = blockedIps.sorted().joinToString("\n") + "\n"
            val tmp = File(dataDir, "used_ips.txt.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(allIps.toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
            if (!tmp.renameTo(usedIpsTxtFile)) {
                usedIpsTxtFile.writeText(allIps, Charsets.UTF_8)
                tmp.delete()
            }
        }
        val json = JSONObject().apply {
            put("ip", record.ip)
            put("timestampMs", record.timestampMs)
            put("source", record.source)
            put("status", record.status.name)
            put("latencyMs", record.latencyMs)
            put("note", record.note)
        }
        FileOutputStream(usedIpsJsonlFile, true).use { fos ->
            fos.write((json.toString() + "\n").toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
    }

    private fun recalculateCounts(list: List<UsedIpRecord>) {
        _usedCount.value = blockedIps.size
        _skippedCount.value = list.count {
            it.status == IpRecordStatus.MANUAL_SKIP ||
                it.status == IpRecordStatus.DUPLICATE_SKIPPED ||
                it.status == IpRecordStatus.DEAD ||
                it.status == IpRecordStatus.SELF_IP_BLOCKED
        }
    }

    suspend fun clearAllHistoryConfirmed() {
        mutex.withLock {
            blockedIps.clear()
            usedIpsTxtFile.delete()
            usedIpsJsonlFile.delete()
            _records.value = emptyList()
            _usedCount.value = 0
            _skippedCount.value = 0
        }
    }

    fun exportTxtContent(): String {
        return blockedIps.sorted().joinToString("\n") + if (blockedIps.isNotEmpty()) "\n" else ""
    }

    fun exportCsvContent(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder("ip,timestamp,source,status,latency_ms,note\n")
        _records.value.forEach { r ->
            val ts = fmt.format(Date(r.timestampMs))
            val noteEscaped = r.note.replace("\"", "\"\"")
            sb.append("${r.ip},\"$ts\",${r.source},${r.status.name},${r.latencyMs},\"$noteEscaped\"\n")
        }
        return sb.toString()
    }
}
