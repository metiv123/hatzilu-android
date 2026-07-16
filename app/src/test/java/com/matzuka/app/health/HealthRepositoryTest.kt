package com.matzuka.app.health

import com.matzuka.app.listening.ListeningState
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthRepositoryTest {
    @Test fun `green requires fresh frame and every prerequisite`() {
        val repository = HealthRepository()
        repository.update {
            it.copy(assistantSelected = true, assistantRuntimeBound = true, microphonePermission = true,
                microphoneSilenced = false, emergencyRouteReady = true,
                serviceActive = true, detectorReady = true, lastAudioFrameAt = System.currentTimeMillis(),
                listeningState = ListeningState.Listening)
        }
        assertEquals(ProtectionStatus.ACTIVE, repository.state.value.status)
        repository.update { it.copy(assistantRuntimeBound = false) }
        assertEquals(ProtectionStatus.INACTIVE, repository.state.value.status)
    }

    @Test fun `green turns off when Android silences the microphone client`() {
        val repository = HealthRepository()
        repository.update {
            it.copy(
                assistantSelected = true,
                assistantRuntimeBound = true,
                microphonePermission = true,
                microphoneSilenced = true,
                emergencyRouteReady = true,
                serviceActive = true,
                detectorReady = true,
                lastAudioFrameAt = System.currentTimeMillis(),
                listeningState = ListeningState.Listening,
            )
        }
        assertEquals(ProtectionStatus.INACTIVE, repository.state.value.status)
    }
}
