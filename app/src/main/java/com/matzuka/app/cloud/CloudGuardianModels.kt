package com.matzuka.app.cloud

import kotlinx.serialization.Serializable

enum class CloudGuardianStatus {
    DISABLED,
    NOT_CONFIGURED,
    REGISTERING,
    CONNECTED,
    DEGRADED,
    RECOVERY_PUSH_RECEIVED,
    RECOVERING,
    ERROR,
}

data class CloudGuardianState(
    val status: CloudGuardianStatus = CloudGuardianStatus.DISABLED,
    val lastHeartbeatAt: Long = 0L,
    val lastHeartbeatAcceptedAt: Long = 0L,
    val lastRecoveryPushAt: Long = 0L,
    val lastRecoveryAckAt: Long = 0L,
    val consecutiveFailures: Int = 0,
    val detail: String = "",
)

@Serializable
internal data class GuardianRegistrationRequest(
    val deviceId: String,
    val deviceSecret: String,
    val fcmInstallationId: String,
    val appVersion: String,
    val androidSdk: Int,
    val manufacturer: String,
    val model: String,
)

@Serializable
internal data class GuardianHeartbeatRequest(
    val deviceId: String,
    val sentAt: Long,
    val protectionExpected: Boolean,
    val healthStatus: String,
    val listeningState: String,
    val audioFrameAgeMs: Long,
    val detectorHeartbeatAgeMs: Long,
    val assistantSelected: Boolean,
    val assistantRuntimeBound: Boolean,
    val microphonePermission: Boolean,
    val microphoneSilenced: Boolean,
    val serviceActive: Boolean,
    val detectorReady: Boolean,
    val appVersion: String,
    val reason: String,
)

@Serializable
internal data class GuardianRecoveryAckRequest(
    val deviceId: String,
    val messageId: String,
    val receivedAt: Long,
    val outcome: String,
    val healthStatus: String,
    val detail: String,
)

@Serializable
internal data class GuardianUnregisterRequest(val deviceId: String)

internal data class GuardianIdentity(val deviceId: String, val secret: String)
