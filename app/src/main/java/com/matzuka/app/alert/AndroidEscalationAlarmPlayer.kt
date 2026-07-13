package com.matzuka.app.alert

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.matzuka.app.R
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

class AndroidEscalationAlarmPlayer(private val context: Context) : EscalationAlarmPlayer {
    override suspend fun playThreePulses() {
        val pool = SoundPool.Builder().setMaxStreams(1)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build()
        try {
            val soundId = suspendCancellableCoroutine { continuation ->
                pool.setOnLoadCompleteListener { _, id, status -> if (continuation.isActive) continuation.resume(if (status == 0) id else 0) }
                pool.load(context, R.raw.sos_pulse, 1)
            }
            if (soundId == 0) return
            repeat(3) { index ->
                pool.play(soundId, 1f, 1f, 1, 0, 1f)
                if (index < 2) delay(650L)
            }
            delay(450L)
        } finally { pool.release() }
    }
}
