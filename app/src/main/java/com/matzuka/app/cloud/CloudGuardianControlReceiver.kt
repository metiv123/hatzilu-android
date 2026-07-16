package com.matzuka.app.cloud

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.matzuka.app.app.SosApplication
import com.matzuka.app.assistant.SosVoiceInteractionService
import kotlinx.coroutines.launch

class CloudGuardianControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext as SosApplication
        app.applicationScope.launch {
            try {
                when (intent.action) {
                    ACTION_DISABLE -> app.cloudGuardian.disable()
                    ACTION_DISABLE_AND_CLEAR -> {
                        app.cloudGuardian.disable()
                        app.settings.clearSensitiveData()
                        SosVoiceInteractionService.stopListening(context)
                    }
                    else -> app.cloudGuardian.syncFromSettings(forceRegister = true)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_SYNC = "com.matzuka.app.cloud.SYNC_GUARDIAN"
        const val ACTION_DISABLE = "com.matzuka.app.cloud.DISABLE_GUARDIAN"
        const val ACTION_DISABLE_AND_CLEAR = "com.matzuka.app.cloud.DISABLE_GUARDIAN_AND_CLEAR"

        fun requestSync(context: Context) {
            context.sendBroadcast(Intent(context, CloudGuardianControlReceiver::class.java).setAction(ACTION_SYNC))
        }

        fun requestDisable(context: Context) {
            context.sendBroadcast(Intent(context, CloudGuardianControlReceiver::class.java).setAction(ACTION_DISABLE))
        }

        fun requestDisableAndClear(context: Context) {
            context.sendBroadcast(Intent(context, CloudGuardianControlReceiver::class.java).setAction(ACTION_DISABLE_AND_CLEAR))
        }
    }
}
