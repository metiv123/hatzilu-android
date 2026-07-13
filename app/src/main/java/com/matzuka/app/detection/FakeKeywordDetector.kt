package com.matzuka.app.detection

import java.util.concurrent.atomic.AtomicBoolean

class FakeKeywordDetector : KeywordDetector {
    private val trigger = AtomicBoolean(false)
    fun triggerNextFrame() { trigger.set(true) }
    override suspend fun initialize() = Result.success(Unit)
    override suspend fun process(samples: ShortArray): DetectionResult {
        val detected = trigger.getAndSet(false)
        return DetectionResult(detected, if (detected) 1f else null, "fake", 0L)
    }
    override suspend fun reset() { trigger.set(false) }
    override suspend fun close() = Unit
}
