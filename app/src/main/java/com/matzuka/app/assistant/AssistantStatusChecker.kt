package com.matzuka.app.assistant

import android.content.ComponentName
import android.content.Context
import android.service.voice.VoiceInteractionService

class AssistantStatusChecker(private val context: Context) {
    fun isActive(): Boolean = VoiceInteractionService.isActiveService(context, ComponentName(context, SosVoiceInteractionService::class.java))
}
