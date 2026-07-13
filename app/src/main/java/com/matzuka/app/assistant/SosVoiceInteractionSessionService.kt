package com.matzuka.app.assistant

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.matzuka.app.app.SosApplication
import kotlinx.coroutines.launch

class SosVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        (application as SosApplication).apply {
            applicationScope.launch { diagnostics.event("session", "new_session") }
        }
        return SosVoiceInteractionSession(this)
    }
}
