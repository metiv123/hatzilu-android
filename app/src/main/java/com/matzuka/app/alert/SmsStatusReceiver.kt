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
        val outcome = if (code == Activity.RESULT_OK) "platform_ok" else "platform_non_ok"
        val errorCode = intent.getIntExtra("errorCode", 0)
        val hasDeliveryPdu = intent.hasExtra("pdu")
        val app = context.applicationContext as SosApplication
        app.applicationScope.launch {
            try {
                app.diagnostics.event(
                    "sms",
                    intent.action.orEmpty(),
                    "incident=${intent.getStringExtra(EXTRA_INCIDENT)} contact=${intent.getStringExtra(EXTRA_CONTACT)} result=$code outcome=$outcome errorCode=$errorCode hasPdu=$hasDeliveryPdu",
                )
            } finally {
                pending.finish()
            }
        }
    }
    companion object {
        const val ACTION_SENT = "com.matzuka.app.SMS_SENT_V3"
        const val ACTION_DELIVERED = "com.matzuka.app.SMS_DELIVERED_V3"
        const val EXTRA_INCIDENT = "incident_id"
        const val EXTRA_CONTACT = "contact_id"
    }
}
