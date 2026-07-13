package com.matzuka.app.audio

interface AudioRecorder {
    suspend fun start(onFrame: suspend (ShortArray) -> Unit): Result<Unit>
    suspend fun stop()
    fun isRecording(): Boolean
}
