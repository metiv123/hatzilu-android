package com.matzuka.app.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import androidx.core.content.ContextCompat
import com.matzuka.app.R
import com.matzuka.app.app.MainActivity
import com.matzuka.app.app.SosApplication
import com.matzuka.app.listening.ListenerPrerequisites
import com.matzuka.app.listening.ProtectionHealthNotification
import com.matzuka.app.listening.ProtectionReadiness
import com.matzuka.app.listening.ProtectionRecoveryScheduler
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The selected assistant is the sole owner of the always-on microphone runtime.
 *
 * Android keeps the selected VoiceInteractionService alive for hotword use. Keeping
 * AudioRecord and the microphone foreground notification in this service avoids the
 * prohibited Android 14+ path where an alarm receiver creates a new microphone FGS.
 */
class SosVoiceInteractionService : VoiceInteractionService() {
    private val app: SosApplication get() = application as SosApplication
    private val instanceId = instanceSequence.incrementAndGet()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val commandMutex = Mutex()
    private var readyToken = 0L
    @Volatile private var runtimeReady = false
    @Volatile private var tornDown = false
    @Volatile private var foregroundStarted = false
    @Volatile private var setupTestMode = false
    private var setupTimeoutGeneration = 0L
    private var actionReceiver: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        app.applicationScope.launch {
            app.diagnostics.event("assistant_runtime", "created", "instance=$instanceId")
        }
    }

    fun requestIncidentSession(args: Bundle) {
        mainHandler.post {
            runCatching { showSession(args, 0) }
                .onSuccess {
                    app.applicationScope.launch {
                        app.diagnostics.event(
                            "assistant",
                            "show_session_requested",
                            "incident=${args.getString(SosVoiceInteractionSession.ARG_INCIDENT_ID).orEmpty()}",
                        )
                    }
                }
                .onFailure { failure ->
                    app.applicationScope.launch {
                        args.getString(SosVoiceInteractionSession.ARG_INCIDENT_ID)
                            ?.takeIf(String::isNotBlank)
                            ?.let { app.emergencyCoordinator.sessionFailed(it, "show_session_exception") }
                        app.diagnostics.event(
                            "assistant",
                            "show_session_failed",
                            "incident=${args.getString(SosVoiceInteractionSession.ARG_INCIDENT_ID).orEmpty()} " +
                                failure.toDiagnosticDetail(),
                        )
                    }
                }
        }
    }

    override fun onPrepareToShowSession(args: Bundle, flags: Int) {
        super.onPrepareToShowSession(args, flags)
        app.applicationScope.launch {
            app.diagnostics.event(
                "assistant",
                "prepare_show_session",
                "incident=${args.getString(SosVoiceInteractionSession.ARG_INCIDENT_ID).orEmpty()} flags=$flags",
            )
        }
    }

    override fun onShowSessionFailed(args: Bundle) {
        val incidentId = args.getString(SosVoiceInteractionSession.ARG_INCIDENT_ID).orEmpty()
        app.applicationScope.launch {
            if (incidentId.isNotBlank()) app.emergencyCoordinator.sessionFailed(incidentId, "platform_callback")
            app.diagnostics.event("assistant", "show_session_callback_failed", "incident=$incidentId")
        }
    }

    override fun onReady() {
        super.onReady()
        if (tornDown) {
            app.applicationScope.launch { app.diagnostics.event("assistant", "late_ready_ignored", "instance=$instanceId") }
            return
        }
        if (!app.assistantStatus.isActive()) {
            app.applicationScope.launch { app.diagnostics.event("assistant", "ready_ignored_not_active") }
            return
        }
        runtimeReady = true
        readyToken = lifecycleSequence.incrementAndGet()
        activeReadyToken.set(readyToken)
        setDisabledShowContext(
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
        )
        AssistantSessionGateway.attach(this)
        registerActionReceiver()
        app.health.update { it.copy(assistantSelected = true, assistantRuntimeBound = true) }
        app.applicationScope.launch {
            handleStart(source = "assistant_ready", recoverStale = false)
            app.diagnostics.event("assistant", "ready", "instance=$instanceId token=$readyToken")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (tornDown) return START_NOT_STICKY
        val action = intent?.action ?: ACTION_START_LISTENING
        val source = intent?.getStringExtra(EXTRA_SOURCE) ?: if (intent == null) "sticky_restart" else "unspecified"
        if (action != ACTION_STOP_LISTENING && !ensureForeground("command:$source")) return START_NOT_STICKY
        app.applicationScope.launch {
            commandMutex.withLock {
                app.diagnostics.event(
                    "assistant_runtime",
                    "start_command",
                    "instance=$instanceId action=$action source=$source flags=$flags startId=$startId ready=$runtimeReady",
                )
                when (action) {
                    ACTION_STOP_LISTENING -> handleStop("command:$source")
                    ACTION_START_SETUP_TEST -> handleSetupTest(startId)
                    ACTION_RESUME_LISTENING -> handleStart(source, recoverStale = true)
                    else -> handleStart(
                        source,
                        recoverStale = source.startsWith("recovery") || source.startsWith("cloud_guardian"),
                    )
                }
            }
        }
        return if (action == ACTION_STOP_LISTENING || action == ACTION_START_SETUP_TEST) START_NOT_STICKY else START_STICKY
    }

    private suspend fun handleStart(source: String, recoverStale: Boolean) {
        setupTestMode = false
        setupTimeoutGeneration++
        val settings = app.settings.current()
        val microphoneGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val assistantSelected = app.assistantStatus.isActive()
        val routeReady = ProtectionReadiness.emergencyRouteReady(this, app.settings, settings)
        app.health.update {
            it.copy(
                assistantSelected = assistantSelected,
                assistantRuntimeBound = runtimeReady,
                microphonePermission = microphoneGranted,
                emergencyRouteReady = routeReady,
                serviceActive = foregroundStarted,
            )
        }
        val prerequisites = ListenerPrerequisites(
            settings.setupCompleted,
            settings.protectionEnabled,
            assistantSelected,
            microphoneGranted,
        )
        if (!prerequisites.ready) {
            app.listeningController.stop()
            stopForegroundRuntime()
            stopSelf()
            if (!settings.setupCompleted || !settings.protectionEnabled) ProtectionRecoveryScheduler.cancel(this)
            app.diagnostics.event(
                "assistant_runtime",
                "normal_start_rejected",
                "source=$source setup=${settings.setupCompleted} protection=${settings.protectionEnabled} " +
                    "assistant=$assistantSelected runtimeReady=$runtimeReady microphone=$microphoneGranted",
            )
            return
        }
        if (!foregroundStarted && !ensureForeground("normal:$source")) return
        app.emergencyCoordinator.resumePendingIncident()
        if (recoverStale) app.listeningController.recoverIfStale() else app.listeningController.start()
        app.cloudGuardian.syncFromSettings()
        ProtectionHealthNotification.cancel(this)
        ProtectionRecoveryScheduler.schedule(this, "periodic")
        app.diagnostics.event(
            "assistant_runtime",
            "listener_ensured",
            "source=$source instance=$instanceId runtimeReady=$runtimeReady",
        )
    }

    private suspend fun handleSetupTest(startId: Int) {
        setupTestMode = true
        val timeoutGeneration = ++setupTimeoutGeneration
        if (!app.setupTests.startAttempt()) {
            app.diagnostics.event("assistant_runtime", "setup_test_rejected", "instance=$instanceId")
            return
        }
        app.listeningController.start(forSetupTest = true)
        app.diagnostics.event(
            "assistant_runtime",
            "setup_test_started",
            "instance=$instanceId attempt=${app.setupTests.state.value.attempts + 1}",
        )
        app.applicationScope.launch {
            delay(SETUP_TEST_SERVICE_TIMEOUT_MS)
            commandMutex.withLock {
                if (setupTestMode && setupTimeoutGeneration == timeoutGeneration) {
                    app.diagnostics.event("assistant_runtime", "setup_test_timeout", "instance=$instanceId")
                    app.listeningController.stop()
                    setupTestMode = false
                    stopForegroundRuntime()
                    stopSelfResult(startId)
                }
            }
        }
    }

    private suspend fun handleStop(reason: String) {
        setupTestMode = false
        setupTimeoutGeneration++
        app.listeningController.stop()
        app.applicationScope.launch { app.cloudGuardian.onProtectionStopped(reason) }
        ProtectionRecoveryScheduler.cancel(this)
        ProtectionHealthNotification.cancel(this)
        stopForegroundRuntime()
        stopSelf()
        app.diagnostics.event("assistant_runtime", "listener_stopped", "reason=$reason instance=$instanceId")
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        ProtectionRecoveryScheduler.schedule(this, "task_removed", ProtectionRecoveryScheduler.TASK_REMOVED_DELAY_MS)
        app.applicationScope.launch {
            val settings = app.settings.current()
            app.diagnostics.event(
                "assistant_runtime",
                "task_removed",
                "instance=$instanceId setupTest=$setupTestMode setup=${settings.setupCompleted} " +
                    "protection=${settings.protectionEnabled} assistant=${app.assistantStatus.isActive()} " +
                    "foreground=$foregroundStarted",
            )
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onShutdown() {
        tornDown = true
        runtimeReady = false
        unregisterActionReceiver()
        AssistantSessionGateway.detach(this)
        val token = readyToken
        app.applicationScope.launch {
            commandMutex.withLock {
                app.listeningController.stop()
                stopForegroundRuntime()
                val selected = app.assistantStatus.isActive()
                val latest = activeReadyToken.get() == token
                if (latest) activeReadyToken.compareAndSet(token, 0L)
                app.health.update {
                    it.copy(assistantSelected = selected, assistantRuntimeBound = false, serviceActive = false)
                }
                app.diagnostics.event(
                    "assistant",
                    "shutdown",
                    "instance=$instanceId token=$token latest=$latest selected=$selected",
                )
                if (!selected) ProtectionRecoveryScheduler.cancel(this@SosVoiceInteractionService)
            }
        }
        super.onShutdown()
    }

    override fun onDestroy() {
        tornDown = true
        runtimeReady = false
        unregisterActionReceiver()
        AssistantSessionGateway.detach(this)
        app.health.update { it.copy(assistantRuntimeBound = false, serviceActive = false) }
        app.applicationScope.launch {
            commandMutex.withLock {
                app.listeningController.stop()
                stopForegroundRuntime()
                app.diagnostics.event("assistant_runtime", "destroyed", "instance=$instanceId token=$readyToken")
            }
        }
        super.onDestroy()
    }

    private fun registerActionReceiver() {
        if (actionReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                app.applicationScope.launch {
                    commandMutex.withLock {
                        app.diagnostics.event("assistant_runtime", "broadcast_command", "action=$action")
                        when (action) {
                            ACTION_STOP_LISTENING -> handleStop("broadcast")
                            ACTION_RESUME_LISTENING -> handleStart("broadcast_resume", recoverStale = true)
                            ACTION_START_LISTENING -> handleStart("broadcast_start", recoverStale = false)
                        }
                    }
                }
            }
        }
        actionReceiver = receiver
        val filter = IntentFilter().apply {
            addAction(ACTION_START_LISTENING)
            addAction(ACTION_STOP_LISTENING)
            addAction(ACTION_RESUME_LISTENING)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun unregisterActionReceiver() {
        actionReceiver?.let { receiver -> runCatching { unregisterReceiver(receiver) } }
        actionReceiver = null
    }

    private fun ensureForeground(source: String): Boolean {
        if (foregroundStarted) return true
        val microphoneGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!microphoneGranted) {
            app.health.update { it.copy(microphonePermission = false, serviceActive = false, lastFailure = "microphone_permission_missing") }
            app.applicationScope.launch {
                app.diagnostics.event("assistant_runtime", "foreground_rejected", "source=$source microphone=false")
            }
            return false
        }
        createListenerChannel()
        val result = runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(LISTENER_NOTIFICATION_ID, listenerNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(LISTENER_NOTIFICATION_ID, listenerNotification())
            }
        }
        val failure = result.exceptionOrNull()
        foregroundStarted = result.isSuccess
        app.health.update {
            it.copy(
                microphonePermission = true,
                serviceActive = result.isSuccess,
                lastFailure = failure?.javaClass?.simpleName,
            )
        }
        app.applicationScope.launch {
            app.diagnostics.event(
                "assistant_runtime",
                if (result.isSuccess) "foreground_started" else "foreground_start_failed",
                "source=$source instance=$instanceId ${failure?.toDiagnosticDetail().orEmpty()}",
            )
        }
        if (result.isFailure) {
            ProtectionHealthNotification.show(this)
            stopSelf()
        }
        return result.isSuccess
    }

    private fun stopForegroundRuntime() {
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        foregroundStarted = false
        app.health.update { it.copy(serviceActive = false) }
    }

    private fun listenerNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            LISTENER_NOTIFICATION_ID,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, LISTENER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("הגנת הצילו פעילה")
            .setContentText("האפליקציה מאזינה למילת המצוקה")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun createListenerChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(LISTENER_CHANNEL_ID, "הגנת הצילו", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    private fun Throwable.toDiagnosticDetail(): String {
        val message = message.orEmpty().replace('\n', ' ').replace('\r', ' ').take(240)
        return "error=${javaClass.simpleName} message=$message"
    }

    companion object {
        const val LISTENER_CHANNEL_ID = "sos_listener_silent_v3"
        const val LISTENER_NOTIFICATION_ID = 902
        const val ACTION_START_LISTENING = "com.matzuka.app.START_LISTENER_VIA_ASSISTANT"
        const val ACTION_STOP_LISTENING = "com.matzuka.app.STOP_LISTENER_VIA_ASSISTANT"
        const val ACTION_RESUME_LISTENING = "com.matzuka.app.RESUME_LISTENER_VIA_ASSISTANT"
        const val ACTION_START_SETUP_TEST = "com.matzuka.app.START_SETUP_TEST_VIA_ASSISTANT"
        private const val EXTRA_SOURCE = "source"
        private const val SETUP_TEST_SERVICE_TIMEOUT_MS = 60_000L
        private val lifecycleSequence = AtomicLong(0L)
        private val activeReadyToken = AtomicLong(0L)
        private val instanceSequence = AtomicLong(0L)

        fun startFromVisibleUi(context: Context, source: String): Boolean = startForegroundCommand(
            context,
            ACTION_START_LISTENING,
            source,
        )

        fun resumeFromVisibleUi(context: Context): Boolean = startForegroundCommand(
            context,
            ACTION_RESUME_LISTENING,
            "recovery_notification",
        )

        fun resumeFromCloudPush(context: Context): Boolean = startForegroundCommand(
            context,
            ACTION_RESUME_LISTENING,
            "cloud_guardian_push",
        )

        fun startSetupTestFromVisibleUi(context: Context): Boolean = startForegroundCommand(
            context,
            ACTION_START_SETUP_TEST,
            "setup_test",
        )

        fun stopListening(context: Context) {
            ProtectionRecoveryScheduler.cancel(context)
            ProtectionHealthNotification.cancel(context)
            val command = Intent(context, SosVoiceInteractionService::class.java)
                .setAction(ACTION_STOP_LISTENING)
                .putExtra(EXTRA_SOURCE, "visible_ui_stop")
            runCatching { context.startService(command) }
            context.sendBroadcast(Intent(ACTION_STOP_LISTENING).setPackage(context.packageName))
        }

        private fun startForegroundCommand(context: Context, action: String, source: String): Boolean {
            val intent = Intent(context, SosVoiceInteractionService::class.java)
                .setAction(action)
                .putExtra(EXTRA_SOURCE, source)
            val result = runCatching { context.startForegroundService(intent) }
            result.exceptionOrNull()?.let { failure ->
                (context.applicationContext as? SosApplication)?.let { app ->
                    app.applicationScope.launch {
                        app.diagnostics.event(
                            "assistant_runtime",
                            "command_request_failed",
                            "source=$source action=$action ${failure.toDiagnosticDetailStatic()}",
                        )
                    }
                }
            }
            return result.isSuccess
        }

        private fun Throwable.toDiagnosticDetailStatic(): String {
            val message = message.orEmpty().replace('\n', ' ').replace('\r', ' ').take(240)
            return "error=${javaClass.simpleName} message=$message"
        }
    }
}
