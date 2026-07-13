package com.matzuka.app.listening

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.matzuka.app.R
import com.matzuka.app.app.MainActivity
import com.matzuka.app.app.SosApplication
import com.matzuka.app.health.ProtectionStatus
import com.matzuka.app.health.stableCode
import kotlinx.coroutines.launch

data class RecoveryPrerequisites(
    val setupCompleted: Boolean,
    val protectionEnabled: Boolean,
    val assistantActive: Boolean,
    val microphoneGranted: Boolean,
) {
    val eligible: Boolean
        get() = setupCompleted && protectionEnabled && assistantActive && microphoneGranted
}

object ProtectionRecoveryScheduler {
    const val TASK_REMOVED_DELAY_MS = 15_000L
    const val PERIODIC_CHECK_MS = 5 * 60_000L
    const val BOOT_PROBE_DELAY_MS = 90_000L
    const val BOOT_PROBE_REASON = "boot_probe"
    private const val REQUEST_CODE = 3905
    private const val ACTION_RECOVER = "com.matzuka.app.RECOVER_PROTECTION"
    private const val EXTRA_REASON = "reason"
    private const val EXTRA_DUE_ELAPSED = "due_elapsed"

    fun schedule(context: Context, reason: String, delayMs: Long = PERIODIC_CHECK_MS) {
        val dueElapsed = SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(1_000L)
        val pending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, ProtectionRecoveryReceiver::class.java)
                .setAction(ACTION_RECOVER)
                .putExtra(EXTRA_REASON, reason)
                .putExtra(EXTRA_DUE_ELAPSED, dueElapsed),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            dueElapsed,
            pending,
        )
    }

    fun cancel(context: Context) {
        val pending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, ProtectionRecoveryReceiver::class.java).setAction(ACTION_RECOVER),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        context.getSystemService(AlarmManager::class.java).cancel(pending)
        pending.cancel()
    }

    fun reason(intent: Intent): String = intent.getStringExtra(EXTRA_REASON).orEmpty()
    fun mayRequestMicrophoneListener(reason: String): Boolean = reason != BOOT_PROBE_REASON
    fun firedLatenessMs(intent: Intent): Long {
        val due = intent.getLongExtra(EXTRA_DUE_ELAPSED, 0L)
        return if (due <= 0L) -1L else (SystemClock.elapsedRealtime() - due).coerceAtLeast(0L)
    }
}

class ProtectionRecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val incomingReason = ProtectionRecoveryScheduler.reason(intent)
        if (ProtectionRecoveryScheduler.mayRequestMicrophoneListener(incomingReason)) {
            // Rearm before asynchronous work so a process kill or transient
            // DataStore failure cannot permanently break the watchdog chain.
            runCatching { ProtectionRecoveryScheduler.schedule(context, "receiver_guard") }
        }
        val pending = goAsync()
        val app = context.applicationContext as SosApplication
        app.applicationScope.launch {
            try {
                val settings = app.settings.current()
                val prerequisites = RecoveryPrerequisites(
                    setupCompleted = settings.setupCompleted,
                    protectionEnabled = settings.protectionEnabled,
                    assistantActive = app.assistantStatus.isActive(),
                    microphoneGranted = ProtectionReadiness.microphoneGranted(app),
                )
                val reason = incomingReason
                val latenessMs = ProtectionRecoveryScheduler.firedLatenessMs(intent)
                app.diagnostics.event(
                    "recovery",
                    "watchdog_fired",
                    "reason=$reason latenessMs=$latenessMs eligible=${prerequisites.eligible} setup=${prerequisites.setupCompleted} " +
                        "protection=${prerequisites.protectionEnabled} assistant=${prerequisites.assistantActive} " +
                        "microphone=${prerequisites.microphoneGranted}",
                )
                if (!ProtectionRecoveryScheduler.mayRequestMicrophoneListener(reason)) {
                    val bootHealth = app.health.snapshot()
                    if (bootHealth.status == ProtectionStatus.ACTIVE) {
                        app.diagnostics.event("recovery", "boot_rebind_verified")
                        ProtectionHealthNotification.cancel(app)
                        ProtectionRecoveryScheduler.schedule(app, "periodic")
                    } else if (prerequisites.eligible) {
                        ProtectionHealthNotification.show(app)
                        app.diagnostics.event(
                            "recovery",
                            "boot_rebind_missing",
                            "selectedAssistant=true listenerWasNotRestoredAutomatically=true state=${bootHealth.listeningState.stableCode()}",
                        )
                    }
                } else if (prerequisites.eligible) {
                    val requested = ListeningForegroundService.start(app, source = "watchdog:$reason")
                    app.diagnostics.event("recovery", "listener_request", "reason=$reason requested=$requested")
                }
                if (ProtectionRecoveryScheduler.mayRequestMicrophoneListener(reason) &&
                    settings.setupCompleted && settings.protectionEnabled) {
                    ProtectionRecoveryScheduler.schedule(app, "periodic")
                } else if (!settings.setupCompleted || !settings.protectionEnabled) {
                    ProtectionRecoveryScheduler.cancel(app)
                }
            } catch (failure: Throwable) {
                runCatching {
                    app.diagnostics.event(
                        "recovery",
                        "watchdog_failed",
                        "error=${failure.javaClass.simpleName}",
                    )
                }
                if (ProtectionRecoveryScheduler.mayRequestMicrophoneListener(ProtectionRecoveryScheduler.reason(intent))) {
                    runCatching { ProtectionRecoveryScheduler.schedule(app, "error_retry") }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

object ProtectionHealthNotification {
    private const val CHANNEL_ID = "sos_health_silent_v3"
    private const val NOTIFICATION_ID = 3906

    fun show(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "מצב הגנת הצילו", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle("הגנת הצילו אינה פעילה")
                .setContentText("יש לפתוח את האפליקציה כדי להחזיר את ההגנה")
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_ERROR)
                .build(),
        )
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}
