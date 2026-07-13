package com.matzuka.app.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.matzuka.app.alert.AlertActionReceiver
import com.matzuka.app.app.SosApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SosVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {
    private var incidentId by mutableStateOf("")
    private var deadlineAt by mutableLongStateOf(System.currentTimeMillis() + 30_000L)
    private var dismissReceiverRegistered = false
    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val dismissedId = intent?.getStringExtra(ARG_INCIDENT_ID).orEmpty()
            if (dismissedId.isBlank() || dismissedId == incidentId) finish()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(ACTION_DISMISS_SESSION)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(dismissReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") context.registerReceiver(dismissReceiver, filter)
        dismissReceiverRegistered = true
    }

    override fun onDestroy() {
        if (dismissReceiverRegistered) runCatching { context.unregisterReceiver(dismissReceiver) }
        dismissReceiverRegistered = false
        (context.applicationContext as SosApplication).apply {
            applicationScope.launch { diagnostics.event("session", "destroyed", "incident=$incidentId") }
        }
        super.onDestroy()
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        incidentId = args?.getString(ARG_INCIDENT_ID).orEmpty()
        deadlineAt = args?.getLong(ARG_DEADLINE_AT) ?: (System.currentTimeMillis() + 30_000L)
        (context.applicationContext as SosApplication).apply {
            applicationScope.launch { diagnostics.event("session", "shown", "incident=$incidentId flags=$showFlags") }
        }
        super.onShow(args, showFlags)
    }

    override fun onCreateContentView(): View = ComposeView(context).apply {
        (context.applicationContext as SosApplication).apply {
            applicationScope.launch { diagnostics.event("session", "content_created", "incident=$incidentId") }
        }
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    var remaining by remember(incidentId, deadlineAt) {
                        mutableLongStateOf(((deadlineAt - System.currentTimeMillis() + 999L) / 1_000L).coerceAtLeast(0L))
                    }
                    LaunchedEffect(incidentId, deadlineAt) {
                        while (remaining > 0L) {
                            delay(250L)
                            remaining = ((deadlineAt - System.currentTimeMillis() + 999L) / 1_000L).coerceAtLeast(0L)
                        }
                        if (incidentId.isNotBlank()) {
                            send(AlertActionReceiver.ACTION_ESCALATE)
                            finish()
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text("שמעתי שקראת לעזרה", fontSize = 32.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(18.dp))
                        Text("אם לא תתקבל תגובה, תישלח הודעה ותתחיל שיחה בעוד $remaining שניות", fontSize = 22.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(28.dp))
                        Button(onClick = { send(AlertActionReceiver.ACTION_CANCEL); finish() }, modifier = Modifier.fillMaxWidth().height(72.dp)) {
                            Text("אני בסדר", fontSize = 25.sp)
                        }
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { send(AlertActionReceiver.ACTION_ESCALATE); finish() }, modifier = Modifier.fillMaxWidth().height(72.dp)) {
                            Text("הזעק עזרה עכשיו", fontSize = 25.sp)
                        }
                    }
                }
            }
        }
    }

    private fun send(action: String) {
        context.sendBroadcast(Intent(context, AlertActionReceiver::class.java).setAction(action).putExtra(AlertActionReceiver.EXTRA_INCIDENT_ID, incidentId))
    }

    companion object {
        const val ARG_INCIDENT_ID = "incident_id"
        const val ARG_DEADLINE_AT = "deadline_at"
        const val ACTION_DISMISS_SESSION = "com.matzuka.app.DISMISS_EMERGENCY_SESSION"
    }
}
