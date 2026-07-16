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
    private const val ACTION_RECOVER = "com.matzuka.app.CHECK_PROTECTION_HEALTH"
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

    /** A watchdog receiver must never create a microphone foreground service. */
    fun mayStartMicrophoneListener(@Suppress("UNUSED_PARAMETER") reason: String): Boolean = false

    fun firedLatenessMs(intent: Intent): Long {
        val due = intent.getLongExtra(EXTRA_DUE_ELAPSED, 0L)
        return if (due <= 0L) -1L else (SystemClock.elapsedRealtime() - due).coerceAtLeast(0L)
    }
}

class ProtectionRecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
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
                val reason = ProtectionRecoveryScheduler.reason(intent)
                val latenessMs = ProtectionRecoveryScheduler.firedLatenessMs(intent)
                val health = app.health.snapshot()
                app.diagnostics.event(
                    "recovery",
                    "watchdog_fired",
                    "reason=$reason latenessMs=$latenessMs eligible=${prerequisites.eligible} " +
                        "setup=${prerequisites.setupCompleted} protection=${prerequisites.protectionEnabled} " +
                        "assistantSelected=${prerequisites.assistantActive} microphone=${prerequisites.microphoneGranted} " +
                        "health=${health.status} service=${health.serviceActive} state=${health.listeningState.stableCode()}",
                )

                when {
                    !settings.setupCompleted || !settings.protectionEnabled -> {
                        ProtectionRecoveryScheduler.cancel(app)
                        ProtectionHealthNotification.cancel(app)
                    }
                    !prerequisites.eligible -> {
                        ProtectionHealthNotification.show(app)
                        ProtectionRecoveryScheduler.schedule(app, "periodic")
                        app.diagnostics.event("recovery", "configuration_blocked", "reason=$reason")
                    }
                    health.status == ProtectionStatus.ACTIVE && health.serviceActive -> {
                        // The microphone FGS already exists inside VoiceInteractionService.
                        // Restarting only its in-process controller is safe and idempotent.
                        app.listeningController.recoverIfStale()
                        ProtectionHealthNotification.cancel(app)
                        ProtectionRecoveryScheduler.schedule(app, "periodic")
                        app.diagnostics.event("recovery", "runtime_verified", "reason=$reason")
                    }
                    else -> {
                        // Android 14+ may reject a microphone FGS created from this receiver.
                        // A visible one-tap notification gives the user-interaction exemption.
                        ProtectionHealthNotification.show(app)
                        ProtectionRecoveryScheduler.schedule(app, "periodic")
                        app.diagnostics.event(
                            "recovery",
                            "user_recovery_required",
                            "reason=$reason state=${health.listeningState.stableCode()} service=${health.serviceActive}",
                        )
                    }
                }
            } catch (failure: Throwable) {
                runCatching {
                    app.diagnostics.event(
                        "recovery",
                        "watchdog_failed",
                        "error=${failure.javaClass.simpleName} message=${failure.message.orEmpty().replace('\n', ' ').take(240)}",
                    )
                }
                runCatching { ProtectionHealthNotification.show(app) }
                runCatching { ProtectionRecoveryScheduler.schedule(app, "error_retry") }
            } finally {
                pending.finish()
            }
        }
    }
}

object ProtectionHealthNotification {
    private const val CHANNEL_ID = "sos_health_recovery_v4"
    private const val NOTIFICATION_ID = 3906

    fun show(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "התאוששות הגנת הצילו", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        val recover = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, ProtectionRecoveryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle("הגנת הצילו הופסקה")
                .setContentText("לחיצה אחת תחזיר את ההאזנה")
                .setContentIntent(recover)
                .addAction(Notification.Action.Builder(null, "הפעלת ההגנה", recover).build())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_ERROR)
                .build(),
        )
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}
