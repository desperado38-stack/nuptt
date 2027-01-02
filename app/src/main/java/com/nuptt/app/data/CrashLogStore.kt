package com.nuptt.app.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight local-only crash/error log store (no network telemetry, no extra permissions).
 * Users can voluntarily export logs from the Settings tab when reporting crashes.
 */
object CrashLogStore {

    private const val LOG_FILE_NAME = "nuptt_crash_log.txt"
    internal const val MAX_LOG_BYTES = 32 * 1024

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val file = File(context.applicationContext.filesDir, LOG_FILE_NAME)
            logFile = file
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    appendEntry(
                        file = file,
                        entry = formatEntry(
                            threadName = thread.name,
                            throwable = throwable
                        )
                    )
                }
                previous?.uncaughtException(thread, throwable)
            }
            installed = true
        }
    }

    fun readLogs(): String {
        val file = logFile ?: return ""
        return runCatching { if (file.exists()) file.readText(Charsets.UTF_8) else "" }
            .getOrDefault("")
    }

    fun clearLogs() {
        val file = logFile ?: return
        runCatching { if (file.exists()) file.delete() }
    }

    internal fun appendEntry(file: File, entry: String, maxBytes: Int = MAX_LOG_BYTES) {
        val existing = if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        val combined = trimToMaxBytes(existing + entry, maxBytes)
        file.parentFile?.mkdirs()
        file.writeText(combined, Charsets.UTF_8)
    }

    internal fun trimToMaxBytes(text: String, maxBytes: Int = MAX_LOG_BYTES): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        val sliced = String(bytes, bytes.size - maxBytes, maxBytes, Charsets.UTF_8)
        val firstNewline = sliced.indexOf('\n')
        return if (firstNewline in 0 until sliced.lastIndex) {
            sliced.substring(firstNewline + 1)
        } else {
            sliced
        }
    }

    internal fun formatEntry(
        threadName: String,
        throwable: Throwable,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val timeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestampMs))
        val stack = throwable.stackTraceToString().take(4000)
        return buildString {
            appendLine("=== [$timeText] thread=$threadName ===")
            appendLine(stack)
            appendLine()
        }
    }
}
