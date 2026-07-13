package com.matzuka.app.assistant

import android.annotation.SuppressLint
import android.content.Intent
import android.speech.RecognitionService

/**
 * Compatibility declaration required by VoiceInteractionService metadata.
 *
 * Continuous help-word detection never calls this service. It deliberately
 * rejects framework transcription requests and never opens the microphone.
 */
class SosRecognitionService : RecognitionService() {
    @SuppressLint("WrongConstant")
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        listener.error(ERROR_CLIENT)
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit

    private companion object {
        const val ERROR_CLIENT = 5
    }
}
