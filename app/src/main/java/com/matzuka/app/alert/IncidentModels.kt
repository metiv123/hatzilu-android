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
    val smsAttempted: Boolean = false,
    val callAttempted: Boolean = false,
    val smsRecipientCount: Int = 0,
    val smsAcceptedCount: Int = 0,
    val callRequested: Boolean = false,
    val alarmCompleted: Boolean = false,
    val detail: String = "",
)

data class DispatchResult(val attempted: Int, val accepted: Int, val errors: List<String> = emptyList())
data class CallResult(val requested: Boolean, val error: String? = null)
data class IncidentLocation(val latitude: Double, val longitude: Double) {
    fun mapsUrl(): String = "https://maps.google.com/?q=$latitude,$longitude"
}
