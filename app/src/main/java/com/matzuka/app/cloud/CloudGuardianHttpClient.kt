package com.matzuka.app.cloud

import com.matzuka.app.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GuardianHttpResult(val code: Int, val body: String) {
    val successful: Boolean get() = code in 200..299
}

class CloudGuardianHttpClient(
    private val baseUrl: String = BuildConfig.CLOUD_GUARDIAN_BASE_URL.trimEnd('/'),
) {
    val configured: Boolean
        get() = baseUrl.startsWith("https://")

    suspend fun post(path: String, payload: String, secret: String? = null): GuardianHttpResult = withContext(Dispatchers.IO) {
        require(configured) { "Cloud Guardian endpoint must use HTTPS" }
        val connection = URL("$baseUrl$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "Hatzilu/${BuildConfig.VERSION_NAME}")
            secret?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            GuardianHttpResult(code, stream?.bufferedReader()?.use { it.readText().take(MAX_RESPONSE_CHARS) }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 8_000
        const val MAX_RESPONSE_CHARS = 4_096
    }
}
