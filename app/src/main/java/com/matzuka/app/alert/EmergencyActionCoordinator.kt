package com.matzuka.app.alert

import com.matzuka.app.assistant.AssistantSessionGateway
import com.matzuka.app.detection.DetectionGate
import com.matzuka.app.detection.DetectionResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class EmergencyActionCoordinator(
    private val scope: CoroutineScope,
    private val settingsRepository: EmergencySettingsProvider,
    private val incidents: IncidentStore,
    private val sms: SmsDispatcher,
    private val calls: CallDispatcher,
    private val locations: ConsentLocationProvider,
    private val alarm: EscalationAlarmPlayer,
    private val notifications: AlertNotifier,
    private val diagnostics: EventLogger,
    private val detectionGate: DetectionGate,
) {
    private val mutex = Mutex()
    private var countdown: Job? = null
    private var countdownIncidentId: String? = null
    private var location: Deferred<IncidentLocation?>? = null

    suspend fun onDetection(result: DetectionResult) {
        mutex.withLock {
            val current = incidents.current()
            if (current != null && current.status in setOf(IncidentStatus.COUNTDOWN, IncidentStatus.ESCALATING)) {
                safeEvent("incident", "detection_ignored_active_incident", "id=${current.id} status=${current.status}")
                return@withLock
            }
            val now = System.currentTimeMillis()
            val incident = EmergencyIncident(
                detectedAt = now,
                deadlineAt = now + COUNTDOWN_MS,
                confidence = result.confidence,
                status = IncidentStatus.COUNTDOWN,
            )
            incidents.save(incident)
            val settings = settingsRepository.current()
            location = if (settings.locationConsent) scope.async {
                try {
                    locations.currentLocation()
                } catch (failure: Throwable) {
                    safeEvent("incident", "location_provider_failed", failure.javaClass.simpleName)
                    null
                }
            } else null

            // Durable state and timer are established before any best-effort UI/log work.
            scheduleLocked(incident)
            val sessionRequested = AssistantSessionGateway.show(incident.id, incident.deadlineAt)
            val notificationShown = showNotification(incident.id)
            safeEvent(
                "incident",
                "countdown_started",
                "id=${incident.id} confidence=${result.confidence} sessionRequested=$sessionRequested notificationShown=$notificationShown deadline=${incident.deadlineAt}",
            )
        }
    }

    suspend fun cancel(incidentId: String) {
        var cancelled = false
        mutex.withLock {
            val current = incidents.current() ?: return@withLock
            if (current.id != incidentId || current.status != IncidentStatus.COUNTDOWN) return@withLock

            // Persist first. If persistence fails, the timer remains armed.
            incidents.save(current.copy(status = IncidentStatus.CANCELLED))
            countdown?.cancel()
            countdown = null
            countdownIncidentId = null
            location?.cancel()
            location = null
            cancelled = true
        }
        if (cancelled) {
            AssistantSessionGateway.dismiss(incidentId)
            cancelNotification()
            detectionGate.releaseHandling()
            safeEvent("incident", "cancelled", "id=$incidentId")
        }
    }

    suspend fun escalate(incidentId: String) {
        escalateSafely(incidentId, cancelPendingCountdown = true)
    }

    private suspend fun escalateSafely(incidentId: String, cancelPendingCountdown: Boolean) {
        try {
            escalateInternal(incidentId, cancelPendingCountdown)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            withContext(NonCancellable) {
                runCatching {
                    incidents.update { current ->
                        if (current.id == incidentId && current.status in setOf(IncidentStatus.COUNTDOWN, IncidentStatus.ESCALATING)) {
                            current.copy(status = IncidentStatus.PARTIAL_FAILURE, detail = "escalation_crashed:${failure.javaClass.simpleName}")
                        } else current
                    }
                }
                safeEvent("incident", "escalation_crashed", "id=$incidentId error=${failure.javaClass.simpleName}")
            }
        } finally {
            detectionGate.releaseHandling()
        }
    }

    private suspend fun escalateInternal(incidentId: String, cancelPendingCountdown: Boolean) {
        val incident = mutex.withLock {
            val current = incidents.current() ?: return
            if (current.id != incidentId || current.status != IncidentStatus.COUNTDOWN) return

            // Persist ESCALATING before cancelling the in-memory timer.
            val escalating = current.copy(status = IncidentStatus.ESCALATING)
            incidents.save(escalating)
            if (cancelPendingCountdown) countdown?.cancel()
            countdown = null
            countdownIncidentId = null
            escalating
        }
        AssistantSessionGateway.dismiss(incident.id)
        cancelNotification()
        safeEvent("incident", "escalation_started", "id=${incident.id}")

        val settings = settingsRepository.current()
        val contacts = settingsRepository.resolveContacts(settings)
        if (contacts.isEmpty()) {
            if (settings.contacts.isNotEmpty() && settingsRepository is com.matzuka.app.data.AppSettingsRepository) {
                settingsRepository.resetAfterCryptoFailure()
            }
            incidents.save(incident.copy(status = IncidentStatus.PARTIAL_FAILURE, detail = "contacts_unavailable"))
            safeEvent("incident", "partial_failure", "id=${incident.id} reason=contacts_unavailable")
            return
        }

        val availableLocation = try {
            location?.let { withTimeoutOrNull(LOCATION_INITIAL_WAIT_MS) { it.await() } }
        } catch (failure: Throwable) {
            safeEvent("incident", "location_failed", failure.javaClass.simpleName)
            null
        }
        var progress = incident.copy(smsAttempted = true, smsRecipientCount = contacts.size)
        incidents.save(progress)
        val smsResult = try {
            sms.send(incident.id, contacts, message(availableLocation), settings.smsSubscriptionId)
        } catch (failure: Throwable) {
            safeEvent("incident", "sms_dispatch_crashed", failure.javaClass.simpleName)
            DispatchResult(contacts.size, 0, listOf(failure.javaClass.simpleName))
        }
        progress = progress.copy(smsAcceptedCount = smsResult.accepted)
        incidents.save(progress)

        val alarmCompleted = try {
            withTimeoutOrNull(ALARM_TIMEOUT_MS) {
                alarm.playThreePulses()
                true
            } ?: false
        } catch (failure: Throwable) {
            safeEvent("incident", "alarm_failed", failure.javaClass.simpleName)
            false
        }
        if (!alarmCompleted) safeEvent("incident", "alarm_timeout_or_failure")

        progress = progress.copy(alarmCompleted = alarmCompleted, callAttempted = true)
        incidents.save(progress)
        val primary = contacts.firstOrNull { it.primary } ?: contacts.first()
        val callResult = try {
            calls.call(primary, settings)
        } catch (failure: Throwable) {
            safeEvent("incident", "call_dispatch_crashed", failure.javaClass.simpleName)
            CallResult(false, failure.javaClass.simpleName)
        }
        progress = progress.copy(callRequested = callResult.requested)
        incidents.save(progress)

        if (availableLocation == null) {
            try {
                location?.let { deferred -> withTimeoutOrNull(LOCATION_LATE_WAIT_MS) { deferred.await() } }?.let { late ->
                    sms.send(incident.id, contacts, "מיקום המכשיר באירוע: ${late.mapsUrl()}", settings.smsSubscriptionId)
                }
            } catch (failure: Throwable) {
                safeEvent("incident", "late_location_failed", failure.javaClass.simpleName)
            }
        }

        location = null
        val complete = smsResult.accepted > 0 && callResult.requested
        incidents.save(
            progress.copy(
                status = if (complete) IncidentStatus.COMPLETED else IncidentStatus.PARTIAL_FAILURE,
                detail = "sms=${smsResult.accepted}/${smsResult.attempted},call=${callResult.requested},alarm=$alarmCompleted",
            ),
        )
        safeEvent(
            "incident",
            if (complete) "completed" else "partial_failure",
            "id=${incident.id} sms=${smsResult.accepted}/${smsResult.attempted} call=${callResult.requested} alarm=$alarmCompleted",
        )
    }

    suspend fun resumePendingIncident() {
        mutex.withLock {
            val current = incidents.current() ?: return@withLock
            when (current.status) {
                IncidentStatus.COUNTDOWN -> {
                    if (countdownIncidentId == current.id && countdown?.isActive == true) return@withLock
                    if (System.currentTimeMillis() - current.deadlineAt <= RESUME_GRACE_MS) {
                        scheduleLocked(current)
                        val sessionRequested = AssistantSessionGateway.show(current.id, current.deadlineAt)
                        val notificationShown = showNotification(current.id)
                        safeEvent(
                            "incident",
                            "countdown_resumed",
                            "id=${current.id} sessionRequested=$sessionRequested notificationShown=$notificationShown deadline=${current.deadlineAt}",
                        )
                    } else {
                        incidents.save(current.copy(status = IncidentStatus.PARTIAL_FAILURE, detail = "expired_during_process_loss"))
                        AssistantSessionGateway.dismiss(current.id)
                        cancelNotification()
                        detectionGate.releaseHandling()
                        safeEvent("incident", "resume_expired", "id=${current.id}")
                    }
                }
                IncidentStatus.ESCALATING -> {
                    incidents.save(current.copy(status = IncidentStatus.PARTIAL_FAILURE, detail = "interrupted_no_automatic_redial"))
                    AssistantSessionGateway.dismiss(current.id)
                    cancelNotification()
                    detectionGate.releaseHandling()
                    safeEvent("incident", "resume_interrupted_escalation", "id=${current.id}")
                }
                else -> Unit
            }
        }
    }

    private fun scheduleLocked(incident: EmergencyIncident) {
        countdown?.cancel()
        countdownIncidentId = incident.id
        countdown = scope.launch {
            delay((incident.deadlineAt - System.currentTimeMillis()).coerceAtLeast(0L))
            safeEvent("incident", "countdown_elapsed", "id=${incident.id}")
            // Do not cancel this timer job from inside its own escalation.
            escalateSafely(incident.id, cancelPendingCountdown = false)
        }
    }

    private fun showNotification(incidentId: String): Boolean = runCatching {
        notifications.show(incidentId)
        true
    }.getOrDefault(false)

    private fun cancelNotification() {
        runCatching { notifications.cancel() }
    }

    private suspend fun safeEvent(component: String, event: String, detail: String = "") {
        withContext(NonCancellable) { runCatching { diagnostics.event(component, event, detail) } }
    }

    private fun message(location: IncidentLocation?): String {
        val time = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("he", "IL")).format(Date())
        return buildString {
            append("זוהתה קריאת מצוקה ממכשיר הצילו בתאריך ובשעה $time. אנא צרו קשר מיד.")
            if (location != null) append(" מיקום: ${location.mapsUrl()}")
        }
    }

    private companion object {
        const val COUNTDOWN_MS = 30_000L
        const val RESUME_GRACE_MS = 120_000L
        const val LOCATION_INITIAL_WAIT_MS = 250L
        const val LOCATION_LATE_WAIT_MS = 10_000L
        const val ALARM_TIMEOUT_MS = 3_000L
    }
}
