package com.matzuka.app.alert

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import com.matzuka.app.data.ResolvedContact

class AndroidSmsDispatcher(private val context: Context) : SmsDispatcher {
    override suspend fun send(incidentId: String, recipients: List<ResolvedContact>, message: String, subscriptionId: Int): DispatchResult {
        var accepted = 0
        val errors = mutableListOf<String>()
        recipients.forEachIndexed { index, contact ->
            runCatching {
                val manager = when {
                    subscriptionId >= 0 && Build.VERSION.SDK_INT >= 31 -> context.getSystemService(SmsManager::class.java).createForSubscriptionId(subscriptionId)
                    subscriptionId >= 0 -> @Suppress("DEPRECATION") SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
                    else -> @Suppress("DEPRECATION") SmsManager.getDefault()
                }
                val sent = statusIntent(SmsStatusReceiver.ACTION_SENT, incidentId, contact.id, index * 2)
                val delivered = statusIntent(SmsStatusReceiver.ACTION_DELIVERED, incidentId, contact.id, index * 2 + 1)
                val parts = manager.divideMessage(message)
                if (parts.size == 1) manager.sendTextMessage(contact.phone, null, message, sent, delivered)
                else manager.sendMultipartTextMessage(contact.phone, null, parts, ArrayList(List(parts.size) { sent }), ArrayList(List(parts.size) { delivered }))
                accepted++
            }.onFailure { errors += "***${contact.phone.takeLast(4)}:${it.javaClass.simpleName}" }
        }
        return DispatchResult(recipients.size, accepted, errors)
    }

    private fun statusIntent(action: String, incidentId: String, contactId: String, request: Int): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java).setAction(action)
            .putExtra(SmsStatusReceiver.EXTRA_INCIDENT, incidentId).putExtra(SmsStatusReceiver.EXTRA_CONTACT, contactId)
        return PendingIntent.getBroadcast(context, incidentId.hashCode() + request, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
