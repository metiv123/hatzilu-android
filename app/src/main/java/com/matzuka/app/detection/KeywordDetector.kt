package com.matzuka.app.detection

data class DetectionResult(
    val keywordDetected: Boolean,
    val confidence: Float? = null,
    val normalizedText: String? = null,
    val processingTimeMs: Long = 0L,
)

interface KeywordDetector {
    suspend fun initialize(): Result<Unit>
    suspend fun process(samples: ShortArray): DetectionResult
    suspend fun reset()
    suspend fun close()
}

data class DetectionConfiguration(
    val confidenceThreshold: Float = 0.94f,
    val negativeMargin: Float = 0.25f,
    val consecutiveMatches: Int = 2,
    val adjacentWindowMs: Long = 2_000L,
    val cooldownMs: Long = 10_000L,
)
