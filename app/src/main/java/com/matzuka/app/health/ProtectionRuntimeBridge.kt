package com.matzuka.app.health

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Process
import com.matzuka.app.BuildConfig
import com.matzuka.app.app.ProcessIdentity
import com.matzuka.app.app.SosApplication
import com.matzuka.app.cloud.CloudGuardianStatus
import com.matzuka.app.listening.ListeningState
import com.matzuka.app.setup.SetupTestState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProtectionRuntimeSnapshot(
    val reachable: Boolean = false,
    val processName: String = "",
    val processId: Int = -1,
    val processStartedAt: Long = 0L,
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
    val listeningStateCode: String = "UNREACHABLE",
    val lastFailure: String = "",
    val restartCount: Int = 0,
    val setupTests: SetupTestState = SetupTestState(),
    val cloudGuardianStatus: CloudGuardianStatus = CloudGuardianStatus.DISABLED,
    val cloudLastHeartbeatAt: Long = 0L,
    val cloudLastHeartbeatAcceptedAt: Long = 0L,
    val cloudLastRecoveryPushAt: Long = 0L,
    val cloudLastRecoveryAckAt: Long = 0L,
    val cloudConsecutiveFailures: Int = 0,
    val cloudDetail: String = "",
)

fun ListeningState.stableCode(): String = when (this) {
    ListeningState.Stopped -> "STOPPED"
    ListeningState.Starting -> "STARTING"
    ListeningState.Listening -> "LISTENING"
    ListeningState.MicrophoneBusy -> "MICROPHONE_BUSY"
    is ListeningState.RetryWait -> "RETRY_WAIT"
    is ListeningState.Error -> "ERROR"
}

/** A private Binder bridge. It runs in the protection process and never exposes audio. */
class ProtectionStatusProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_SNAPSHOT) return super.call(method, arg, extras)
        val app = context?.applicationContext as? SosApplication ?: return null
        val health = app.health.snapshot()
        val tests = app.setupTests.state.value
        val cloud = app.cloudGuardian.snapshot()
        return Bundle().apply {
            putBoolean(KEY_REACHABLE, true)
            putString(KEY_PROCESS_NAME, ProcessIdentity.name(app))
            putInt(KEY_PROCESS_ID, Process.myPid())
            putLong(KEY_PROCESS_STARTED_AT, app.processStartedAt)
            putString(KEY_STATUS, health.status.name)
            putBoolean(KEY_ASSISTANT_SELECTED, health.assistantSelected)
            putBoolean(KEY_ASSISTANT_RUNTIME, health.assistantRuntimeBound)
            putBoolean(KEY_MICROPHONE, health.microphonePermission)
            putBoolean(KEY_MICROPHONE_SILENCED, health.microphoneSilenced)
            putBoolean(KEY_ROUTE, health.emergencyRouteReady)
            putBoolean(KEY_SERVICE, health.serviceActive)
            putBoolean(KEY_DETECTOR, health.detectorReady)
            putLong(KEY_AUDIO_AT, health.lastAudioFrameAt)
            putLong(KEY_DETECTOR_AT, health.lastDetectorHeartbeatAt)
            putLong(KEY_DETECTION_AT, health.lastSuccessfulDetectionAt)
            putString(KEY_LISTENING_STATE, health.listeningState.stableCode())
            putString(KEY_FAILURE, health.lastFailure.orEmpty())
            putInt(KEY_RESTARTS, health.restartCount)
            putInt(KEY_TEST_ATTEMPTS, tests.attempts)
            putInt(KEY_TEST_SUCCESSES, tests.successes)
            putBoolean(KEY_TEST_WAITING, tests.waiting)
            putString(KEY_CLOUD_STATUS, cloud.status.name)
            putLong(KEY_CLOUD_HEARTBEAT_AT, cloud.lastHeartbeatAt)
            putLong(KEY_CLOUD_ACCEPTED_AT, cloud.lastHeartbeatAcceptedAt)
            putLong(KEY_CLOUD_PUSH_AT, cloud.lastRecoveryPushAt)
            putLong(KEY_CLOUD_ACK_AT, cloud.lastRecoveryAckAt)
            putInt(KEY_CLOUD_FAILURES, cloud.consecutiveFailures)
            putString(KEY_CLOUD_DETAIL, cloud.detail)
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val METHOD_SNAPSHOT = "snapshot"
        const val KEY_REACHABLE = "reachable"
        const val KEY_PROCESS_NAME = "process_name"
        const val KEY_PROCESS_ID = "process_id"
        const val KEY_PROCESS_STARTED_AT = "process_started_at"
        const val KEY_STATUS = "status"
        const val KEY_ASSISTANT_SELECTED = "assistant_selected"
        const val KEY_ASSISTANT_RUNTIME = "assistant_runtime"
        const val KEY_MICROPHONE = "microphone"
        const val KEY_MICROPHONE_SILENCED = "microphone_silenced"
        const val KEY_ROUTE = "route"
        const val KEY_SERVICE = "service"
        const val KEY_DETECTOR = "detector"
        const val KEY_AUDIO_AT = "audio_at"
        const val KEY_DETECTOR_AT = "detector_at"
        const val KEY_DETECTION_AT = "detection_at"
        const val KEY_LISTENING_STATE = "listening_state"
        const val KEY_FAILURE = "failure"
        const val KEY_RESTARTS = "restarts"
        const val KEY_TEST_ATTEMPTS = "test_attempts"
        const val KEY_TEST_SUCCESSES = "test_successes"
        const val KEY_TEST_WAITING = "test_waiting"
        const val KEY_CLOUD_STATUS = "cloud_status"
        const val KEY_CLOUD_HEARTBEAT_AT = "cloud_heartbeat_at"
        const val KEY_CLOUD_ACCEPTED_AT = "cloud_accepted_at"
        const val KEY_CLOUD_PUSH_AT = "cloud_push_at"
        const val KEY_CLOUD_ACK_AT = "cloud_ack_at"
        const val KEY_CLOUD_FAILURES = "cloud_failures"
        const val KEY_CLOUD_DETAIL = "cloud_detail"
    }
}

