package com.matzuka.app.cloud

import android.os.Build
import android.util.Base64
import com.google.android.gms.tasks.Task
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import com.matzuka.app.BuildConfig
import com.matzuka.app.assistant.SosVoiceInteractionService
import com.matzuka.app.data.AppSettingsRepository
import com.matzuka.app.data.DiagnosticsRepository
import com.matzuka.app.health.HealthRepository
import com.matzuka.app.health.ProtectionStatus
import com.matzuka.app.listening.ProtectionHealthNotification
import java.security.SecureRandom
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class CloudGuardianManager(
    private val context: android.content.Context,
    private val scope: CoroutineScope,
    private val settings: AppSettingsRepository,
    private val health: HealthRepository,
    private val diagnostics: DiagnosticsRepository,
    private val http: CloudGuardianHttpClient = CloudGuardianHttpClient(),
    private val crypto: CloudGuardianCrypto = CloudGuardianCrypto(),
) {
    private val json = Json { encodeDefaults = true }
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(CloudGuardianState())
    val state: StateFlow<CloudGuardianState> = mutable.asStateFlow()
    private var heartbeatJob: Job? = null

    fun snapshot(): CloudGuardianState = mutable.value

    suspend fun syncFromSettings(forceRegister: Boolean = false) {
        mutex.withLock {
            val current = settings.current()
            if (!current.cloudGuardianEnabled) {
                heartbeatJob?.cancel()
                heartbeatJob = null
                mutable.value = CloudGuardianState(status = CloudGuardianStatus.DISABLED)
                return
            }
            if (!CloudGuardianFirebase.isConfigured || !http.configured || !CloudGuardianFirebase.initialize(context)) {
                mutable.value = mutable.value.copy(
                    status = CloudGuardianStatus.NOT_CONFIGURED,
                    detail = "cloud_configuration_missing",
                )
                diagnostics.event("cloud_guardian", "configuration_missing")
                return
            }

            val identity = identity()
            val registrationRequired = forceRegister || !current.cloudGuardianRegistered
            val registrationSucceeded = !registrationRequired || register(identity)
            startHeartbeatLoop(initialDelayMs = if (registrationSucceeded) 0L else HEARTBEAT_INTERVAL_MS)
        }
    }

    suspend fun onProtectionStopped(reason: String) {
        val current = settings.current()
        if (!current.cloudGuardianEnabled) return
        sendHeartbeat(protectionExpected = false, reason = reason)
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    suspend fun disable() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        val current = settings.current()
        val identity = decodeIdentity(current.cloudGuardianDeviceId, current.cloudGuardianEncryptedSecret)
        if (identity != null && http.configured) {
            runCatching {
                http.post("/v1/unregister", json.encodeToString(GuardianUnregisterRequest(identity.deviceId)), identity.secret)
            }
        }
        if (CloudGuardianFirebase.initialize(context)) {
            runCatching {
                FirebaseMessaging.getInstance().apply { isAutoInitEnabled = false }.unregister().awaitCompletion()
            }
        }
        settings.update {
            it.copy(
                cloudGuardianEnabled = false,
                cloudGuardianDeviceId = "",
                cloudGuardianEncryptedSecret = "",
                cloudGuardianRegistered = false,
                cloudGuardianFcmInstallationId = "",
            )
        }
        mutable.value = CloudGuardianState(status = CloudGuardianStatus.DISABLED)
        diagnostics.event("cloud_guardian", "disabled")
    }

    suspend fun onFcmRegistered(installationId: String) {
        mutex.withLock {
            val current = settings.current()
            if (!current.cloudGuardianEnabled || current.cloudGuardianFcmInstallationId == installationId) return
            val identity = identity()
            uploadRegistration(identity, installationId)
        }
    }

    suspend fun onRecoveryPush(messageId: String, highPriority: Boolean) {
        val receivedAt = System.currentTimeMillis()
        val current = settings.current()
        val before = health.snapshot()
        val recoveryPath = CloudGuardianRecoveryPolicy.decide(
            enabled = current.cloudGuardianEnabled,
            setupCompleted = current.setupCompleted,
            protectionEnabled = current.protectionEnabled,
            highPriority = highPriority,
            healthStatus = before.status,
            lastAudioFrameAt = before.lastAudioFrameAt,
            receivedAt = receivedAt,
            freshFrameMs = FRESH_FRAME_MS,
        )
        if (recoveryPath == CloudRecoveryPath.IGNORE) {
            diagnostics.event(
                "cloud_guardian",
                "recovery_push_ignored",
                "enabled=${current.cloudGuardianEnabled} setup=${current.setupCompleted} protection=${current.protectionEnabled}",
            )
            return
        }
        mutable.value = mutable.value.copy(
            status = CloudGuardianStatus.RECOVERY_PUSH_RECEIVED,
            lastRecoveryPushAt = receivedAt,
            detail = if (highPriority) "high_priority" else "normal_priority",
        )
        if (recoveryPath == CloudRecoveryPath.ACKNOWLEDGE_HEALTHY) {
            ProtectionHealthNotification.cancel(context)
            sendRecoveryAck(messageId, receivedAt, "already_active", "fresh_audio_frame")
            diagnostics.event("cloud_guardian", "recovery_push_already_active", "priorityHigh=$highPriority")
            return
        }

        val automaticRequested = recoveryPath == CloudRecoveryPath.AUTOMATIC_RESTART &&
            SosVoiceInteractionService.resumeFromCloudPush(context)
        mutable.value = mutable.value.copy(
            status = if (automaticRequested) CloudGuardianStatus.RECOVERING else CloudGuardianStatus.DEGRADED,
            detail = if (automaticRequested) "automatic_restart_requested" else "user_action_required",
        )
        diagnostics.event(
            "cloud_guardian",
            "recovery_push_received",
            "priorityHigh=$highPriority automaticRequested=$automaticRequested",
        )
        if (!automaticRequested) {
            sendRecoveryAck(messageId, receivedAt, "user_action_required", "automatic_start_not_permitted")
            return
        }

        repeat(RECOVERY_VERIFY_ATTEMPTS) {
            delay(RECOVERY_VERIFY_DELAY_MS)
            val snapshot = health.snapshot()
            if (snapshot.status == ProtectionStatus.ACTIVE && snapshot.lastAudioFrameAt >= receivedAt) {
                mutable.value = mutable.value.copy(
                    status = CloudGuardianStatus.CONNECTED,
                    lastRecoveryAckAt = System.currentTimeMillis(),
                    detail = "automatic_recovery_verified",
                )
                ProtectionHealthNotification.cancel(context)
                sendRecoveryAck(messageId, receivedAt, "recovered", "fresh_audio_frame_verified")
                diagnostics.event("cloud_guardian", "automatic_recovery_verified")
                return
            }
        }
        mutable.value = mutable.value.copy(status = CloudGuardianStatus.DEGRADED, detail = "verification_timeout")
        sendRecoveryAck(messageId, receivedAt, "user_action_required", "verification_timeout")
        diagnostics.event("cloud_guardian", "automatic_recovery_timeout")
    }

    private suspend fun register(identity: GuardianIdentity): Boolean {
        mutable.value = mutable.value.copy(status = CloudGuardianStatus.REGISTERING, detail = "registering_fcm_installation")
        val installationId = runCatching {
            val messaging = FirebaseMessaging.getInstance().apply { isAutoInitEnabled = true }
            messaging.register().awaitCompletion()
            FirebaseInstallations.getInstance().id.awaitString()
        }.getOrElse { failure ->
            recordFailure("fcm_registration_failed", failure)
            return false
        }
        return uploadRegistration(identity, installationId)
    }

    private suspend fun uploadRegistration(identity: GuardianIdentity, installationId: String): Boolean {
        val request = GuardianRegistrationRequest(
            deviceId = identity.deviceId,
            deviceSecret = identity.secret,
            fcmInstallationId = installationId,
            appVersion = BuildConfig.VERSION_NAME,
            androidSdk = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.take(80),
            model = Build.MODEL.take(80),
        )
        val result = runCatching {
            http.post("/v1/register", json.encodeToString(request))
        }.getOrElse { failure ->
            recordFailure("registration_failed", failure)
            return false
        }
        if (!result.successful) {
            recordFailure("registration_http_${result.code}")
            return false
        }
        settings.update {
            it.copy(cloudGuardianRegistered = true, cloudGuardianFcmInstallationId = installationId)
        }
        mutable.value = mutable.value.copy(status = CloudGuardianStatus.CONNECTED, consecutiveFailures = 0, detail = "registered")
        diagnostics.event("cloud_guardian", "registered", "http=${result.code}")
        return true
    }

    private fun startHeartbeatLoop(initialDelayMs: Long) {
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = scope.launch {
            if (initialDelayMs > 0L) delay(initialDelayMs)
            while (isActive) {
                val current = settings.current()
                if (!current.cloudGuardianEnabled) return@launch
                if (current.cloudGuardianRegistered) {
                    sendHeartbeat(reason = if (mutable.value.lastHeartbeatAt == 0L) "guardian_started" else "periodic")
                } else {
                    mutex.withLock {
                        val refreshed = settings.current()
                        if (refreshed.cloudGuardianEnabled && !refreshed.cloudGuardianRegistered) {
                            register(identity())
                        }
                    }
                }
                delay(HEARTBEAT_INTERVAL_MS + SecureRandom().nextInt(HEARTBEAT_JITTER_MS * 2 + 1) - HEARTBEAT_JITTER_MS)
            }
        }
    }

    private suspend fun sendHeartbeat(protectionExpected: Boolean? = null, reason: String) {
        val current = settings.current()
        if (!current.cloudGuardianEnabled) return
        val identity = decodeIdentity(current.cloudGuardianDeviceId, current.cloudGuardianEncryptedSecret)
        if (identity == null || !current.cloudGuardianRegistered) {
            recordFailure("identity_or_registration_missing")
            return
        }
        val now = System.currentTimeMillis()
        val snapshot = health.snapshot()
        val expected = protectionExpected ?: (current.setupCompleted && current.protectionEnabled)
        val request = GuardianHeartbeatRequest(
            deviceId = identity.deviceId,
            sentAt = now,
            protectionExpected = expected,
            healthStatus = snapshot.status.name,
            listeningState = snapshot.listeningState.javaClass.simpleName.take(60),
            audioFrameAgeMs = age(now, snapshot.lastAudioFrameAt),
            detectorHeartbeatAgeMs = age(now, snapshot.lastDetectorHeartbeatAt),
            assistantSelected = snapshot.assistantSelected,
            assistantRuntimeBound = snapshot.assistantRuntimeBound,
            microphonePermission = snapshot.microphonePermission,
            microphoneSilenced = snapshot.microphoneSilenced,
            serviceActive = snapshot.serviceActive,
            detectorReady = snapshot.detectorReady,
            appVersion = BuildConfig.VERSION_NAME,
            reason = reason.take(80),
        )
        mutable.value = mutable.value.copy(lastHeartbeatAt = now)
        val result = runCatching {
            http.post("/v1/heartbeat", json.encodeToString(request), identity.secret)
        }.getOrElse { failure ->
            recordFailure("heartbeat_failed", failure)
            return
        }
        if (result.successful) {
            mutable.value = mutable.value.copy(
                status = if (snapshot.status == ProtectionStatus.ACTIVE || !expected) CloudGuardianStatus.CONNECTED else CloudGuardianStatus.DEGRADED,
                lastHeartbeatAcceptedAt = System.currentTimeMillis(),
                consecutiveFailures = 0,
                detail = if (expected) snapshot.status.name.lowercase() else "protection_not_expected",
            )
            diagnostics.event(
                "cloud_guardian",
                "heartbeat_accepted",
                "health=${snapshot.status} expected=$expected frameAgeMs=${age(now, snapshot.lastAudioFrameAt)}",
            )
        } else {
            if (result.code == 401 || result.code == 404) settings.update { it.copy(cloudGuardianRegistered = false) }
            recordFailure("heartbeat_http_${result.code}")
        }
    }

    private suspend fun sendRecoveryAck(messageId: String, receivedAt: Long, outcome: String, detail: String) {
        val current = settings.current()
        val identity = decodeIdentity(current.cloudGuardianDeviceId, current.cloudGuardianEncryptedSecret) ?: return
        val request = GuardianRecoveryAckRequest(
            deviceId = identity.deviceId,
            messageId = messageId.take(160),
            receivedAt = receivedAt,
            outcome = outcome,
            healthStatus = health.snapshot().status.name,
            detail = detail.take(160),
        )
        val result = runCatching {
            http.post("/v1/recovery-ack", json.encodeToString(request), identity.secret)
        }.getOrNull()
        if (result?.successful == true) {
            mutable.value = mutable.value.copy(lastRecoveryAckAt = System.currentTimeMillis())
        }
        diagnostics.event("cloud_guardian", "recovery_ack", "outcome=$outcome http=${result?.code ?: -1}")
    }

    private suspend fun identity(): GuardianIdentity {
        val current = settings.current()
        decodeIdentity(current.cloudGuardianDeviceId, current.cloudGuardianEncryptedSecret)?.let { return it }
        val secretBytes = ByteArray(32).also(SecureRandom()::nextBytes)
        val identity = GuardianIdentity(
            deviceId = UUID.randomUUID().toString(),
            secret = Base64.encodeToString(secretBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
        )
        settings.update {
            it.copy(
                cloudGuardianDeviceId = identity.deviceId,
                cloudGuardianEncryptedSecret = crypto.encrypt(identity.secret),
                cloudGuardianRegistered = false,
                cloudGuardianFcmInstallationId = "",
            )
        }
        return identity
    }

    private fun decodeIdentity(deviceId: String, encryptedSecret: String): GuardianIdentity? {
        if (deviceId.isBlank() || encryptedSecret.isBlank()) return null
        return runCatching { GuardianIdentity(deviceId, crypto.decrypt(encryptedSecret)) }.getOrNull()
    }

    private fun recordFailure(detail: String, failure: Throwable? = null) {
        val safeFailure = failure?.let { " ${it.javaClass.simpleName}:${it.message.orEmpty().replace('\n', ' ').take(120)}" }.orEmpty()
        mutable.value = mutable.value.copy(
            status = CloudGuardianStatus.ERROR,
            consecutiveFailures = mutable.value.consecutiveFailures + 1,
            detail = detail,
        )
        scope.launch { diagnostics.event("cloud_guardian", "failure", "detail=$detail$safeFailure") }
    }

    private fun age(now: Long, timestamp: Long): Long =
        if (timestamp <= 0L) -1L else (now - timestamp).coerceIn(0L, MAX_REPORTED_AGE_MS)

    private suspend fun Task<Void>.awaitCompletion(): Unit = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            when {
                task.isSuccessful -> continuation.resume(Unit)
                else -> continuation.resumeWithException(task.exception ?: IllegalStateException("Firebase task failed"))
            }
        }
    }

    private suspend fun Task<String>.awaitString(): String = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            when {
                task.isSuccessful -> continuation.resume(task.result.orEmpty())
                else -> continuation.resumeWithException(task.exception ?: IllegalStateException("Firebase task failed"))
            }
        }
    }

    private companion object {
        const val HEARTBEAT_INTERVAL_MS = 60_000L
        const val HEARTBEAT_JITTER_MS = 10_000
        const val FRESH_FRAME_MS = 5_000L
        const val RECOVERY_VERIFY_ATTEMPTS = 24
        const val RECOVERY_VERIFY_DELAY_MS = 750L
        const val MAX_REPORTED_AGE_MS = 24 * 60 * 60_000L
    }
}
