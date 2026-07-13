package com.matzuka.app.detection

class DetectionGate(private val configuration: DetectionConfiguration = DetectionConfiguration()) {
    private var consecutive = 0
    private var lastPositiveAt = 0L
    private var cooldownUntil = 0L
    private var handling = false

    @Synchronized
    fun accept(result: DetectionResult, now: Long = System.currentTimeMillis()): Boolean {
        if (handling || now < cooldownUntil) return false
        if (!result.keywordDetected) {
            consecutive = 0
            lastPositiveAt = 0L
            return false
        }
        consecutive = if (lastPositiveAt > 0 && now - lastPositiveAt <= configuration.adjacentWindowMs) consecutive + 1 else 1
        lastPositiveAt = now
        if (consecutive < configuration.consecutiveMatches) return false
        handling = true
        cooldownUntil = now + configuration.cooldownMs
        consecutive = 0
        return true
    }

    @Synchronized fun releaseHandling() { handling = false }
    @Synchronized fun reset() { consecutive = 0; lastPositiveAt = 0L; cooldownUntil = 0L; handling = false }
}
