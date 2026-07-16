package com.matzuka.app.listening

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.matzuka.app.app.SosApplication
import com.matzuka.app.assistant.SosVoiceInteractionService
import com.matzuka.app.health.ProtectionStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A one-purpose, one-tap recovery surface launched only from the health notification. */
class ProtectionRecoveryActivity : ComponentActivity() {
    private val app: SosApplication get() = application as SosApplication
    private var message by mutableStateOf("מחזיר את הגנת הצילו…")
    private var recoveryAttempt by mutableIntStateOf(1)
    private var recovered by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestRecovery()
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.fillMaxSize().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            "הצילו",
                            fontSize = 38.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            message,
                            modifier = Modifier.padding(vertical = 28.dp),
                            fontSize = 26.sp,
                            textAlign = TextAlign.Center,
                        )
                        if (!recovered && message.startsWith("לא הצלחנו")) {
                            Button(
                                onClick = {
                                    recoveryAttempt++
                                    message = "מנסה שוב להחזיר את ההגנה…"
                                    requestRecovery()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("ניסיון נוסף", fontSize = 24.sp) }
                        }
                    }
                    LaunchedEffect(recoveryAttempt) {
                        repeat(20) {
                            val snapshot = app.protectionStatus.refresh()
                            if (snapshot.status == ProtectionStatus.ACTIVE && snapshot.lastAudioFrameAt > 0L) {
                                recovered = true
                                message = "ההגנה חזרה לפעול"
                                ProtectionHealthNotification.cancel(this@ProtectionRecoveryActivity)
                                app.diagnostics.event("recovery_ui", "recovered", "attempt=$recoveryAttempt")
                                delay(1_500L)
                                finish()
                                return@LaunchedEffect
                            }
                            delay(750L)
                        }
                        message = "לא הצלחנו להחזיר את ההגנה. לחצו לניסיון נוסף."
                        app.diagnostics.event("recovery_ui", "verification_timeout", "attempt=$recoveryAttempt")
                    }
                }
            }
        }
    }

    private fun requestRecovery() {
        val requested = SosVoiceInteractionService.resumeFromVisibleUi(this)
        app.applicationScope.launch {
            app.diagnostics.event("recovery_ui", "resume_requested", "attempt=$recoveryAttempt requested=$requested")
        }
    }
}
