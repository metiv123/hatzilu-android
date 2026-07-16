package com.matzuka.app.alert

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
    private val sessions: EmergencySessionPresenter,
) {
    private val mutex = Mutex()
    private var countdown: Job? = null
    private var countdownIncidentId: String? = null
    private var location: Deferred<IncidentLocation?>? = null
    private var sessionRequestInFlightId: String? = null

    suspend fun onDetection(result: DetectionResult) {
        mutex.withLock {
            val current = incidents.current()
            if (current != null && current.status in setOf(IncidentStatus.DETECTED, IncidentStatus.COUNTDOWN, IncidentStatus.ESCALATING)) {
                safeEvent("incident", "detection_ignored_active_incident", "id=${current.id} status=${current.status}")
                return@withLock
            }
            val now = System.currentTimeMillis()
            val incident = EmergencyIncident(
                detectedAt = now,
                deadlineAt = now + COUNTDOWN_MS,
                confidence = result.confidence,
                status = IncidentStatus.DETECTED,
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

            // Automatic escalation is armed only after the session process confirms
            // that the emergency UI is actually visible.
            val sessionRequested = sessions.show(incident.id, incident.deadlineAt)
            sessionRequestInFlightId = incident.id.takeIf { sessionRequested }
            incidents.save(incident.copy(sessionRequested = sessionRequested, detail = "awaiting_visible_session"))
            val notificationShown = showNotification(incident.id)
            safeEvent(
                "incident",
                "detected_awaiting_session",
                "id=${incident.id} confidence=${result.confidence} sessionRequested=$sessionRequested notificationShown=$notificationShown deadline=${incident.deadlineAt}",
            )
        }
    }

    suspend fun confirmSessionShown(incidentId: String, visibleDeadlineAt: Long) {
        var armed: EmergencyIncident? = null
        mutex.withLock {
            val current = incidents.current() ?: return@withLock
            if (current.id != incidentId || current.status != IncidentStatus.DETECTED) return@withLock
            val now = System.currentTimeMillis()
            val safeDeadline = visibleDeadlineAt.takeIf { it - now in MIN_COUNTDOWN_MS..MAX_COUNTDOWN_MS }
                ?: (now + COUNTDOWN_MS)
            val next = current.copy(
                status = IncidentStatus.COUNTDOWN,
                deadlineAt = safeDeadline,
                sessionRequested = true,
                sessionConfirmedAt = now,
                detail = "session_visible",
            )
            armed = next
            incidents.save(next)
            scheduleLocked(next)
            sessionRequestInFlightId = null
        }
        armed?.let {
            safeEvent("incident", "countdown_started", "id=${it.id} deadline=${it.deadlineAt} sessionConfirmed=true")
        }
    }

    suspend fun sessionFailed(incidentId: String, reason: String) {
        var recorded = false
        mutex.withLock {
            val current = incidents.current() ?: return@withLock
            if (current.id != incidentId || current.status != IncidentStatus.DETECTED) return@withLock
            incidents.save(current.copy(sessionRequested = false, detail = "session_failed:$reason"))
            sessionRequestInFlightId = null
            recorded = true
        }
        if (recorded) safeEvent("incident", "session_failed_no_countdown", "id=$incidentId reason=$reason")
    }

    suspend fun cancel(incidentId: String) {
        var cancelled = false
        mutex.withLock {
            val current = incidents.current() ?: return@withLock
            if (current.id != incidentId || current.status !in setOf(IncidentStatus.DETECTED, IncidentStatus.COUNTDOWN)) return@withLock

            // Persist first. If persistence fails, the timer remains armed.
            incidents.save(current.copy(status = IncidentStatus.CANCELLED))
            countdown?.cancel()
            countdown = null
            countdownIncidentId = null
            sessionRequestInFlightId = null
            location?.cancel()
            location = null
            cancelled = true
        }
        if (cancelled) {
            sessions.dismiss(incidentId)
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
            if (current.id != incidentId || current.status !in setOf(IncidentStatus.DETECTED, IncidentStatus.COUNTDOWN)) return

            // Persist ESCALATING before cancelling the in-memory timer.
            val escalating = current.copy(status = IncidentStatus.ESCALATING)
            incidents.save(escalating)
            if (cancelPendingCountdown) countdown?.cancel()
            countdown = null
            countdownIncidentId = null
            sessionRequestInFlightId = null
            escalating
        }
        sessions.dismiss(incident.id)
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
        incidents.update { current ->
            if (current.id == incident.id) current.copy(smsAttempted = true, smsRecipientCount = contacts.size) else current
        }
        val smsResult = try {
            sms.send(incident.id, contacts, message(availableLocation), settings.smsSubscriptionId)
        } catch (failure: Throwable) {
            safeEvent("incident", "sms_dispatch_crashed", failure.javaClass.simpleName)
            DispatchResult(contacts.size, 0, listOf(failure.javaClass.simpleName))
        }
        incidents.update { current ->
            if (current.id == incident.id) {
                current.copy(
                    smsAcceptedCount = smsResult.accepted,
                    smsPartCount = maxOf(current.smsPartCount, smsResult.requestedParts),
                    smsSentPartCount = maxOf(current.smsSentPartCount, smsResult.confirmedSentParts),
                )
            } else current
        }
        val pendingLocation = location
        if (availableLocation == null && pendingLocation != null) {
            scope.launch {
                try {
                    withTimeoutOrNull(LOCATION_LATE_WAIT_MS) { pendingLocation.await() }?.let { late ->
                        sms.send(
                            incident.id,
                            contacts,
                            "מיקום המכשיר באירוע: ${late.mapsUrl()}",
                            settings.smsSubscriptionId,
                        )
                        safeEvent("incident", "late_location_dispatched", "id=${incident.id}")
                    }
                } catch (failure: Throwable) {
                    safeEvent("incident", "late_location_failed", failure.javaClass.simpleName)
                }
            }
        }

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

        incidents.update { current ->
            if (current.id == incident.id) current.copy(alarmCompleted = alarmCompleted, callAttempted = true) else current
        }
        val primary = contacts.firstOrNull { it.primary } ?: contacts.first()
        val callResult = try {
            calls.call(primary, settings)
        } catch (failure: Throwable) {
            safeEvent("incident", "call_dispatch_crashed", failure.javaClass.simpleName)
            CallResult(requested = false, started = false, error = failure.javaClass.simpleName)
        }
        incidents.update { current ->
            if (current.id == incident.id) {
                current.copy(callRequested = callResult.requested, callStarted = callResult.started)
            } else current
        }

        location = null
        val latest = incidents.current() ?: incident
        val smsVerified = latest.smsPartCount > 0 && latest.smsSentPartCount >= latest.smsPartCount && latest.smsFailedPartCount == 0
        val complete = smsVerified && callResult.started && alarmCompleted
        incidents.update { current ->
            if (current.id == incident.id) {
                current.copy(
                    status = if (complete) IncidentStatus.COMPLETED else IncidentStatus.PARTIAL_FAILURE,
                    detail = "smsRequested=${current.smsAcceptedCount}/${smsResult.attempted}," +
                        "smsSent=${current.smsSentPartCount}/${current.smsPartCount}," +
                        "callRequested=${callResult.requested},callStarted=${callResult.started},alarm=$alarmCompleted",
                )
            } else current
        }
        safeEvent(
            "incident",
            if (complete) "completed_verified" else "partial_or_awaiting_platform_confirmation",
            "id=${incident.id} smsRequested=${smsResult.accepted}/${smsResult.attempted} " +
                "smsSent=${latest.smsSentPartCount}/${latest.smsPartCount} callRequested=${callResult.requested} " +
                "callStarted=${callResult.started} alarm=$alarmCompleted",
        )
    }

    suspend fun resumePendingIncident() {
        mutex.withLock {
            val current = incidents.current() ?: return@withLock
            when (current.status) {
                IncidentStatus.DETECTED -> {
                    if (sessionRequestInFlightId == current.id) return@withLock
                    if (System.currentTimeMillis() - current.detectedAt <= RESUME_GRACE_MS) {
                        val deadline = System.currentTimeMillis() + COUNTDOWN_MS
                        val sessionRequested = sessions.show(current.id, deadline)
                        sessionRequestInFlightId = current.id.takeIf { sessionRequested }
                        incidents.save(current.copy(deadlineAt = deadline, sessionRequested = sessionRequested, detail = "awaiting_visible_session"))
                        val notificationShown = showNotification(current.id)
                        safeEvent(
                            "incident",
                            "session_request_resumed",
                            "id=${current.id} sessionRequested=$sessionRequested notificationShown=$notificationShown",
                        )
                    } else {
                        incidents.save(current.copy(status = IncidentStatus.PARTIAL_FAILURE, detail = "unconfirmed_session_expired"))
                        cancelNotification()
                        detectionGate.releaseHandling()
                        safeEvent("incident", "unconfirmed_session_expired", "id=${current.id}")
                    }
                }
                IncidentStatus.COUNTDOWN -> {
                    if (countdownIncidentId == current.id && countdown?.isActive == true) return@withLock
                    if (System.currentTimeMillis() - current.deadlineAt <= RESUME_GRACE_MS) {
                        // The old session may have died with the process. Disarm the
                        // persisted countdown and require a fresh visible-session handshake.
                        val deadline = System.currentTimeMillis() + COUNTDOWN_MS
                        val disarmed = current.copy(
                            status = IncidentStatus.DETECTED,
                            deadlineAt = deadline,
                            sessionRequested = false,
                            sessionConfirmedAt = 0L,
                            detail = "process_recovery_awaiting_session",
                        )
                        incidents.save(disarmed)
                        val sessionRequested = sessions.show(current.id, deadline)
                        sessionRequestInFlightId = current.id.takeIf { sessionRequested }
                        incidents.save(disarmed.copy(sessionRequested = sessionRequested))
                        val notificationShown = showNotification(current.id)
                        safeEvent(
                            "incident",
                            "countdown_disarmed_for_process_recovery",
                            "id=${current.id} sessionRequested=$sessionRequested notificationShown=$notificationShown",
                        )
                    } else {
                        incidents.save(current.copy(status = IncidentStatus.PARTIAL_FAILURE, detail = "expired_during_process_loss"))
                        sessions.dismiss(current.id)
                        cancelNotification()
                        detectionGate.releaseHandling()
                        safeEvent("incident", "resume_expired", "id=${current.id}")
                    }
                }
                IncidentStatus.ESCALATING -> {
                    incidents.save(current.copy(status = IncidentStatus.PARTIAL_FAILURE, detail = "interrupted_no_automatic_redial"))
                    sessions.dismiss(current.id)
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
        const val MIN_COUNTDOWN_MS = 25_000L
        const val MAX_COUNTDOWN_MS = 35_000L
        const val RESUME_GRACE_MS = 120_000L
        const val LOCATION_INITIAL_WAIT_MS = 250L
        const val LOCATION_LATE_WAIT_MS = 10_000L
        const val ALARM_TIMEOUT_MS = 3_000L
    }
}
