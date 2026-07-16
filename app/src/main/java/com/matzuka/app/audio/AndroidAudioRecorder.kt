package com.matzuka.app.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import com.matzuka.app.listening.AudioReadException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

class AndroidAudioRecorder(
    private val context: Context,
    private val onSilencedChanged: (Boolean) -> Unit = {},
) : AudioRecorder {
    private val recording = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var silenced = false

    override suspend fun start(onFrame: suspend (ShortArray) -> Unit): Result<Unit> = runCatching {
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { "Microphone permission missing" }
        check(recording.compareAndSet(false, true)) { "AudioRecorder already active" }
        val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0) { "Invalid minimum AudioRecord buffer: $min" }
        val local = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            16_000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(min * 2, 6_400),
        )
        check(local.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord initialization failed" }
        recorder = local
        val recordingCallback = if (Build.VERSION.SDK_INT >= 29) {
            object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                    val next = configs.firstOrNull { it.clientAudioSessionId == local.audioSessionId }
                        ?.isClientSilenced
                        ?: false
                    if (silenced != next) {
                        silenced = next
                        onSilencedChanged(next)
                    }
                }
            }.also { local.registerAudioRecordingCallback(context.mainExecutor, it) }
        } else null
        try {
            local.startRecording()
            val buffer = ShortArray(320)
            withContext(Dispatchers.IO) {
                while (recording.get()) {
                    coroutineContext.ensureActive()
                    val read = local.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    when {
                        read > 0 -> onFrame(buffer.copyOf(read))
                        read == 0 -> continue
                        else -> throw AudioReadException(read)
                    }
                }
            }
        } finally {
            if (Build.VERSION.SDK_INT >= 29 && recordingCallback != null) {
                runCatching { local.unregisterAudioRecordingCallback(recordingCallback) }
            }
            if (silenced) {
                silenced = false
                onSilencedChanged(false)
            }
            release(local)
        }
    }.also { recording.set(false) }

    override suspend fun stop() {
        recording.set(false)
        recorder?.let(::release)
    }

    override fun isRecording(): Boolean = recording.get() && recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING

    private fun release(value: AudioRecord) {
        if (recorder === value) recorder = null
        runCatching { if (value.recordingState == AudioRecord.RECORDSTATE_RECORDING) value.stop() }
        runCatching { value.release() }
    }
}
