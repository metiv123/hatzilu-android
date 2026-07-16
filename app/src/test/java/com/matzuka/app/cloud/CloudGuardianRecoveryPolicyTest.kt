package com.matzuka.app.cloud

import com.matzuka.app.health.ProtectionStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudGuardianRecoveryPolicyTest {
    @Test
    fun `push is ignored after user disables protection`() {
        assertEquals(
            CloudRecoveryPath.IGNORE,
            decide(protectionEnabled = false, highPriority = true, healthStatus = ProtectionStatus.INACTIVE),
        )
    }

    @Test
    fun `fresh active listener is acknowledged without restart`() {
        assertEquals(
            CloudRecoveryPath.ACKNOWLEDGE_HEALTHY,
            decide(highPriority = true, healthStatus = ProtectionStatus.ACTIVE, lastAudioFrameAt = 9_500),
        )
    }

    @Test
    fun `high priority push requests automatic recovery`() {
        assertEquals(
            CloudRecoveryPath.AUTOMATIC_RESTART,
            decide(highPriority = true, healthStatus = ProtectionStatus.RECOVERING),
        )
    }

    @Test
    fun `normal priority push requires one tap`() {
        assertEquals(
            CloudRecoveryPath.ONE_TAP_RESTART,
            decide(highPriority = false, healthStatus = ProtectionStatus.INACTIVE),
        )
    }

    private fun decide(
        protectionEnabled: Boolean = true,
        highPriority: Boolean,
        healthStatus: ProtectionStatus,
        lastAudioFrameAt: Long = 0,
    ) = CloudGuardianRecoveryPolicy.decide(
        enabled = true,
        setupCompleted = true,
        protectionEnabled = protectionEnabled,
        highPriority = highPriority,
        healthStatus = healthStatus,
        lastAudioFrameAt = lastAudioFrameAt,
        receivedAt = 10_000,
    )
}
