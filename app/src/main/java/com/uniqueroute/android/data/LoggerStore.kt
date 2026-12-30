package com.uniqueroute.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class LoggerStore(private val maxEntries: Int = 500) {
    private val seq = AtomicLong(1L)
    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(maxEntries + 1)

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    fun info(component: String, message: String) = add(LogLevel.INFO, component, message)
    fun warn(component: String, message: String) = add(LogLevel.WARN, component, message)
    fun error(component: String, message: String) = add(LogLevel.ERROR, component, message)
    fun success(component: String, message: String) = add(LogLevel.SUCCESS, component, message)

    private fun add(level: LogLevel, component: String, message: String) {
        val entry = LogEntry(
            id = seq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            level = level,
            component = component,
            message = message
        )
        synchronized(lock) {
            if (buffer.size >= maxEntries) {
                buffer.removeLast()
            }
            buffer.addFirst(entry)
            _logs.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _logs.value = emptyList()
        }
    }

    fun exportText(): String {
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return _logs.value.reversed().joinToString("\n") {
            "[${fmt.format(Date(it.timestampMs))}] [${it.level.tag}] [${it.component}] ${it.message}"
        }
    }
}
