package com.matzuka.app.alert

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
enum class IncidentStatus { DETECTED, COUNTDOWN, CANCELLED, ESCALATING, COMPLETED, PARTIAL_FAILURE }

@Serializable
data class EmergencyIncident(
    val id: String = UUID.randomUUID().toString(),
    val detectedAt: Long,
    val deadlineAt: Long,
    val confidence: Float? = null,
    val status: IncidentStatus = IncidentStatus.DETECTED,
    val sessionRequested: Boolean = false,
    val sessionConfirmedAt: Long = 0L,
    val smsAttempted: Boolean = false,
    val callAttempted: Boolean = false,
    val smsRecipientCount: Int = 0,
    val smsAcceptedCount: Int = 0,
    val smsPartCount: Int = 0,
    val smsSentPartCount: Int = 0,
    val smsDeliveredPartCount: Int = 0,
    val smsFailedPartCount: Int = 0,
    val smsSentPartIds: Set<String> = emptySet(),
    val smsDeliveredPartIds: Set<String> = emptySet(),
    val smsFailedPartIds: Set<String> = emptySet(),
    val callRequested: Boolean = false,
    val callStarted: Boolean = false,
    val alarmCompleted: Boolean = false,
    val detail: String = "",
)

data class DispatchResult(
    val attempted: Int,
    val accepted: Int,
    val errors: List<String> = emptyList(),
    val requestedParts: Int = accepted,
    val confirmedSentParts: Int = 0,
)
data class CallResult(val requested: Boolean, val started: Boolean = false, val error: String? = null)
data class IncidentLocation(val latitude: Double, val longitude: Double) {
    fun mapsUrl(): String = "https://maps.google.com/?q=$latitude,$longitude"
}
