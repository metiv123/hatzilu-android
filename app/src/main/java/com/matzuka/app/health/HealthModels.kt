package com.matzuka.app.health

import com.matzuka.app.listening.ListeningState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ProtectionStatus { ACTIVE, RECOVERING, INACTIVE }

data class ListenerHealthState(
    val status: ProtectionStatus = ProtectionStatus.INACTIVE,
    val assistantSelected: Boolean = false,
    val assistantRuntimeBound: Boolean = false,
    val microphonePermission: Boolean = false,
    val microphoneSilenced: Boolean = false,
    val emergencyRouteReady: Boolean = false,
    val serviceActive: Boolean = false,
    val detectorReady: Boolean = false,
    val lastAudioFrameAt: Long = 0L,
    val lastDetectorHeartbeatAt: Long = 0L,
    val lastSuccessfulDetectionAt: Long = 0L,
    val listeningState: ListeningState = ListeningState.Stopped,
    val lastFailure: String? = null,
    val restartCount: Int = 0,
)

class HealthRepository {
    private val mutable = MutableStateFlow(ListenerHealthState())
    val state: StateFlow<ListenerHealthState> = mutable.asStateFlow()

    fun update(transform: (ListenerHealthState) -> ListenerHealthState) {
        mutable.value = evaluate(transform(mutable.value))
    }

    fun snapshot(): ListenerHealthState = evaluate(mutable.value)

    private fun evaluate(value: ListenerHealthState): ListenerHealthState {
        val frameFresh = System.currentTimeMillis() - value.lastAudioFrameAt <= 60_000L
        val active = value.assistantSelected && value.assistantRuntimeBound && value.microphonePermission &&
            !value.microphoneSilenced && value.emergencyRouteReady &&
            value.serviceActive && value.detectorReady && frameFresh && value.lastFailure == null &&
            value.listeningState is ListeningState.Listening
        val recovering = value.listeningState is ListeningState.Starting ||
            value.listeningState is ListeningState.RetryWait || value.listeningState is ListeningState.MicrophoneBusy
        return value.copy(status = when { active -> ProtectionStatus.ACTIVE; recovering -> ProtectionStatus.RECOVERING; else -> ProtectionStatus.INACTIVE })
    }
}
