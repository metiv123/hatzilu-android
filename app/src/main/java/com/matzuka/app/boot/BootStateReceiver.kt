package com.matzuka.app.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.matzuka.app.app.SosApplication
import com.matzuka.app.listening.ProtectionRecoveryScheduler
import kotlinx.coroutines.launch

class BootStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // This alarm only verifies that Android rebound the selected assistant.
        // It never starts the microphone from the boot broadcast path.
        val probeSchedule = runCatching {
            ProtectionRecoveryScheduler.schedule(
                context,
                ProtectionRecoveryScheduler.BOOT_PROBE_REASON,
                ProtectionRecoveryScheduler.BOOT_PROBE_DELAY_MS,
            )
        }
        val pending = goAsync()
        val app = context.applicationContext as SosApplication
        app.applicationScope.launch {
            try {
                app.settings.update { it.copy(lastBootAt = System.currentTimeMillis()) }
                app.diagnostics.event(
                    "boot",
                    "received",
                    "action=${intent.action.orEmpty()} probeScheduled=${probeSchedule.isSuccess} " +
                        "error=${probeSchedule.exceptionOrNull()?.javaClass?.simpleName.orEmpty()}",
                )
            } finally {
                pending.finish()
            }
        }
    }
}
