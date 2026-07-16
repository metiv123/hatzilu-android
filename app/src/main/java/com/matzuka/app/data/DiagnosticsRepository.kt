package com.matzuka.app.data

import android.content.Context
import com.matzuka.app.app.ProcessIdentity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DiagnosticsRepository(private val context: Context) : com.matzuka.app.alert.EventLogger {
    private val processTag = ProcessIdentity.tag(context)
    private val file = File(context.filesDir, "hatzilu-diagnostics-v3-$processTag.log")
    private val mutex = Mutex()
    private val ioLock = Any()
    private val maxBytes = 512 * 1024L

    override suspend fun event(component: String, event: String, detail: String) = mutex.withLock {
        synchronized(ioLock) {
            runCatching { append(component, event, detail) }
        }
        Unit
    }

    /** Best-effort synchronous logging for failures that terminate a process. */
    fun crashNow(thread: Thread, failure: Throwable) {
        synchronized(ioLock) {
            runCatching {
                val stack = failure.stackTrace.take(10).joinToString(" <- ") { frame ->
                    "${frame.className}.${frame.methodName}:${frame.lineNumber}"
                }
                append(
                    "process",
                    "uncaught_exception",
                    "thread=${thread.name} error=${failure.javaClass.name} message=${failure.message.orEmpty()} stack=$stack",
                )
            }
        }
    }

    suspend fun read(): String = mutex.withLock {
        synchronized(ioLock) {
            runCatching {
                context.filesDir.listFiles { candidate ->
                    candidate.name == LEGACY_FILE || candidate.name.startsWith(FILE_PREFIX)
                }.orEmpty()
                    .flatMap { candidate -> candidate.readLines() }
                    .filter(String::isNotBlank)
                    .sorted()
                    .joinToString("\n")
                    .takeLast(maxBytes.toInt())
            }.getOrDefault("")
        }
    }

    suspend fun clear() = mutex.withLock {
        synchronized(ioLock) {
            runCatching {
                context.filesDir.listFiles { candidate ->
                    candidate.name == LEGACY_FILE || candidate.name.startsWith(FILE_PREFIX)
                }.orEmpty().forEach(File::delete)
            }
        }
        Unit
    }

    private fun append(component: String, event: String, detail: String) {
        if (file.length() > maxBytes) file.writeText("")
        val safe = detail
            .replace(Regex("(?<![\\d.])\\+?\\d{7,15}(?![\\d.])")) { value -> "***${value.value.takeLast(4)}" }
            .replace('\n', ' ')
            .replace('\r', ' ')
            .take(1_800)
        file.appendText("${timestamp()}|$processTag|${component.take(40)}|${event.take(60)}|$safe\n")
    }

    private fun timestamp() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())

    private companion object {
        const val LEGACY_FILE = "hatzilu-diagnostics-v3.log"
        const val FILE_PREFIX = "hatzilu-diagnostics-v3-"
    }
}
