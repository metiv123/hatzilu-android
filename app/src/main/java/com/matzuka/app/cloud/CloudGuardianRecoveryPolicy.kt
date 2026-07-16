package com.matzuka.app.cloud

import com.matzuka.app.health.ProtectionStatus

enum class CloudRecoveryPath {
    IGNORE,
    ACKNOWLEDGE_HEALTHY,
    AUTOMATIC_RESTART,
    ONE_TAP_RESTART,
}

object CloudGuardianRecoveryPolicy {
    fun decide(
        enabled: Boolean,
        setupCompleted: Boolean,
        protectionEnabled: Boolean,
        highPriority: Boolean,
        healthStatus: ProtectionStatus,
        lastAudioFrameAt: Long,
        receivedAt: Long,
        freshFrameMs: Long = 5_000L,
    ): CloudRecoveryPath {
        if (!enabled || !setupCompleted || !protectionEnabled) return CloudRecoveryPath.IGNORE
        val frameAge = receivedAt - lastAudioFrameAt
        if (healthStatus == ProtectionStatus.ACTIVE && frameAge in 0..freshFrameMs) {
            return CloudRecoveryPath.ACKNOWLEDGE_HEALTHY
        }
        return if (highPriority) CloudRecoveryPath.AUTOMATIC_RESTART else CloudRecoveryPath.ONE_TAP_RESTART
    }
}
