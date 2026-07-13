package com.matzuka.app.listening

sealed interface ListeningState {
    data object Stopped : ListeningState
    data object Starting : ListeningState
    data object Listening : ListeningState
    data object MicrophoneBusy : ListeningState
    data class RetryWait(val attempt: Int, val nextRetryAt: Long) : ListeningState
    data class Error(val reason: String) : ListeningState
}

enum class ListeningCommand { START, STOP, RESTART_AFTER_FAILURE, REFRESH_STATUS }

data class ListenerPrerequisites(
    val setupCompleted: Boolean,
    val protectionEnabled: Boolean,
    val assistantActive: Boolean,
    val microphoneGranted: Boolean,
) {
    val ready: Boolean
        get() = setupCompleted && protectionEnabled && assistantActive && microphoneGranted
}

class AudioReadException(val code: Int) : IllegalStateException("AudioRecord read failed: $code")
class ProtectionPrerequisiteLostException(reason: String) : IllegalStateException(reason)

object RetryPolicy {
    private val delays = longArrayOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L)
    fun delayForAttempt(attempt: Int): Long = delays[(attempt - 1).coerceIn(0, delays.lastIndex)]
}

object ListenerWatchdogPolicy {
    const val STARTUP_GRACE_MS = 60_000L
    const val STALE_FRAME_MS = 60_000L

    fun shouldRestart(active: Boolean, startedAt: Long, lastFrameAt: Long, now: Long): Boolean {
        if (!active) return true
        val withinStartupGrace = startedAt > 0L && (now - startedAt).coerceAtLeast(0L) < STARTUP_GRACE_MS
        val frameFresh = lastFrameAt > 0L && (now - lastFrameAt).coerceAtLeast(0L) <= STALE_FRAME_MS
        return !withinStartupGrace && !frameFresh
    }
}
