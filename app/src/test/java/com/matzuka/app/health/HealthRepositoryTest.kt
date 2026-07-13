package com.matzuka.app.health

import com.matzuka.app.listening.ListeningState
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthRepositoryTest {
    @Test fun `green requires fresh frame and every prerequisite`() {
        val repository = HealthRepository()
        repository.update {
            it.copy(assistantActive = true, microphonePermission = true, emergencyRouteReady = true,
                serviceActive = true, detectorReady = true, lastAudioFrameAt = System.currentTimeMillis(),
                listeningState = ListeningState.Listening)
        }
        assertEquals(ProtectionStatus.ACTIVE, repository.state.value.status)
        repository.update { it.copy(assistantActive = false) }
        assertEquals(ProtectionStatus.INACTIVE, repository.state.value.status)
    }
}
