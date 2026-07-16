package com.matzuka.app.alert

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import com.matzuka.app.data.ResolvedContact

class AndroidSmsDispatcher(private val context: Context) : SmsDispatcher {
    override suspend fun send(
        incidentId: String,
        recipients: List<ResolvedContact>,
        message: String,
        subscriptionId: Int,
    ): DispatchResult {
        var accepted = 0
        var requestedParts = 0
        val errors = mutableListOf<String>()
        recipients.forEachIndexed { contactIndex, contact ->
            runCatching {
                val manager = manager(subscriptionId)
                val parts = manager.divideMessage(message)
                val sentIntents = ArrayList<PendingIntent>(parts.size)
                val deliveredIntents = ArrayList<PendingIntent>(parts.size)
                parts.indices.forEach { partIndex ->
                    val partKey = "${contact.id}:${message.hashCode()}:$partIndex"
                    sentIntents += statusIntent(
                        SmsStatusReceiver.ACTION_SENT,
                        incidentId,
                        contact.id,
                        partKey,
                        partIndex,
                        parts.size,
                        contactIndex * 200 + partIndex * 2,
                    )
                    deliveredIntents += statusIntent(
                        SmsStatusReceiver.ACTION_DELIVERED,
                        incidentId,
                        contact.id,
                        partKey,
                        partIndex,
                        parts.size,
                        contactIndex * 200 + partIndex * 2 + 1,
                    )
                }
                if (parts.size == 1) {
                    manager.sendTextMessage(contact.phone, null, parts.first(), sentIntents.first(), deliveredIntents.first())
                } else {
                    manager.sendMultipartTextMessage(contact.phone, null, parts, sentIntents, deliveredIntents)
                }
                accepted++
                requestedParts += parts.size
            }.onFailure { failure ->
                errors += "***${contact.phone.takeLast(4)}:${failure.javaClass.simpleName}"
            }
        }
        return DispatchResult(
            attempted = recipients.size,
            accepted = accepted,
            errors = errors,
            requestedParts = requestedParts,
        )
    }

    private fun manager(subscriptionId: Int): SmsManager = when {
        subscriptionId >= 0 && Build.VERSION.SDK_INT >= 31 -> {
            context.getSystemService(SmsManager::class.java).createForSubscriptionId(subscriptionId)
        }
        subscriptionId >= 0 -> @Suppress("DEPRECATION") SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        else -> @Suppress("DEPRECATION") SmsManager.getDefault()
    }

    private fun statusIntent(
        action: String,
        incidentId: String,
        contactId: String,
        partKey: String,
        partIndex: Int,
        partCount: Int,
        requestOffset: Int,
    ): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java)
            .setAction(action)
            .putExtra(SmsStatusReceiver.EXTRA_INCIDENT, incidentId)
            .putExtra(SmsStatusReceiver.EXTRA_CONTACT, contactId)
            .putExtra(SmsStatusReceiver.EXTRA_PART_KEY, partKey)
            .putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, partIndex)
            .putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, partCount)
        return PendingIntent.getBroadcast(
            context,
            incidentId.hashCode() * 31 + requestOffset,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
