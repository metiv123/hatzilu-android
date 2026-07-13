package com.matzuka.app.audio

class AudioFrameBuffer(
    private val capacity: Int = 16_000,
    private val stride: Int = 8_000,
) {
    private val samples = ShortArray(capacity)
    private var cursor = 0
    private var filled = 0
    private var sinceLastWindow = 0

    @Synchronized
    fun append(frame: ShortArray): ShortArray? {
        frame.forEach { sample ->
            samples[cursor] = sample
            cursor = (cursor + 1) % capacity
            if (filled < capacity) filled++
            sinceLastWindow++
        }
        if (filled < capacity || sinceLastWindow < stride) return null
        sinceLastWindow = 0
        return ShortArray(capacity) { index -> samples[(cursor + index) % capacity] }
    }

    @Synchronized fun clear() {
        samples.fill(0)
        cursor = 0
        filled = 0
        sinceLastWindow = 0
    }
}