class ProtectionStatusClient(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val mutable = MutableStateFlow(ProtectionRuntimeSnapshot())
    val state: StateFlow<ProtectionRuntimeSnapshot> = mutable.asStateFlow()
    private var pollingJob: Job? = null
    private val uri = Uri.parse("content://${BuildConfig.APPLICATION_ID}.protection-status")

    fun startPolling() {
        if (pollingJob?.isActive == true) return
        pollingJob = scope.launch {
            while (isActive) {
                refresh()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    suspend fun refresh(): ProtectionRuntimeSnapshot {
        val snapshot = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.call(uri, ProtectionStatusProvider.METHOD_SNAPSHOT, null, null)
                    ?.toSnapshot()
                    ?: ProtectionRuntimeSnapshot()
            }.getOrDefault(ProtectionRuntimeSnapshot())
        }
        mutable.value = snapshot
        return snapshot
    }

    private fun Bundle.toSnapshot() = ProtectionRuntimeSnapshot(
        reachable = getBoolean(ProtectionStatusProvider.KEY_REACHABLE),
        processName = getString(ProtectionStatusProvider.KEY_PROCESS_NAME).orEmpty(),
        processId = getInt(ProtectionStatusProvider.KEY_PROCESS_ID, -1),
        processStartedAt = getLong(ProtectionStatusProvider.KEY_PROCESS_STARTED_AT),
        status = runCatching {
            ProtectionStatus.valueOf(getString(ProtectionStatusProvider.KEY_STATUS).orEmpty())
        }.getOrDefault(ProtectionStatus.INACTIVE),
        assistantSelected = getBoolean(ProtectionStatusProvider.KEY_ASSISTANT_SELECTED),
        assistantRuntimeBound = getBoolean(ProtectionStatusProvider.KEY_ASSISTANT_RUNTIME),
        microphonePermission = getBoolean(ProtectionStatusProvider.KEY_MICROPHONE),
        microphoneSilenced = getBoolean(ProtectionStatusProvider.KEY_MICROPHONE_SILENCED),
        emergencyRouteReady = getBoolean(ProtectionStatusProvider.KEY_ROUTE),
        serviceActive = getBoolean(ProtectionStatusProvider.KEY_SERVICE),
        detectorReady = getBoolean(ProtectionStatusProvider.KEY_DETECTOR),
        lastAudioFrameAt = getLong(ProtectionStatusProvider.KEY_AUDIO_AT),
        lastDetectorHeartbeatAt = getLong(ProtectionStatusProvider.KEY_DETECTOR_AT),
        lastSuccessfulDetectionAt = getLong(ProtectionStatusProvider.KEY_DETECTION_AT),
        listeningStateCode = getString(ProtectionStatusProvider.KEY_LISTENING_STATE).orEmpty(),
        lastFailure = getString(ProtectionStatusProvider.KEY_FAILURE).orEmpty(),
        restartCount = getInt(ProtectionStatusProvider.KEY_RESTARTS),
        setupTests = SetupTestState(
            attempts = getInt(ProtectionStatusProvider.KEY_TEST_ATTEMPTS),
            successes = getInt(ProtectionStatusProvider.KEY_TEST_SUCCESSES),
            waiting = getBoolean(ProtectionStatusProvider.KEY_TEST_WAITING),
        ),
        cloudGuardianStatus = runCatching {
            CloudGuardianStatus.valueOf(getString(ProtectionStatusProvider.KEY_CLOUD_STATUS).orEmpty())
        }.getOrDefault(CloudGuardianStatus.DISABLED),
        cloudLastHeartbeatAt = getLong(ProtectionStatusProvider.KEY_CLOUD_HEARTBEAT_AT),
        cloudLastHeartbeatAcceptedAt = getLong(ProtectionStatusProvider.KEY_CLOUD_ACCEPTED_AT),
        cloudLastRecoveryPushAt = getLong(ProtectionStatusProvider.KEY_CLOUD_PUSH_AT),
        cloudLastRecoveryAckAt = getLong(ProtectionStatusProvider.KEY_CLOUD_ACK_AT),
        cloudConsecutiveFailures = getInt(ProtectionStatusProvider.KEY_CLOUD_FAILURES),
        cloudDetail = getString(ProtectionStatusProvider.KEY_CLOUD_DETAIL).orEmpty(),
    )

    private companion object { const val POLL_INTERVAL_MS = 1_000L }
}
