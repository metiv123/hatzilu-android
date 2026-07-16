package com.matzuka.app.alert

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.matzuka.app.app.SosApplication
import kotlinx.coroutines.launch

class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val code = resultCode
        val platformOk = code == Activity.RESULT_OK
        val errorCode = intent.getIntExtra("errorCode", 0)
        val hasDeliveryPdu = intent.hasExtra("pdu")
        val incidentId = intent.getStringExtra(EXTRA_INCIDENT).orEmpty()
        val partKey = intent.getStringExtra(EXTRA_PART_KEY).orEmpty()
        val partIndex = intent.getIntExtra(EXTRA_PART_INDEX, -1)
        val partCount = intent.getIntExtra(EXTRA_PART_COUNT, 0)
        val app = context.applicationContext as SosApplication
        app.applicationScope.launch {
            try {
                val updated = app.incidents.update { current ->
                    if (current.id != incidentId || partKey.isBlank()) return@update current
                    when (intent.action) {
                        ACTION_SENT -> {
                            val sent = if (platformOk) current.smsSentPartIds + partKey else current.smsSentPartIds - partKey
                            val failed = if (platformOk) current.smsFailedPartIds - partKey else current.smsFailedPartIds + partKey
                            current.copy(
                                smsPartCount = maxOf(current.smsPartCount, partCount),
                                smsSentPartIds = sent,
                                smsFailedPartIds = failed,
                                smsSentPartCount = sent.size,
                                smsFailedPartCount = failed.size,
                            ).withVerifiedCompletion()
                        }
                        ACTION_DELIVERED -> {
                            val delivered = if (platformOk) current.smsDeliveredPartIds + partKey else current.smsDeliveredPartIds
                            current.copy(
                                smsPartCount = maxOf(current.smsPartCount, partCount),
                                smsDeliveredPartIds = delivered,
                                smsDeliveredPartCount = delivered.size,
                            ).withVerifiedCompletion()
                        }
                        else -> current
                    }
                }
                app.diagnostics.event(
                    "sms",
                    intent.action.orEmpty(),
                    "incident=$incidentId contact=${intent.getStringExtra(EXTRA_CONTACT)} part=$partIndex/$partCount " +
                        "result=$code outcome=${if (platformOk) "platform_ok" else "platform_non_ok"} " +
                        "errorCode=$errorCode hasPdu=$hasDeliveryPdu sent=${updated?.smsSentPartCount ?: -1} " +
                        "delivered=${updated?.smsDeliveredPartCount ?: -1} failed=${updated?.smsFailedPartCount ?: -1} " +
                        "status=${updated?.status}",
                )
            } finally {
                pending.finish()
            }
        }
    }

    private fun EmergencyIncident.withVerifiedCompletion(): EmergencyIncident {
        val allPartsSent = smsPartCount > 0 && smsSentPartCount >= smsPartCount && smsFailedPartCount == 0
        return if (allPartsSent && callStarted && alarmCompleted &&
            status in setOf(IncidentStatus.ESCALATING, IncidentStatus.PARTIAL_FAILURE)) {
            copy(status = IncidentStatus.COMPLETED, detail = verifiedDetail())
        } else this
    }

    private fun EmergencyIncident.verifiedDetail(): String =
        "smsSent=$smsSentPartCount/$smsPartCount,smsDelivered=$smsDeliveredPartCount,callStarted=$callStarted,alarm=$alarmCompleted"

    companion object {
        const val ACTION_SENT = "com.matzuka.app.SMS_SENT_V3"
        const val ACTION_DELIVERED = "com.matzuka.app.SMS_DELIVERED_V3"
        const val EXTRA_INCIDENT = "incident_id"
        const val EXTRA_CONTACT = "contact_id"
        const val EXTRA_PART_KEY = "part_key"
        const val EXTRA_PART_INDEX = "part_index"
        const val EXTRA_PART_COUNT = "part_count"
    }
}
