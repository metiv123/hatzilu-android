package com.matzuka.app.listening

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.matzuka.app.R
import com.matzuka.app.app.MainActivity
import com.matzuka.app.app.SosApplication
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ListeningForegroundService : Service() {
    private val app: SosApplication get() = application as SosApplication
    private val instanceId = instanceSequence.incrementAndGet()
    private var foregroundStarted = false
    @Volatile private var setupTestMode = false
    private var setupTimeoutGeneration = 0L
    @Volatile private var latestStartId = 0

    override fun onCreate() {
        super.onCreate()
        activeInstance.set(instanceId)
        val hasMicrophone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMicrophone) {
            app.health.update { it.copy(serviceActive = false, microphonePermission = false) }
            app.applicationScope.launch { app.diagnostics.event("listener_service", "create_rejected_missing_microphone", "instance=$instanceId") }
            stopSelf()
            return
        }

        createChannel()
        val started = runCatching {
            val notification = notification()
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        if (started.isFailure) {
            app.health.update { it.copy(serviceActive = false, microphonePermission = true, lastFailure = started.exceptionOrNull()?.javaClass?.simpleName) }
            app.applicationScope.launch {
                app.diagnostics.event("listener_service", "foreground_start_failed", "instance=$instanceId error=${started.exceptionOrNull()?.javaClass?.simpleName}")
            }
            stopSelf()
            return
        }

        foregroundStarted = true
        app.health.update { it.copy(serviceActive = true, microphonePermission = true) }
        app.applicationScope.launch { app.diagnostics.event("listener_service", "created", "instance=$instanceId") }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundStarted) return START_NOT_STICKY
        val action = intent?.action ?: ACTION_START
        val source = intent?.getStringExtra(EXTRA_SOURCE) ?: if (intent == null) "sticky_restart" else "unspecified"
        latestStartId = maxOf(latestStartId, startId)
        app.applicationScope.launch {
            serviceLifecycleMutex.withLock {
                if (activeInstance.get() != instanceId) return@withLock
                if (startId < latestStartId) {
                    app.diagnostics.event("listener_service", "stale_command_ignored", "instance=$instanceId action=$action startId=$startId latest=$latestStartId")
                    return@withLock
                }
                app.diagnostics.event(
                    "listener_service",
                    "start_command",
                    "instance=$instanceId action=${intent?.action ?: "sticky_restart"} source=$source flags=$flags startId=$startId",
                )
                when (action) {
                    ACTION_STOP -> {
                        setupTestMode = false
                        setupTimeoutGeneration++
                        app.listeningController.stop()
                        ProtectionRecoveryScheduler.cancel(this@ListeningForegroundService)
                        app.diagnostics.event("listener_service", "stopped_by_command", "instance=$instanceId startId=$startId")
                        stopSelfResult(startId)
                    }
                    ACTION_START_SETUP_TEST -> {
                        setupTestMode = true
                        val timeoutGeneration = ++setupTimeoutGeneration
                        val attemptStarted = app.setupTests.startAttempt()
                        if (attemptStarted) {
                            app.listeningController.start(forSetupTest = true)
                            app.diagnostics.event(
                                "listener_service",
                                "setup_test_started",
                                "instance=$instanceId attempt=${app.setupTests.state.value.attempts + 1}",
                            )
                            scheduleSetupTimeout(startId, timeoutGeneration)
                        } else {
                            app.diagnostics.event("listener_service", "setup_test_rejected", "instance=$instanceId")
                        }
                    }
                    else -> {
                        setupTimeoutGeneration++
                        startNormalOrStop(startId, source)
                    }
                }
            }
        }
        return if (action == ACTION_START) START_STICKY else START_NOT_STICKY
    }

    private suspend fun startNormalOrStop(startId: Int, source: String) {
        setupTestMode = false
        val settings = app.settings.current()
        val hasMicrophone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val assistantActive = app.assistantStatus.isActive()
        val emergencyRouteReady = ProtectionReadiness.emergencyRouteReady(this, app.settings, settings)
        app.health.update {
            it.copy(
                assistantActive = assistantActive,
                microphonePermission = hasMicrophone,
                emergencyRouteReady = emergencyRouteReady,
            )
        }
        val prerequisites = ListenerPrerequisites(settings.setupCompleted, settings.protectionEnabled, assistantActive, hasMicrophone)
        if (!prerequisites.ready) {
            app.diagnostics.event(
                "listener_service",
                "normal_start_rejected",
                "instance=$instanceId setup=${settings.setupCompleted} protection=${settings.protectionEnabled} assistant=$assistantActive microphone=$hasMicrophone",
            )
            app.listeningController.stop()
            if (!settings.setupCompleted || !settings.protectionEnabled) ProtectionRecoveryScheduler.cancel(this)
            stopSelfResult(startId)
            return
        }
        app.emergencyCoordinator.resumePendingIncident()
        if (source.startsWith("watchdog:")) app.listeningController.recoverIfStale()
        else app.listeningController.start()
        ProtectionHealthNotification.cancel(this)
        ProtectionRecoveryScheduler.schedule(this, "periodic")
        app.diagnostics.event("listener_service", "normal_listener_ensured", "instance=$instanceId")
    }

    private fun scheduleSetupTimeout(startId: Int, timeoutGeneration: Long) {
        app.applicationScope.launch {
            delay(SETUP_TEST_SERVICE_TIMEOUT_MS)
            serviceLifecycleMutex.withLock {
                if (activeInstance.get() == instanceId && setupTestMode && setupTimeoutGeneration == timeoutGeneration) {
                    app.diagnostics.event("listener_service", "setup_test_timeout", "instance=$instanceId")
                    app.listeningController.stop()
                    stopSelfResult(startId)
                }
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Schedule before returning from the callback. Xiaomi may kill the process
        // before work queued on applicationScope gets a chance to run.
        ProtectionRecoveryScheduler.schedule(
            this,
            "task_removed",
            ProtectionRecoveryScheduler.TASK_REMOVED_DELAY_MS,
        )
        app.applicationScope.launch {
            serviceLifecycleMutex.withLock {
                if (activeInstance.get() != instanceId) return@withLock
                val settings = app.settings.current()
                val assistantActive = app.assistantStatus.isActive()
                app.diagnostics.event(
                    "listener_service",
                    "task_removed",
                    "instance=$instanceId setupTest=$setupTestMode setup=${settings.setupCompleted} protection=${settings.protectionEnabled} assistant=$assistantActive",
                )
                if (setupTestMode) {
                    app.listeningController.stop()
                    stopSelf()
                } else if (settings.setupCompleted && settings.protectionEnabled && assistantActive) {
                    app.diagnostics.event(
                        "recovery",
                        "watchdog_scheduled",
                        "reason=task_removed delayMs=${ProtectionRecoveryScheduler.TASK_REMOVED_DELAY_MS}",
                    )
                    app.emergencyCoordinator.resumePendingIncident()
                    app.listeningController.start()
                } else {
                    app.listeningController.stop()
                    stopSelf()
                }
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        foregroundStarted = false
        val mine = instanceId
        app.applicationScope.launch {
            serviceLifecycleMutex.withLock {
                val isLatest = activeInstance.get() == mine
                app.diagnostics.event("listener_service", "destroyed", "instance=$mine latest=$isLatest")
                if (isLatest) {
                    activeInstance.compareAndSet(mine, 0L)
                    app.health.update { it.copy(serviceActive = false) }
                    app.listeningController.stop()
                }
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            902,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("הגנת הצילו פעילה")
            .setContentText("האפליקציה מאזינה למילת המצוקה")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "הגנת הצילו", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    companion object {
        const val CHANNEL_ID = "sos_listener_silent_v3"
        const val NOTIFICATION_ID = 902
        const val ACTION_START = "com.matzuka.app.START_LISTENER"
        const val ACTION_STOP = "com.matzuka.app.STOP_LISTENER"
        const val ACTION_START_SETUP_TEST = "com.matzuka.app.START_SETUP_TEST"
        private const val EXTRA_SOURCE = "source"
        private const val SETUP_TEST_SERVICE_TIMEOUT_MS = 60_000L
        private val instanceSequence = AtomicLong(0L)
        private val activeInstance = AtomicLong(0L)
        private val serviceLifecycleMutex = Mutex()

        fun start(context: Context, source: String = "direct"): Boolean {
            return request(
                context,
                Intent(context, ListeningForegroundService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_SOURCE, source),
                source,
            )
        }

        fun startSetupTest(context: Context): Boolean = request(
            context,
            Intent(context, ListeningForegroundService::class.java)
                .setAction(ACTION_START_SETUP_TEST)
                .putExtra(EXTRA_SOURCE, "setup_test"),
            "setup_test",
        )

        private fun request(context: Context, intent: Intent, source: String): Boolean {
            val result = runCatching {
                context.startForegroundService(intent)
            }
            result.exceptionOrNull()?.let { failure ->
                (context.applicationContext as? SosApplication)?.let { app ->
                    app.applicationScope.launch {
                        app.diagnostics.event(
                            "listener_service",
                            "request_failed",
                            "source=$source error=${failure.javaClass.simpleName}",
                        )
                    }
                }
            }
            return result.isSuccess
        }

        fun stop(context: Context) {
            ProtectionRecoveryScheduler.cancel(context)
            ProtectionHealthNotification.cancel(context)
            val intent = Intent(context, ListeningForegroundService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }.onFailure {
                context.stopService(Intent(context, ListeningForegroundService::class.java))
            }
        }
    }
}
