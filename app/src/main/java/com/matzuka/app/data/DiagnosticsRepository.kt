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
    private val maxBytes = 256 * 1024L

    override suspend fun event(component: String, event: String, detail: String) = mutex.withLock {
        runCatching {
            if (file.length() > maxBytes) file.writeText("")
            val safe = detail.replace(Regex("(?<![\\d.])\\+?\\d{7,15}")) { value -> "***${value.value.takeLast(4)}" }
                .replace('\n', ' ').replace('\r', ' ').take(500)
            file.appendText("${timestamp()}|$processTag|${component.take(40)}|${event.take(60)}|$safe\n")
        }
        Unit
    }

    suspend fun read(): String = mutex.withLock {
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

    suspend fun clear() = mutex.withLock {
        runCatching {
            context.filesDir.listFiles { candidate ->
                candidate.name == LEGACY_FILE || candidate.name.startsWith(FILE_PREFIX)
            }.orEmpty().forEach(File::delete)
        }
        Unit
    }

    private fun timestamp() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())

    private companion object {
        const val LEGACY_FILE = "hatzilu-diagnostics-v3.log"
        const val FILE_PREFIX = "hatzilu-diagnostics-v3-"
    }
}
