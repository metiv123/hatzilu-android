package com.matzuka.app.assistant

import android.os.Bundle
import android.content.Intent
import java.lang.ref.WeakReference

object AssistantSessionGateway {
    private var service = WeakReference<SosVoiceInteractionService>(null)
    fun attach(value: SosVoiceInteractionService) { service = WeakReference(value) }
    fun detach(value: SosVoiceInteractionService) { if (service.get() === value) service.clear() }
    fun show(incidentId: String, deadlineAt: Long): Boolean {
        val current = service.get() ?: return false
        return runCatching {
            current.requestIncidentSession(Bundle().apply {
                putString(SosVoiceInteractionSession.ARG_INCIDENT_ID, incidentId)
                putLong(SosVoiceInteractionSession.ARG_DEADLINE_AT, deadlineAt)
            })
            true
        }.getOrDefault(false)
    }

    fun dismiss(incidentId: String) {
        val current = service.get() ?: return
        current.sendBroadcast(
            Intent(SosVoiceInteractionSession.ACTION_DISMISS_SESSION)
                .setPackage(current.packageName)
                .putExtra(SosVoiceInteractionSession.ARG_INCIDENT_ID, incidentId),
        )
    }
}
