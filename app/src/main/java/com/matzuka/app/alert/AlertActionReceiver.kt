package com.matzuka.app.alert

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.matzuka.app.app.SosApplication
import kotlinx.coroutines.launch

class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_INCIDENT_ID).orEmpty()
        val pending = goAsync()
        val app = context.applicationContext as SosApplication
        app.applicationScope.launch {
            try {
                app.diagnostics.event("incident_action", "received", "action=${intent.action} id=$id")
                when (intent.action) {
                    ACTION_CANCEL -> app.emergencyCoordinator.cancel(id)
                    ACTION_ESCALATE -> app.emergencyCoordinator.escalate(id)
                    ACTION_SESSION_SHOWN -> app.emergencyCoordinator.confirmSessionShown(
                        id,
                        intent.getLongExtra(EXTRA_SESSION_DEADLINE, 0L),
                    )
                    ACTION_SESSION_FAILED -> app.emergencyCoordinator.sessionFailed(
                        id,
                        intent.getStringExtra(EXTRA_FAILURE_REASON).orEmpty().ifBlank { "unknown" },
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }
    companion object {
        const val ACTION_CANCEL = "com.matzuka.app.ACTION_CANCEL_INCIDENT"
        const val ACTION_ESCALATE = "com.matzuka.app.ACTION_ESCALATE_INCIDENT"
        const val ACTION_SESSION_SHOWN = "com.matzuka.app.ACTION_INCIDENT_SESSION_SHOWN"
        const val ACTION_SESSION_FAILED = "com.matzuka.app.ACTION_INCIDENT_SESSION_FAILED"
        const val EXTRA_INCIDENT_ID = "incident_id"
        const val EXTRA_SESSION_DEADLINE = "session_deadline"
        const val EXTRA_FAILURE_REASON = "failure_reason"
    }
}
