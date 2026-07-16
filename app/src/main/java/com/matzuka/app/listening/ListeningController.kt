package com.matzuka.app.listening

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import com.matzuka.app.alert.EmergencyActionCoordinator
import com.matzuka.app.assistant.AssistantStatusChecker
import com.matzuka.app.audio.AndroidAudioRecorder
import com.matzuka.app.audio.AudioFrameBuffer
import com.matzuka.app.audio.AudioRecorder
import com.matzuka.app.data.AppSettingsRepository
import com.matzuka.app.data.DiagnosticsRepository
import com.matzuka.app.detection.DetectionGate
import com.matzuka.app.detection.KeywordDetector
import com.matzuka.app.health.HealthRepository
import com.matzuka.app.setup.SetupTestManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ListeningController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val detector: KeywordDetector,
    private val detectionGate: DetectionGate,
    private val emergency: EmergencyActionCoordinator,
    private val setupTests: SetupTestManager,
    private val settings: AppSettingsRepository,
    private val assistant: AssistantStatusChecker,
    private val health: HealthRepository,
    private val diagnostics: DiagnosticsRepository,
    private val recorderFactory: ((Boolean) -> Unit) -> AudioRecorder = { callback ->
        AndroidAudioRecorder(context, callback)
    },
) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<ListeningState>(ListeningState.Stopped)
    val state: StateFlow<ListeningState> = mutableState.asStateFlow()
    private var job: Job? = null
    private var jobStartedAt = 0L
    private var recorder: AudioRecorder? = null
    private var generation = 0L
    @Volatile private var setupMode = false
    private val buffer = AudioFrameBuffer()
    private var detectorInitialized = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastWakeRenewalAt = 0L

    suspend fun start(forSetupTest: Boolean = false) {
        mutex.withLock {
            if (job?.isActive == true && setupMode == forSetupTest) return@withLock
            if (job != null || recorder != null) stopLocked()
            startLocked(forSetupTest)
        }
    }

    suspend fun recoverIfStale(now: Long = System.currentTimeMillis()) {
        mutex.withLock {
            val active = job?.isActive == true
            val snapshot = health.snapshot()
            val shouldRestart = ListenerWatchdogPolicy.shouldRestart(active, jobStartedAt, snapshot.lastAudioFrameAt, now)
            if (!shouldRestart) {
                diagnostics.event(
                    "listener",
                    "watchdog_healthy",
                    "frameAgeMs=${if (snapshot.lastAudioFrameAt > 0L) (now - snapshot.lastAudioFrameAt).coerceAtLeast(0L) else -1L}",
                )
                return@withLock
            }
            if (job != null || recorder != null) stopLocked()
            health.update {
                it.copy(
                    restartCount = it.restartCount + 1,
                    lastFailure = if (active) "watchdog_stale_audio" else "watchdog_listener_missing",
                )
            }
            startLocked(forSetupTest = false)
            diagnostics.event(
                "listener",
                "watchdog_restarted",
                "wasActive=$active frameAgeMs=${if (snapshot.lastAudioFrameAt > 0L) (now - snapshot.lastAudioFrameAt).coerceAtLeast(0L) else -1L}",
            )
        }
    }

    private fun startLocked(forSetupTest: Boolean) {
        setupMode = forSetupTest
        generation++
        val mine = generation
        jobStartedAt = System.currentTimeMillis()
        acquireWakeLock()
        job = scope.launch { runLoop(mine) }
    }

    suspend fun stop() {
        mutex.withLock { stopLocked() }
    }

    private suspend fun stopLocked() {
        generation++
        val current = job
        job = null
        jobStartedAt = 0L
        current?.cancelAndJoin()
        recorder?.stop()
        recorder = null
        buffer.clear()
        detector.reset()
        releaseWakeLock()
        setState(ListeningState.Stopped)
    }

    private suspend fun runLoop(mine: Long) {
        var attempt = 0
        var healthySince = 0L
        var lastPrerequisiteCheckAt = 0L
        while (scope.isActive && mine == generation) {
            val appSettings = settings.current()
            val assistantActive = assistant.isActive()
            val microphoneGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val routeReady = ProtectionReadiness.emergencyRouteReady(context, settings, appSettings)
            health.update {
                it.copy(
                    assistantSelected = assistantActive,
                    microphonePermission = microphoneGranted,
                    emergencyRouteReady = routeReady,
                )
            }
            val normalReady = appSettings.protectionEnabled && appSettings.setupCompleted && assistantActive
            if ((!setupMode && !normalReady) || !microphoneGranted) {
                val reason = "Protection prerequisites are not satisfied"
                health.update { it.copy(lastFailure = reason) }
                setState(ListeningState.Error(reason))
                break
            }
            setState(ListeningState.Starting)
            if (!detectorInitialized) {
                val initialized = detector.initialize()
                if (initialized.isFailure) {
                    val reason = "Detector initialization failed"
                    health.update { it.copy(lastFailure = reason) }
                    setState(ListeningState.Error(reason))
                    diagnostics.event("listener", "detector_init_failed", initialized.exceptionOrNull()?.javaClass?.simpleName.orEmpty())
                    break
                }
                detectorInitialized = true
                health.update { it.copy(detectorReady = true) }
            }
            val local = recorderFactory { silenced ->
                if (mine == generation) {
                    health.update {
                        it.copy(
                            microphoneSilenced = silenced,
                            lastFailure = if (silenced) "microphone_client_silenced" else it.lastFailure?.takeUnless { failure ->
                                failure == "microphone_client_silenced"
                            },
                        )
                    }
                    scope.launch {
                        diagnostics.event(
                            "audio",
                            "client_silenced_changed",
                            "generation=$mine silenced=$silenced",
                        )
                    }
                }
            }.also { recorder = it }
            setState(ListeningState.Listening)
            val result = local.start { frame ->
                val now = System.currentTimeMillis()
                if (!setupMode && now - lastPrerequisiteCheckAt >= 5_000L) {
                    lastPrerequisiteCheckAt = now
                    val currentSettings = settings.current()
                    val microphoneGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    val assistantActive = assistant.isActive()
                    val routeReady = ProtectionReadiness.emergencyRouteReady(context, settings, currentSettings)
                    health.update {
                        it.copy(
                            assistantSelected = assistantActive,
                            microphonePermission = microphoneGranted,
                            emergencyRouteReady = routeReady,
                        )
                    }
                    if (!currentSettings.setupCompleted || !currentSettings.protectionEnabled || !assistantActive || !microphoneGranted) {
                        diagnostics.event(
                            "listener",
                            "prerequisite_lost",
                            "setup=${currentSettings.setupCompleted} protection=${currentSettings.protectionEnabled} assistant=$assistantActive microphone=$microphoneGranted",
                        )
                        throw ProtectionPrerequisiteLostException("Protection prerequisites changed while listening")
                    }
                }
                if (now - lastWakeRenewalAt >= 5 * 60_000L) renewWakeLock()
                if (healthySince == 0L) healthySince = now
                if (now - healthySince >= 30_000L) attempt = 0
                health.update {
                    it.copy(
                        lastAudioFrameAt = now,
                        lastFailure = if (it.microphoneSilenced) "microphone_client_silenced" else null,
                    )
                }
                buffer.append(frame)?.let { window ->
                    val detection = detector.process(window)
                    health.update { current -> current.copy(lastDetectorHeartbeatAt = System.currentTimeMillis()) }
                    if (setupMode && detection.keywordDetected && setupTests.consumeDetection()) {
                        diagnostics.event("setup_test", "detected", "confidence=${detection.confidence}")
                    } else if (!setupMode && detectionGate.accept(detection)) {
                        health.update { current -> current.copy(lastSuccessfulDetectionAt = System.currentTimeMillis()) }
                        emergency.onDetection(detection)
                    }
                }
            }
            recorder = null
            if (mine != generation) break
            if (result.exceptionOrNull() is ProtectionPrerequisiteLostException) {
                val reason = result.exceptionOrNull()?.message ?: "Protection prerequisites changed"
                health.update { it.copy(lastFailure = reason) }
                setState(ListeningState.Error(reason))
                break
            }
            healthySince = 0L
            attempt++
            val reason = result.exceptionOrNull()?.javaClass?.simpleName ?: "recorder_stopped"
            health.update { it.copy(lastFailure = reason, restartCount = it.restartCount + 1) }
            val wait = RetryPolicy.delayForAttempt(attempt)
            setState(if (result.exceptionOrNull() is AudioReadException) ListeningState.MicrophoneBusy else ListeningState.RetryWait(attempt, System.currentTimeMillis() + wait))
            diagnostics.event("listener", "retry", "attempt=$attempt wait=$wait reason=$reason")
            delay(wait)
        }
        recorder?.stop(); recorder = null
        health.update { it.copy(microphoneSilenced = false) }
        setupMode = false
        releaseWakeLock()
    }

    private fun setState(value: ListeningState) {
        mutableState.value = value
        health.update { it.copy(listeningState = value) }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Hatzilu:Listener").apply {
            setReferenceCounted(false); acquire(10 * 60_000L)
        }
        lastWakeRenewalAt = System.currentTimeMillis()
    }

    private fun renewWakeLock() {
        wakeLock?.let { lock ->
            if (lock.isHeld) lock.release()
            lock.acquire(10 * 60_000L)
            lastWakeRenewalAt = System.currentTimeMillis()
        }
    }

    private fun releaseWakeLock() { wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null; lastWakeRenewalAt = 0L }

}
